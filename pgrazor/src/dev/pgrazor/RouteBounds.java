package dev.pgrazor;

import java.util.Arrays;

/** Fit the smallest longitude arc by excluding its largest empty gap, including across 180°. */
final class RouteBounds {
    final double centerX,centerY,width,height;
    RouteBounds(RouteDraft draft){this(draft,Double.NaN,Double.NaN);}
    RouteBounds(RouteDraft draft,double lat,double lon){
        if(draft.size()==0)throw new IllegalArgumentException("Choose a route.");
        boolean include=Double.isFinite(lat)&&Double.isFinite(lon);
        double[] x=new double[draft.size()+(include?1:0)];
        double north=1,south=0;
        if(include){x[draft.size()]=MapProjection.x(lon);north=south=MapProjection.y(lat);}
        for(int i=0;i<draft.size();i++){
            x[i]=MapProjection.x(draft.lon(i));
            double y=MapProjection.y(draft.lat(i));
            north=Math.min(north,y);south=Math.max(south,y);
        }
        Arrays.sort(x);
        double gap=1+x[0]-x[x.length-1],west=x[0];
        for(int i=1;i<x.length;i++){
            double delta=x[i]-x[i-1];
            if(delta>gap){gap=delta;west=x[i];}
        }
        width=Math.max(0,1-gap);height=south-north;
        centerX=MapProjection.wrap(west+width/2);centerY=(north+south)/2;
    }
    double pixels(int availableWidth,int availableHeight){
        return Math.min(availableWidth/Math.max(width,1e-12),availableHeight/Math.max(height,1e-12));
    }
}
