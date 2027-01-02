package io.papermc.paper.antixray;

/** Inclusive segment / native occlusion-box intersection. Edge contacts remain occluded. */
final class RayOcclusion {
    private static final double PAD=1e-9;
    private RayOcclusion() {}
    static boolean intersects(ContextVisibility.Point from,ContextVisibility.Point to,
                              double minX,double minY,double minZ,double maxX,double maxY,double maxZ){
        return intersects(from.x(),from.y(),from.z(),to.x(),to.y(),to.z(),minX,minY,minZ,maxX,maxY,maxZ);
    }
    static boolean intersects(double x0,double y0,double z0,double x1,double y1,double z1,
                              double minX,double minY,double minZ,double maxX,double maxY,double maxZ){
        double lo=0,hi=1;
        double dx=x1-x0,dy=y1-y0,dz=z1-z0;
        minX-=PAD;minY-=PAD;minZ-=PAD;maxX+=PAD;maxY+=PAD;maxZ+=PAD;
        if(dx==0){if(x0<minX||x0>maxX)return false;}
        else {double a=(minX-x0)/dx,b=(maxX-x0)/dx;lo=Math.max(lo,Math.min(a,b));hi=Math.min(hi,Math.max(a,b));if(lo>hi)return false;}
        if(dy==0){if(y0<minY||y0>maxY)return false;}
        else {double a=(minY-y0)/dy,b=(maxY-y0)/dy;lo=Math.max(lo,Math.min(a,b));hi=Math.min(hi,Math.max(a,b));if(lo>hi)return false;}
        if(dz==0){if(z0<minZ||z0>maxZ)return false;}
        else {double a=(minZ-z0)/dz,b=(maxZ-z0)/dz;lo=Math.max(lo,Math.min(a,b));hi=Math.min(hi,Math.max(a,b));}
        return lo<=hi;
    }
}
