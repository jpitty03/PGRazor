package dev.pgrazor;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.Random;

public final class WalkItineraryTest {
    private static void check(boolean ok,String text){if(!ok)throw new AssertionError(text);}
    private static void near(double a,double b){
        check(Math.abs(a-b)<.001,"distance "+a+" vs "+b);
    }
    private static WalkItinerary verify(MotionEngine e){
        WalkItinerary view=WalkItinerary.read(e);
        check(view!=null,"missing itinerary");
        double distance=0,lat=e.latitude,lon=e.longitude;
        for(int i=0;i<view.size();i++){
            distance+=RouteStart.meters(lat,lon,view.lat(i),view.lon(i));
            near(distance,view.distance(i));
            lat=view.lat(i);lon=view.lon(i);
        }
        near(distance,view.walk.remainingMeters(e.latitude,e.longitude));
        if(!view.interrupted){
            near(distance,e.routeProgress().finishMeters);
            near(view.distance(0),e.routeProgress().nextMeters);
            check(view.lat(0)==e.targetLatitude&&view.lon(0)==e.targetLongitude,"actual next target");
        }
        return view;
    }
    private static void names()throws Exception{
        MotionEngine e=new MotionEngine();e.position(0,0);
        double[][] points={{0,0},{0,.001},{0,.002}};
        String[] labels={"Skip","Start","Station","Café & Park"};
        e.walkUserRoute(points,false);e.numberRoute(1,"Rally",labels);labels[2]="Mutated";
        WalkItinerary view=verify(e);
        check(view.size()==2&&view.kind(0).equals("Stop 3/4")&&view.title(0).equals("Station"),"partial GPX");
        check(e.routeProgress().nextName.equals("Station"),"next label");
        e.speed(0);check(view.sameLeg(verify(e)),"paused by speed");
        e.editWalk(e.routeProgress(),Arrays.asList(new MotionEngine.Detour(.0002,0,"A"),
            new MotionEngine.Detour(.0002,.0003,"B")),false);
        WalkItinerary edited=verify(e);
        check(!view.sameLeg(edited)&&view.size()==2&&edited.size()==4,"stale confirmation");
        check(e.routeProgress().nextName.equals("A"),"detour takes priority");
        e.pause();e.position(0,.0001);
        WalkItinerary paused=verify(e);
        check(paused.interrupted&&!edited.sameLeg(paused),"interrupted");
        GpxRoute saved=paused.remaining();
        GpxRoute loaded=GpxCodec.read(new ByteArrayInputStream(GpxCodec.encode(saved)),"Walk").get(0);
        check(loaded.size()==4&&loaded.pointName(0).equals("A")&&loaded.pointName(1).equals("B")
            &&loaded.pointName(2).equals("Station")&&loaded.pointName(3).equals("Café & Park"),"remaining GPX");
        check(!e.walking&&e.resumeWalk(paused.walk),"saving left bookmark intact");
        e.editWalk(e.routeProgress(),Collections.emptyList(),false);
        check(e.routeProgress().nextName.equals("Station"),"restored labels");
        e.walkRoute(points);
        check(WalkItinerary.read(e)==null&&e.routeProgress().nextName.isEmpty(),"automation is private");
        e.stop();check(verify(e).title(0).equals("Station"),"original interruption");
        e.walkUserRoute(points,false);check(!view.walk.sameRoute(verify(e).walk),"new route identity");
        check(e.routeProgress().nextName.isEmpty(),"clear old labels");
        e.stopAndForgetWalk();check(WalkItinerary.read(e)==null,"forgot");
    }
    private static void boundaries(){
        MotionEngine e=new MotionEngine();e.position(0,0);e.speed(30);
        double[][] points={{0,.00001},{0,.00002},{0,.00003}};
        e.walkUserRoute(RouteStart.from(points,2,true),true);e.numberRoute(2,"Loop",new String[]{"A","B","C"});
        WalkItinerary approach=verify(e);
        check(approach.size()==4&&approach.title(0).equals("C")&&approach.title(1).equals("A")
            &&approach.title(3).equals("C")&&approach.kind(3).equals("Lap end"),"rotated loop");
        check(e.editWalk(e.routeProgress(),Collections.emptyList(),true),"finish lap");
        for(int i=0;i<100&&e.walking;i++){
            WalkItinerary loop=verify(e);
            check(loop.title(loop.size()-1).equals("C"),"lap end");
            if(loop.size()==1){
                e.pause();check(verify(e).size()==1,"only the closing leg");
                check(e.resumeWalk(e.interruptedWalk()),"restore closing leg");
            }
            e.step(.05);
        }
        check(!e.walking&&WalkItinerary.read(e)==null,"no phantom next lap");
        e.position(0,0);e.walkRoundTrip(new double[][]{{0,.00001},{0,0}});
        check(verify(e).kind(1).equals("Back to start"),"return is not numbered");
        e.step(.15);
        check(verify(e).size()==1&&verify(e).title(0).equals("Back to start"),"only return");
        e.step(.25);check(WalkItinerary.read(e)==null,"finished");
        double[][] large=new double[MotionEngine.MAX_ROUTE_STOPS][2];
        for(int i=0;i<large.length;i++)large[i][1]=.001+i*.0001;
        e.walkUserRoute(large,true);
        WalkItinerary full=verify(e);
        check(full.size()==large.length+1,"includes finish");
        try{full.remaining();throw new AssertionError("silently truncated oversized route");}
        catch(IllegalArgumentException expected){}
        e.position(0,.001);e.step(.01);
        check(verify(e).remaining().size()==large.length,"save at GPX limit");
    }
    public static void main(String[] args)throws Exception{
        names();boundaries();
        Random random=new Random(4251);
        for(int n=0;n<100;n++){
            MotionEngine e=new MotionEngine();e.position(30,179.99999);e.speed(30);
            double[][] points=new double[12][2];
            for(double[] p:points){p[0]=30+random.nextDouble()*.0001;p[1]=(n%2==0?1:-1)*(180-random.nextDouble()*.0001);}
            e.walkUserRoute(points,n%3==0);
            if(n%2==0)e.editWalk(e.routeProgress(),Collections.singletonList(new MotionEngine.Detour(30,-179.99999,"Pier")),false);
            for(int i=0;i<55&&e.walking;i++){verify(e);e.step(.1);}
        }
        System.out.println("PASS: named remaining GPX, paused walks, stale confirmations, lap and return boundaries, 5000 stops, 100 date-line walks");
    }
}
