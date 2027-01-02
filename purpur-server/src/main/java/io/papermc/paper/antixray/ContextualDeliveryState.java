package io.papermc.paper.antixray;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.Objects;

/** Per-connection chunk scope and disclosed identities. All mutation belongs to the server thread. */
final class ContextualDeliveryState<T> {
    private final Long2ObjectOpenHashMap<LongLinkedOpenHashSet> chunks=new Long2ObjectOpenHashMap<>();
    private final LongLinkedOpenHashSet candidates=new LongLinkedOpenHashSet();
    private final Long2ObjectOpenHashMap<T> disclosed=new Long2ObjectOpenHashMap<>();
    // Owner-only generation for a stable delivered scope. Queue rotation and a verified reveal do not change it.
    private long generation;
    long generation(){return generation;}
    boolean sameGeneration(long expected){return generation==expected;}
    boolean tracked(long chunk){return chunks.containsKey(chunk);}
    int pending(){return candidates.size();}
    long next(){long pos=candidates.firstLong();candidates.addAndMoveToLast(pos);return pos;}
    void prioritize(long chunk,int quota){
        final LongLinkedOpenHashSet owned=chunks.get(chunk);if(owned==null)return;
        final int count=Math.min(quota,owned.size());
        for(int i=0;i<count;i++){
            long pos=owned.firstLong();owned.addAndMoveToLast(pos);
            if(candidates.contains(pos))candidates.addAndMoveToFirst(pos);
        }
    }
    boolean known(long pos,T identity){return identity!=null&&Objects.equals(disclosed.get(pos),identity);}
    void beginChunk(long chunk,long[] positions){
        forgetChunk(chunk);
        // A null value denotes a tracked chunk that currently has no candidate positions.
        // Keep its membership without allocating an empty linked set for every such chunk.
        chunks.put(chunk,positions.length==0?null:new LongLinkedOpenHashSet(positions));
        for(long pos:positions)candidates.add(pos);
        generation++;
    }
    void observe(long chunk,long pos,T identity){
        LongLinkedOpenHashSet owned=chunks.get(chunk);
        if(owned==null){
            if(!chunks.containsKey(chunk))return;
            if(identity==null){
                if(candidates.remove(pos)|(disclosed.remove(pos)!=null))generation++;
                return;
            }
            if(known(pos,identity))return;
            owned=new LongLinkedOpenHashSet();chunks.put(chunk,owned);
        }
        if(identity==null){
            final boolean changed=owned.remove(pos)|candidates.remove(pos)|(disclosed.remove(pos)!=null);
            if(owned.isEmpty())chunks.put(chunk,null);
            if(changed)generation++;
            return;
        }
        if(!known(pos,identity)){
            if((disclosed.remove(pos)!=null)|owned.add(pos)|candidates.add(pos))generation++;
        }
    }
    void revealIfCurrent(long expected,long chunk,long pos,T identity){
        if(sameGeneration(expected))reveal(chunk,pos,identity);
    }
    void reveal(long chunk,long pos,T identity){
        LongLinkedOpenHashSet owned=chunks.get(chunk);
        if(owned==null||!owned.contains(pos)||identity==null)return;
        candidates.remove(pos);disclosed.put(pos,identity);
    }
    void forgetChunk(long chunk){
        if(!chunks.containsKey(chunk))return;
        LongLinkedOpenHashSet owned=chunks.remove(chunk);generation++;
        if(owned==null)return;
        var iterator=owned.iterator();while(iterator.hasNext()){long pos=iterator.nextLong();candidates.remove(pos);disclosed.remove(pos);}
    }
    void clear(){chunks.clear();candidates.clear();disclosed.clear();generation++;}
}
