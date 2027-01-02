package io.papermc.paper.antixray;

import io.papermc.paper.configuration.type.EngineMode;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.phys.Vec3;
import org.purpurmc.purpur.RzmcConfig;

/** Opt-in native ore projection, layered on top of the ordinary HIDE engine. */
public final class NativeContextualProjection {
    private static final ContextualPolicySettings SETTINGS=new ContextualPolicySettings(true,128,16000,4000,512,128);
    private static MinecraftServer coordinatorServer;
    private static ContextualVisibilityCoordinator coordinator;
    private final ContextualDeliveryState<Block> delivery=new ContextualDeliveryState<>();
    private ServerLevel currentLevel;
    private long verifiedReveal=Long.MIN_VALUE;
    private long verifiedGeneration;
    private Block verifiedIdentity;
    public static boolean relevant(Packet<?> packet){
        return packet instanceof ClientboundBlockUpdatePacket||packet instanceof ClientboundSectionBlocksUpdatePacket
            ||packet instanceof ClientboundLevelChunkWithLightPacket||packet instanceof ClientboundForgetLevelChunkPacket||packet instanceof ClientboundBundlePacket;
    }
    public static boolean enabled(ServerPlayer player){
        return RzmcConfig.rzmcContextualAntiXray&&player.level().paperConfig().anticheat.antiXray.enabled
            &&player.level().paperConfig().anticheat.antiXray.engineMode==EngineMode.HIDE;
    }
    private void clearVerifiedReveal(){verifiedIdentity=null;verifiedReveal=Long.MIN_VALUE;verifiedGeneration=0;}
    private void world(ServerLevel level){if(currentLevel!=level){currentLevel=level;delivery.clear();clearVerifiedReveal();}}
    private void deactivate(){
        if(currentLevel!=null){currentLevel=null;delivery.clear();}
        clearVerifiedReveal();
    }
    private static final java.util.Set<Block> ORES=java.util.Set.of(Blocks.COAL_ORE,Blocks.DEEPSLATE_COAL_ORE,
        Blocks.IRON_ORE,Blocks.DEEPSLATE_IRON_ORE,Blocks.COPPER_ORE,Blocks.DEEPSLATE_COPPER_ORE,
        Blocks.GOLD_ORE,Blocks.DEEPSLATE_GOLD_ORE,Blocks.REDSTONE_ORE,Blocks.DEEPSLATE_REDSTONE_ORE,
        Blocks.LAPIS_ORE,Blocks.DEEPSLATE_LAPIS_ORE,Blocks.DIAMOND_ORE,Blocks.DEEPSLATE_DIAMOND_ORE,
        Blocks.EMERALD_ORE,Blocks.DEEPSLATE_EMERALD_ORE,Blocks.ANCIENT_DEBRIS,Blocks.NETHER_QUARTZ_ORE,Blocks.NETHER_GOLD_ORE);
    private static boolean ore(BlockState state){return ORES.contains(state.getBlock());}
    private static BlockState mask(ServerLevel level,int y){
        if(level.dimension()==Level.NETHER)return Blocks.NETHERRACK.defaultBlockState();
        if(level.dimension()==Level.END)return Blocks.END_STONE.defaultBlockState();
        return (y<0?Blocks.DEEPSLATE:Blocks.STONE).defaultBlockState();
    }
    private static boolean scoped(ServerPlayer player,ServerLevel level,int cx,int cz){
        return player.level()==level&&level.getChunkSource().chunkMap.isChunkTracked(player,cx,cz);
    }
    private static ContextualVisibilityCoordinator coordinator(MinecraftServer server){
        if(coordinatorServer!=server){coordinatorServer=server;coordinator=new ContextualVisibilityCoordinator(server,NativeContextualProjection::scoped,SETTINGS);}
        return coordinator;
    }
    /** Build fresh palettes for affected sections. Unaffected sections and the native baseline codec are retained.
     * The returned section array is read-only, borrowed for immediate synchronous packet serialization only.
     * A non-null array also marks contextual delivery even when no replacement was necessary.
     */
    public LevelChunkSection[] prepareChunk(ServerPlayer player,ServerLevel level,LevelChunk chunk,boolean baseline){
        if(!baseline||!enabled(player)||!level.getServer().isSameThread())return null;
        world(level);
        final LevelChunkSection[] source=chunk.getSections();
        LevelChunkSection[] projected=source;
        final ChunkPos chunkPos=chunk.getPos();
        final int baseX=chunkPos.x()<<4,baseZ=chunkPos.z()<<4;
        LongArrayList positions=null;
        for(int i=0;i<source.length;i++){
            LevelChunkSection section=source[i];if(!section.maybeHas(NativeContextualProjection::ore))continue;
            int sy=level.getSectionYFromSectionIndex(i),baseY=sy<<4;
            // Keep the fresh native palette and presets even when the conservative palette predicate has no matching cell.
            var states=level.palettedContainerFactory().createForBlockStates(level,chunkPos,sy);
            // A 16-aligned native section does not cross the sign boundary used by mask().
            positions=fillSection(section.getStates(),states,mask(level,baseY),baseX,baseY,baseZ,positions);
            projected=replaceSection(source,projected,i,new LevelChunkSection(states,section.getBiomes().copy()));
        }
        delivery.beginChunk(chunkPos.pack(),positions==null?it.unimi.dsi.fastutil.longs.LongArrays.EMPTY_ARRAY:positions.toLongArray());
        return projected;
    }
    static <T> T[] replaceSection(T[] source,T[] projected,int index,T replacement){
        if(projected[index]==replacement)return projected;
        if(projected==source)projected=source.clone();
        projected[index]=replacement;return projected;
    }
    /** Destination is a fresh, thread-confined native palette. Order and preset handling are unchanged. */
    static LongArrayList fillSection(PalettedContainerRO<BlockState> source,PalettedContainer<BlockState> states,
        BlockState host,int baseX,int baseY,int baseZ,LongArrayList positions){
        final var strategy=states.strategy;
        for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            BlockState state=source.get(x,y,z);
            if(ore(state)){
                if(positions==null)positions=new LongArrayList();
                positions.add(BlockPos.asLong(baseX+x,baseY+y,baseZ+z));
                state=host;
            }
            // Native set(index,value) is the same palette insertion used by the coordinate setter.
            // The destination is exclusively owned until section creation; no monitor or acquisition is required.
            states.set(strategy.getIndex(x,y,z),state);
        }
        return positions;
    }
    private BlockState update(ServerPlayer player,BlockPos pos,BlockState state,boolean owningThread){
        ServerLevel level=player.level();
        if(!owningThread)return ore(state)?mask(level,pos.getY()):state;
        world(level);
        long chunk=ChunkPos.pack(pos),key=pos.asLong();
        if(!delivery.tracked(chunk)){
            if(!ore(state))return state;
            final LevelChunk nativeChunk=level.getChunkIfLoaded(pos.getX()>>4,pos.getZ()>>4);
            if(nativeChunk!=null&&!level.chunkPacketBlockController.shouldModify(player,nativeChunk))return state;
            return mask(level,pos.getY());
        }
        if(!ore(state)){delivery.observe(chunk,key,null);return state;}
        final BlockState actual=level.getBlockStateIfLoaded(pos);
        if(actual==null||actual.getBlock()!=state.getBlock())return mask(level,pos.getY());
        delivery.observe(chunk,key,state.getBlock());
        if((verifiedReveal==key&&verifiedIdentity==state.getBlock()&&delivery.sameGeneration(verifiedGeneration))||delivery.known(key,state.getBlock()))return state;
        return mask(level,pos.getY());
    }
    @SuppressWarnings("unchecked")
    public Packet<?> filter(ServerPlayer player,Packet<?> packet,boolean owningThread){
        if(!enabled(player))return packet;
        if(owningThread)world(player.level());
        if(packet instanceof ClientboundForgetLevelChunkPacket forget){if(owningThread)delivery.forgetChunk(forget.pos().pack());return packet;}
        if(packet instanceof ClientboundBlockUpdatePacket block){BlockState state=update(player,block.getPos(),block.getBlockState(),owningThread);return state==block.getBlockState()?packet:new ClientboundBlockUpdatePacket(block.getPos(),state);}
        if(packet instanceof ClientboundSectionBlocksUpdatePacket section)return section.rzmcProject((pos,state)->update(player,pos,state,owningThread));
        if(packet instanceof ClientboundLevelChunkWithLightPacket chunkPacket&&!chunkPacket.chunkData().rzmcContextualProjected()){
            if(!owningThread)return null;
            ServerLevel level=player.level();LevelChunk chunk=level.getChunkIfLoaded(chunkPacket.x(),chunkPacket.z());
            if(chunk==null)return null;
            boolean baseline=level.chunkPacketBlockController.shouldModify(player,chunk);
            if(!baseline)return packet;
            LevelChunkSection[] sections=prepareChunk(player,level,chunk,true);
            return new ClientboundLevelChunkWithLightPacket(chunk,level.getLightEngine(),null,null,true,sections);
        }
        if(packet instanceof ClientboundBundlePacket bundle){
            List<Packet<? super ClientGamePacketListener>> packets=ContextualBundleProjection.map(bundle.subPackets(),
                sub->(Packet<? super ClientGamePacketListener>)filter(player,sub,owningThread));
            return packets==null?packet:new ClientboundBundlePacket(packets);
        }
        return packet;
    }
    /** Owner-thread delivery only. No authorization or delivery generation is retained by an async sender. */
    public void tick(ServerPlayer player){
        if(!enabled(player)){deactivate();return;}
        ServerLevel level=player.level();world(level);int pending=delivery.pending();if(pending==0)return;
        final Vec3 eye=player.getEyePosition(),look=player.getLookAngle();if(!eye.isFinite()||!look.isFinite()||look.lengthSqr()==0)return;
        final var field=new ViewField(new ContextVisibility.Point(eye.x,eye.y,eye.z),look.x,look.y,look.z);
        // Keep nearby cave faces responsive while still advancing the global candidate queue.
        final int cx=((int)Math.floor(eye.x))>>4,cz=((int)Math.floor(eye.z))>>4;
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)if(dx!=0||dz!=0)delivery.prioritize(ChunkPos.pack(cx+dx,cz+dz),24);
        delivery.prioritize(ChunkPos.pack(cx,cz),128);
        List<NativeVisibilityAdapter.Candidate> candidates=null;
        for(int i=0;i<Math.min(pending,512)&&delivery.pending()>0&&(candidates==null||candidates.size()<64);i++){
            long key=delivery.next();int x=BlockPos.getX(key),y=BlockPos.getY(key),z=BlockPos.getZ(key);
            double dx=x+.5-eye.x,dy=y+.5-eye.y,dz=z+.5-eye.z;
            if(dx*dx+dy*dy+dz*dz>128.0*128.0||!field.contains(x+.5,y+.5,z+.5))continue;
            BlockPos pos=BlockPos.of(key);long chunk=ChunkPos.pack(pos);
            if(!scoped(player,level,x>>4,z>>4)){delivery.forgetChunk(chunk);continue;}
            BlockState state=level.getBlockStateIfLoaded(pos);
            if(state==null)continue;
            if(!ore(state)){delivery.observe(chunk,key,null);continue;}
            LevelChunk nativeChunk=level.getChunkIfLoaded(x>>4,z>>4);
            if(nativeChunk==null||!level.chunkPacketBlockController.shouldModify(player,nativeChunk))continue;
            if(candidates==null)candidates=new ArrayList<>(64);
            candidates.add(new NativeVisibilityAdapter.Candidate(new ContextVisibility.Block(x,y,z),true));
        }
        if(candidates==null)return;
        final long generation=delivery.generation();
        var result=coordinator(level.getServer()).classify(player,candidates);
        for(int i=0;i<candidates.size();i++)if(result.decisionAt(i)==ContextVisibility.Decision.REVEAL){
            if(currentLevel!=level||player.level()!=level||!delivery.sameGeneration(generation))return;
            final var candidate=candidates.get(i).block();
            BlockPos pos=new BlockPos(candidate.x(),candidate.y(),candidate.z());long key=pos.asLong();BlockState state=level.getBlockStateIfLoaded(pos);
            if(state==null||!ore(state))continue;
            verifiedReveal=key;verifiedIdentity=state.getBlock();verifiedGeneration=generation;
            try{
                player.connection.send(new ClientboundBlockUpdatePacket(pos,state));
                // Reentrant owner callbacks may change a scope or block before send returns.
                // Never record that old observation in the replacement generation.
                if(currentLevel==level&&player.level()==level&&delivery.sameGeneration(generation)){
                    final BlockState current=level.getBlockStateIfLoaded(pos);
                    if(current!=null&&current.getBlock()==state.getBlock())delivery.revealIfCurrent(generation,ChunkPos.pack(pos),key,state.getBlock());
                }
            }finally{clearVerifiedReveal();}
        }
    }
}
