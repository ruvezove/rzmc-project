package io.papermc.paper.antixray;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Server-side, conservative visibility policy for already-approved candidates.
 * No world or network reads are performed here. The trusted adapter supplies a
 * bounded immutable snapshot of loaded geometry and an authoritative viewpoint.
 */
public final class ContextVisibility {
    public enum Cell { CLEAR, BLOCKED, UNKNOWN }
    public enum Decision { REVEAL, KEEP_MASKED, DEFER }
    public record Point(double x,double y,double z) {
        public Point {
            if (!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)
                || Math.abs(x)>30_000_001 || Math.abs(y)>30_000_001 || Math.abs(z)>30_000_001)
                throw new IllegalArgumentException("Invalid world position");
        }
    }
    public record Block(int x,int y,int z) {}
    @FunctionalInterface
    public interface Snapshot {
        /** Unknown/unloaded/unstable geometry MUST return UNKNOWN. */
        Cell at(int x,int y,int z);
    }
    @FunctionalInterface
    interface RaySnapshot {
        /** Loaded, scoped geometry only; an uncertain ray must never be clear. */
        Cell at(int x,int y,int z,Point origin,Point end);
    }
    private static final int[][] FACES = {{-1,0,0},{1,0,0},{0,-1,0},{0,1,0},{0,0,-1},{0,0,1}};
    private static final double EPS = 1e-6;
    private static final double TIE = 1e-10;
    private final Point origin;
    private final RaySnapshot snapshot;
    private final ViewField field;
    private final double rangeSquared;
    private final int maxCache;
    private final Map<Block,Decision> cache = new HashMap<>();
    private int remaining;
    private boolean exhausted;

    /**
     * New session whenever authoritative origin, world, policy, or snapshot
     * revision changes. Never use one session for multiple players.
     * Work budget is in snapshot lookups, independent of number of candidates.
     */
    ContextVisibility(Point origin,Snapshot snapshot,double range,int readBudget,int maxCache) {
        this(origin, snapshot, range, readBudget, maxCache, null);
    }
    ContextVisibility(Point origin,Snapshot snapshot,double range,int readBudget,int maxCache,ViewField field) {
        this(origin,adapt(snapshot),range,readBudget,maxCache,field);
    }
    private static RaySnapshot adapt(Snapshot snapshot) {
        Objects.requireNonNull(snapshot);
        return (x,y,z,from,to)->snapshot.at(x,y,z);
    }
    ContextVisibility(Point origin,RaySnapshot snapshot,double range,int readBudget,int maxCache,ViewField field) {
        this.origin=Objects.requireNonNull(origin);
        this.snapshot=Objects.requireNonNull(snapshot);
        this.field=field;
        if(!Double.isFinite(range)||range<=0||range>1024||readBudget<1||maxCache<0||maxCache>65536)
            throw new IllegalArgumentException("Invalid policy limit");
        this.rangeSquared=range*range;
        this.remaining=readBudget;
        this.maxCache=maxCache;
    }
    public int remainingReads(){return remaining;}

    /** The caller must first apply all existing baseline protection. */
    public Decision classify(Block target, boolean baselineAllows) {
        Objects.requireNonNull(target);
        if(!baselineAllows) return Decision.KEEP_MASKED;
        Decision known=cache.get(target);
        if(known!=null) return known;
        exhausted=false;
        Decision result=classifyUncached(target);
        if(result!=Decision.DEFER && cache.size()<maxCache) cache.put(target,result);
        return result;
    }
    private Decision classifyUncached(Block b) {
        double cx=b.x+0.5,cy=b.y+0.5,cz=b.z+0.5;
        // Check each outward face. Only exposed, geometrically traceable faces
        // may reveal the candidate; the actual protected cell is not traversed.
        for(int[] f:FACES){
            double x=cx+f[0]*(.5+EPS),y=cy+f[1]*(.5+EPS),z=cz+f[2]*(.5+EPS);
            double dx=x-origin.x,dy=y-origin.y,dz=z-origin.z;
            if(dx*dx+dy*dy+dz*dz>rangeSquared) continue;
            if(field!=null && !field.contains(x,y,z)) continue;
            // A ray aimed at the back of this face must not enter via the target.
            if((origin.x-x)*f[0]+(origin.y-y)*f[1]+(origin.z-z)*f[2]<=0) continue;
            if(trace(x,y,z)) return Decision.REVEAL;
            if(exhausted) return Decision.DEFER;
        }
        return Decision.KEEP_MASKED;
    }
    private boolean clear(int x,int y,int z,Point endpoint) {
        if(remaining<=0){exhausted=true;return false;}
        --remaining;
        return snapshot.at(x,y,z,origin,endpoint)==Cell.CLEAR;
    }
    private static int floor(double d){return (int)Math.floor(d);}
    private static double first(double p,int cell,double delta) {
        if(delta>0) return ((double)cell+1.0-p)/delta;
        if(delta<0) return (p-cell)/(-delta);
        return Double.POSITIVE_INFINITY;
    }
    private static double stepTime(double delta){return delta==0?Double.POSITIVE_INFINITY:1.0/Math.abs(delta);}
    private boolean trace(double ex,double ey,double ez) {
        int x=floor(origin.x),y=floor(origin.y),z=floor(origin.z);
        int tx=floor(ex),ty=floor(ey),tz=floor(ez);
        double dx=ex-origin.x,dy=ey-origin.y,dz=ez-origin.z;
        int sx=Double.compare(dx,0),sy=Double.compare(dy,0),sz=Double.compare(dz,0);
        double nx=first(origin.x,x,dx),ny=first(origin.y,y,dy),nz=first(origin.z,z,dz);
        double ix=stepTime(dx),iy=stepTime(dy),iz=stepTime(dz);
        Point endpoint=new Point(ex,ey,ez);
        if(!clear(x,y,z,endpoint)) return false;
        while(x!=tx||y!=ty||z!=tz) {
            // Conservative edge/corner traversal; every touched neighbouring
            // voxel at a coincident boundary must be known clear.
            double t=Math.min(nx,Math.min(ny,nz));
            if(!Double.isFinite(t)||t>1+TIE) return false;
            int mask=(Math.abs(nx-t)<=TIE?1:0)|(Math.abs(ny-t)<=TIE?2:0)|(Math.abs(nz-t)<=TIE?4:0);
            if(mask==0) return false;
            for(int m=mask;m>0;m=(m-1)&mask) {
                if(!clear(x+((m&1)!=0?sx:0),y+((m&2)!=0?sy:0),z+((m&4)!=0?sz:0),endpoint)) return false;
            }
            if((mask&1)!=0){x+=sx;nx+=ix;}
            if((mask&2)!=0){y+=sy;ny+=iy;}
            if((mask&4)!=0){z+=sz;nz+=iz;}
        }
        return true;
    }
}
