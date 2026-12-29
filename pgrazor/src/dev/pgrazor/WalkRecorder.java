package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/** One explicit recording, scoped to this process and profile. Only integrated movement is sampled. */
final class WalkRecorder {
    private static final double SPACING_M=20, MIN_LEG_M=1;
    // MotionEngine integrates at most a quarter second, even after a delayed tick.
    private static final double MAX_FRAME_M=Math.ceil(MotionEngine.MAX_SPEED_KMH/3.6*.25);
    private static final double TURN_COSINE=Math.cos(Math.toRadians(25));
    private static final class Point {
        final double lat,lon;
        String label="";
        Point(double lat,double lon){this.lat=lat;this.lon=lon;}
    }
    private final List<Point> points=new ArrayList<>();
    private double lat,lon,meters,anchorLength,referenceLat,referenceLon;
    private int markers;
    private String reason="";
    private boolean recording;
    private long session;
    static final class Preview {
        final long session;
        final GpxRoute route;
        final boolean loop;
        Preview(long session,GpxRoute route,boolean loop){
            this.session=session;this.route=route;this.loop=loop;
        }
    }
    private Preview savedPreview;
    synchronized Preview savedPreview(){return savedPreview;}
    synchronized Preview rememberPreview(Preview source,GpxRoute route,boolean loop){
        if(source.session!=session||recording||!present())return null;
        savedPreview=new Preview(session,route,loop);
        return savedPreview;
    }
    synchronized void forgetPreview(Preview source){
        if(savedPreview==source)savedPreview=null;
    }

    synchronized boolean active(){return recording;}
    synchronized boolean present(){return !points.isEmpty();}
    synchronized int marks(){return markers;}
    synchronized long session(){return session;}
    synchronized double distance(){return meters;}
    synchronized String reason(){return reason;}
    synchronized int size(){return points.size()+(pending()?1:0);}

    synchronized void start(double x,double y){
        if(present())throw new IllegalStateException("Save or discard the previous recording first.");
        if(!AutoWalkPlanner.valid(x,y))throw new IllegalArgumentException("Waiting for a valid position.");
        session++;recording=true;lat=x;lon=y;append(x,y);
    }
    synchronized void clear(){
        savedPreview=null;points.clear();markers=0;recording=false;meters=0;anchorLength=0;reason="";session++;
    }
    synchronized void clearSaved(long expected){
        if(session==expected&&!recording)clear();
    }

    private Point last(){return points.get(points.size()-1);}
    private boolean pending(){return present()&&(last().lat!=lat||last().lon!=lon);}
    private void append(double x,double y){
        points.add(new Point(x,y));anchorLength=0;
        referenceLat=x;referenceLon=y;
        if(points.size()>=GpxCodec.MAX_POINTS){
            reason="Reached the GPX limit of "+GpxCodec.MAX_POINTS+" points.";recording=false;
        }
    }

    synchronized void finish(String why){
        if(!recording)return;
        recording=false;reason=why;
        if(pending())append(lat,lon);
    }
    synchronized boolean mark(){
        if(!recording||(!pending()&&!last().label.isEmpty()))return false;
        if(pending())append(lat,lon);
        last().label="Stop "+(++markers);
        return true;
    }

    synchronized void sample(double fromLat,double fromLon,double x,double y){
        if(!recording)return;
        if(fromLat!=lat||fromLon!=lon||!AutoWalkPlanner.valid(x,y)){
            finish("Position changed. Kept the path before the jump.");return;
        }
        if(lat==x&&lon==y)return;
        double step=RouteStart.meters(lat,lon,x,y);
        if(step>MAX_FRAME_M){finish("Position changed. Kept the path before the jump.");return;}
        Point a=last();
        if(anchorLength>=MIN_LEG_M && step>0){
            double cos=Math.cos(Math.toRadians(a.lat));
            double dx=Math.IEEEremainder(referenceLon-a.lon,360)*cos,dy=referenceLat-a.lat;
            double vx=Math.IEEEremainder(y-lon,360)*cos,vy=x-lat;
            if(dx*vx+dy*vy<TURN_COSINE*Math.hypot(dx,dy)*Math.hypot(vx,vy)){
                append(lat,lon);
                if(!recording)return;
            }
        }
        if(anchorLength<MIN_LEG_M){referenceLat=x;referenceLon=y;}
        lat=x;lon=y;meters+=step;anchorLength+=step;
        if(anchorLength>=SPACING_M)append(x,y);
    }

    synchronized GpxRoute route(boolean reverse,boolean markedOnly){
        if(recording)throw new IllegalStateException("Finish recording first.");
        int count=markedOnly?markers:points.size();
        if(count<2)throw new IllegalStateException("Choose at least two points.");
        double[][] coords=new double[count][];
        String[] names=new String[count];
        int i=0;
        for(Point p:points){
            if(markedOnly&&p.label.isEmpty())continue;
            int target=reverse?count-1-i:i;
            coords[target]=new double[]{p.lat,p.lon};names[target]=p.label;i++;
        }
        return new GpxRoute((markedOnly?"Marked stops":"Recorded walk")+(reverse?" · reverse":""),coords,names);
    }
}
