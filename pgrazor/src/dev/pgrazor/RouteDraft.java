package dev.pgrazor;

import java.util.Arrays;

/** Immutable editor state. Unchanged stops are shared with earlier undo entries. */
final class RouteDraft {
    static final int MANUAL_LIMIT=50;
    static final RouteDraft EMPTY=new RouteDraft("Route",false,false,new Stop[0]);
    final String name;
    final boolean imported,loop;
    final double meters;
    private static final class Stop {
        final double lat,lon;
        final String label;
        Stop(double lat,double lon,String label){this.lat=lat;this.lon=lon;this.label=label;}
    }
    private final Stop[] points;

    private RouteDraft(String name,boolean imported,boolean loop,Stop[] points){
        this.name=name;this.imported=imported;this.loop=loop;this.points=points;
        double length=0;
        for(int i=1;i<size();i++)length+=leg(i-1,i);
        if(loop && size()>1)length+=leg(size()-1,0);
        meters=length;
    }
    static RouteDraft from(GpxRoute route,boolean imported,boolean loop){
        if(!imported && route.size()>MANUAL_LIMIT)throw new IllegalArgumentException("Too many manual stops.");
        double[][] coords=route.points();
        Stop[] stops=new Stop[coords.length];
        for(int i=0;i<coords.length;i++)stops[i]=new Stop(coords[i][0],coords[i][1],route.pointName(i));
        return new RouteDraft(route.name,imported,loop,stops);
    }
    int size(){return points.length;}
    double lat(int i){return points[i].lat;}
    double lon(int i){return points[i].lon;}
    double leg(int a,int b){return RouteStart.meters(lat(a),lon(a),lat(b),lon(b));}
    boolean canStart(){return size()>=(imported?1:2);}
    boolean canAdd(){return size()<MANUAL_LIMIT;}
    String label(int i){return points[i].label;}
    GpxRoute route(){
        if(size()==0)return null;
        double[][] coords=new double[size()][];
        String[] labels=new String[size()];
        for(int i=0;i<size();i++){coords[i]=new double[]{lat(i),lon(i)};labels[i]=label(i);}
        return new GpxRoute(name,coords,labels);
    }
    // The last component keeps repeated visits to the same coordinates distinct during sorting.
    double[][] indexedPoints(){
        double[][] result=new double[size()][];
        for(int i=0;i<size();i++)result[i]=new double[]{lat(i),lon(i),i};
        return result;
    }
    RouteDraft ordered(double[][] order){
        Stop[] next=new Stop[size()];
        for(int i=0;i<size();i++)next[i]=points[(int)order[i][2]];
        return Arrays.equals(points,next)?this:new RouteDraft(name,imported,loop,next);
    }
    RouteDraft loop(boolean value){return value==loop?this:new RouteDraft(name,imported,value,points);}
    RouteDraft add(double lat,double lon){return add(lat,lon,null);}
    RouteDraft add(double lat,double lon,String label){
        if(!canAdd())throw new IllegalArgumentException("The manual route is full.");
        if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)
            throw new IllegalArgumentException("Choose a valid map pin.");
        if(size()>0 && RouteStart.meters(lat,lon,lat(size()-1),lon(size()-1))<0.01)
            throw new IllegalArgumentException("That pin is already the last stop.");
        Stop[] next=Arrays.copyOf(points,size()+1);
        next[size()]=new Stop(lat,lon,GpxRoute.cleanLabel(label));
        return new RouteDraft(name,imported,loop,next);
    }
    RouteDraft remove(int index){
        if(index<0||index>=size())throw new IllegalArgumentException("Choose a stop.");
        if(size()==1)return EMPTY;
        Stop[] next=Arrays.copyOf(points,size()-1);
        System.arraycopy(points,index+1,next,index,size()-index-1);
        return new RouteDraft(name,imported,loop,next);
    }
    RouteDraft move(int index,int target){
        if(index<0||target<0||index>=size()||target>=size())throw new IllegalArgumentException("Choose a stop.");
        if(target==index)return this;
        Stop[] next=points.clone();
        if(target<index)System.arraycopy(points,target,next,target+1,index-target);
        else System.arraycopy(points,index+1,next,index,target-index);
        next[target]=points[index];
        return new RouteDraft(name,imported,loop,next);
    }
    double walkMeters(double lat,double lon){
        return size()==0?0:meters+RouteStart.meters(lat,lon,lat(0),lon(0));
    }
    RouteDraft nearest(double lat,double lon){
        return ordered(AutoWalkPlanner.nearestOrder(lat,lon,indexedPoints(),size()));
    }
    RouteDraft reverse(){
        if(size()<2)return this;
        Stop[] next=new Stop[size()];
        for(int i=0;i<size();i++)next[i]=points[size()-1-i];
        return new RouteDraft(name,imported,loop,next);
    }
}
