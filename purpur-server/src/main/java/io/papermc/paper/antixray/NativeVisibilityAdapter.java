package io.papermc.paper.antixray;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.LongFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import static io.papermc.paper.antixray.ContextVisibility.Cell;
import static io.papermc.paper.antixray.ContextVisibility.Decision;

/**
 * Java 25 adapter compiled against current RuveMine RZMC internals.
 * This does not modify packets or replace the existing Anti-Xray controller.
 * It provides an extra server-side gate for a bounded synchronous batch whose
 * baseline decisions are supplied by the trusted existing protection.
 */
public final class NativeVisibilityAdapter {
    public record Candidate(ContextVisibility.Block block, boolean baselineAllows) {
        public Candidate { Objects.requireNonNull(block); }
    }
    public record BatchResult(List<Decision> decisions,int requested) {
        public BatchResult {
            decisions=List.copyOf(decisions);
            if(requested<decisions.size())throw new IllegalArgumentException();
        }
        /** Missing/unfinished requests are always masked. */
        public Decision decisionAt(int index){
            return index>=0&&index<decisions.size()?decisions.get(index):Decision.DEFER;
        }
    }
    /** The trusted native lifecycle owner must authorize every chunk access for this player. */
    @FunctionalInterface
    interface AuthoritativeScope {
        boolean authorized(ServerPlayer player,ServerLevel level,int chunkX,int chunkZ);
    }
    private final AuthoritativeScope scope;
    private final CandidateWorkBudget candidateWork;
    private final MinecraftServer server;
    private final int globalReadsPerTick,perPlayerReadsPerTick,maxCandidates,maxTrackedPlayers;
    private final double maxRange;
    private final Map<UUID,Integer> used = new HashMap<>();
    private int budgetTick,globalUsed;
    private boolean tickInitialized;

    NativeVisibilityAdapter(MinecraftServer server,AuthoritativeScope scope,double maxRange,int globalReadsPerTick,
                                   int perPlayerReadsPerTick,int maxCandidates,int maxTrackedPlayers) {
        this.server=Objects.requireNonNull(server);
        this.scope=Objects.requireNonNull(scope);
        if(!Double.isFinite(maxRange)||maxRange<=0||maxRange>1024||
            globalReadsPerTick<1||perPlayerReadsPerTick<1||perPlayerReadsPerTick>globalReadsPerTick||
            maxCandidates<1||maxCandidates>8192||maxTrackedPlayers<1||maxTrackedPlayers>65536)
            throw new IllegalArgumentException("Invalid budget");
        this.candidateWork=new CandidateWorkBudget(maxCandidates,maxTrackedPlayers);
        this.maxRange=maxRange;
        this.globalReadsPerTick=globalReadsPerTick;
        this.perPlayerReadsPerTick=perPlayerReadsPerTick;
        this.maxCandidates=maxCandidates;
        this.maxTrackedPlayers=maxTrackedPlayers;
    }

    /** Only call on the owning server thread and without yielding to mutation. */
    public BatchResult classifyBatch(ServerPlayer player,List<Candidate> candidates) {
        Objects.requireNonNull(candidates);
        try{return classifyTrustedBatch(player,candidates);}
        catch(RuntimeException ex){return new BatchResult(List.of(),candidates.size());}
    }

    private BatchResult classifyTrustedBatch(ServerPlayer player,List<Candidate> candidates){
        int count=candidates.size();
        if(!server.isSameThread()||player==null||player.isRemoved()||!player.isAlive()
            ||player.level().getServer()!=server||count>maxCandidates) return new BatchResult(List.of(),count);
        if(count==0)return new BatchResult(List.of(),0);
        int tick=server.getTickCount();
        if(!tickInitialized||tick!=budgetTick){
            tickInitialized=true;budgetTick=tick;globalUsed=0;used.clear();
        }
        UUID id=player.getUUID();
        if(!candidateWork.reserve(tick,id,count))return new BatchResult(List.of(),count);
        if(!used.containsKey(id)&&used.size()>=maxTrackedPlayers)return new BatchResult(List.of(),count);
        int oldUsed=used.getOrDefault(id,0);
        int allowance=Math.min(globalReadsPerTick-globalUsed,perPlayerReadsPerTick-oldUsed);
        if(allowance<=0)return new BatchResult(List.of(),count);
        used.put(id,oldUsed);
        ServerLevel level=player.level();
        Vec3 eye=player.getEyePosition();
        Vec3 look=player.getLookAngle();
        int vd=player.getBukkitEntity().getSendViewDistance();
        if(vd<1||vd>64)return new BatchResult(List.of(),count);
        double range=Math.min(maxRange,Math.sqrt(2.0)*16.0*(vd+1));
        int eyeChunkX=Math.floorDiv((int)Math.floor(eye.x),16);
        int eyeChunkZ=Math.floorDiv((int)Math.floor(eye.z),16);
        ContextVisibility policy;
        try{
            // Synchronous single invocation; no snapshot survives this call.
            // A small per-batch map avoids repeated chunk lookup calls.
            LoadedChunkCache<LevelChunk> chunks=new LoadedChunkCache<>(key->level.getChunkIfLoaded((int)(key>>32),(int)key));
            ContextVisibility.Point point=new ContextVisibility.Point(eye.x,eye.y,eye.z);
            policy=new ContextVisibility(point,
                (x,y,z,from,to)->geometry(player,level,chunks,x,y,z,from,to),range,allowance,Math.min(maxCandidates,2048),
                new ViewField(point,look.x,look.y,look.z));
        }catch(IllegalArgumentException ex){return new BatchResult(List.of(),count);}
        List<Decision> result=new ArrayList<>(count);
        try {
            for(Candidate c:candidates) {
                if(c==null||!c.baselineAllows){result.add(Decision.KEEP_MASKED);continue;}
                ContextVisibility.Block b=c.block;
                if(Math.abs((long)Math.floorDiv(b.x(),16)-eyeChunkX)>vd
                    ||Math.abs((long)Math.floorDiv(b.z(),16)-eyeChunkZ)>vd
                    ||level.isOutsideBuildHeight(b.y())
                    ||!scope.authorized(player,level,Math.floorDiv(b.x(),16),Math.floorDiv(b.z(),16))){
                    result.add(Decision.KEEP_MASKED);continue;
                }
                result.add(policy.classify(b,true));
                if(policy.remainingReads()==0)break;
            }
        } catch (RuntimeException ex) {
            // A stale or invalid read never approves any block in the batch.
            return new BatchResult(List.of(),count);
        } finally {
            int consumed=allowance-policy.remainingReads();
            globalUsed+=consumed;
            used.put(id,oldUsed+consumed);
        }
        return new BatchResult(result,count);
    }

    private Cell geometry(ServerPlayer player,ServerLevel level,LoadedChunkCache<LevelChunk> chunks,int x,int y,int z,ContextVisibility.Point from,ContextVisibility.Point to){
        if(level.isOutsideBuildHeight(y))return Cell.UNKNOWN;
        int cx=Math.floorDiv(x,16),cz=Math.floorDiv(z,16);
        if(!scope.authorized(player,level,cx,cz))return Cell.UNKNOWN;
        LevelChunk chunk=chunks.get(cx,cz);
        if(chunk==null)return Cell.UNKNOWN;
        return loadedCell(chunk.getBlockState(x,y,z),x,y,z,from,to);
    }

    /** Owns one synchronous batch only. Null is a cached native miss, not an absent entry. */
    static final class LoadedChunkCache<T> {
        private final Long2ObjectOpenHashMap<T> chunks=new Long2ObjectOpenHashMap<>();
        private final LongFunction<? extends T> load;
        LoadedChunkCache(LongFunction<? extends T> load){this.load=Objects.requireNonNull(load);}
        T get(int cx,int cz){
            long key=((long)cx<<32)^(cz&0xffffffffL);
            T chunk=chunks.get(key);
            if(chunk!=null||chunks.containsKey(key))return chunk;
            chunk=load.apply(key);
            chunks.put(key,chunk);
            return chunk;
        }
    }

    // Construct lazily after vanilla registration. Explicit identities, rather than every non-occluding
    // block, keep unknown visual geometry conservative (notably graphics-dependent foliage).
    private static final class TransparentGeometry {
        static final Set<Block> BLOCKS=create();
        private static Set<Block> create(){
            Set<Block> blocks=new HashSet<>();
            blocks.add(Blocks.WATER);
            blocks.add(Blocks.GLASS);
            blocks.add(Blocks.GLASS_PANE);
            blocks.add(Blocks.TINTED_GLASS);
            blocks.addAll(Blocks.STAINED_GLASS.asList());
            blocks.addAll(Blocks.STAINED_GLASS_PANE.asList());
            return Set.copyOf(blocks);
        }
    }

    /** Classify only a state already obtained from an authorized loaded chunk. */
    static Cell loadedCell(BlockState state,int x,int y,int z,ContextVisibility.Point from,ContextVisibility.Point to){
        if(state.isAir()||TransparentGeometry.BLOCKS.contains(state.getBlock()))return Cell.CLEAR;
        // Only stable vanilla partial shapes are eligible for geometric proof. Other non-air geometry stays masked.
        if(!(state.getBlock() instanceof net.minecraft.world.level.block.SlabBlock)
            && !(state.getBlock() instanceof net.minecraft.world.level.block.StairBlock)) return Cell.BLOCKED;
        final var shape=state.getOcclusionShape();
        if(shape.isEmpty()) return Cell.BLOCKED;
        // Cached native local boxes; no neighbour callbacks, chunk generation, or second traversal of the world.
        for(final var box:shape.toAabbs()) {
            if(RayOcclusion.intersects(from,to, x+box.minX,y+box.minY,z+box.minZ,
                x+box.maxX,y+box.maxY,z+box.maxZ)) return Cell.BLOCKED;
        }
        return Cell.CLEAR;
    }
}
