package dev.pgrazor;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;

public final class RouteDraftTest {
    private static void check(boolean ok,String text){if(!ok)throw new AssertionError(text);}
    private static void reject(Runnable action){
        try{action.run();throw new AssertionError("Expected invalid edit");}
        catch(IllegalArgumentException expected){}
    }
    private static void same(RouteDraft a,RouteDraft b){
        check(a.size()==b.size() && a.loop==b.loop && a.imported==b.imported && a.name.equals(b.name),"draft metadata");
        check(Arrays.deepEquals(a.route().points(),b.route().points()),"point order");
        check(a.meters==b.meters,"distance");
        for(int i=0;i<a.size();i++)check(a.label(i).equals(b.label(i)),"stop label");
    }
    private static void damaged(File folder,byte[] data) throws Exception {
        Files.write(new File(folder,"draft.bin").toPath(),data);
        try{new RouteDraftStore(folder).load();throw new AssertionError("Accepted bad draft");}
        catch(IOException expected){}
    }
    private static String[] stops(RouteDraft draft){
        String[] result=new String[draft.size()];
        for(int i=0;i<result.length;i++)result[i]=draft.lat(i)+","+draft.lon(i);
        Arrays.sort(result);
        return result;
    }
    private static void timedTrips(){
        double[][] nearby={{0,0},{0,.001},{0,-.001},{0,.002},{0,.01}};
        reject(()->RouteComparison.roundTrip(0,0,nearby,1,5));
        reject(()->RouteComparison.roundTrip(0,0,nearby,5,0));
        reject(()->RouteComparison.roundTrip(0,0,nearby,0,5));
        reject(()->RouteComparison.roundTrip(0,0,nearby,1441,5));
        RouteComparison trip=RouteComparison.roundTrip(0,0,nearby,6,5);
        RouteDraft plan=trip.orders.get(trip.best);
        check(plan.size()==3&&plan.lon(0)==.001&&plan.lon(1)==.002&&plan.lon(2)==0,"reserve return leg");
        check(!trip.canStart(.0001,0,5)&&!trip.canStart(0,0,4)&&trip.canStart(0,0,5),"recheck start and speed");
        MotionEngine engine=new MotionEngine();
        engine.position(0,.1);
        reject(()->engine.walkRoundTrip(plan.route().points()));
        engine.position(0,0);engine.speed(5);engine.walkRoundTrip(plan.route().points());
        check(engine.routeProgress().numberedTotal==2,"origin is not a stop");
        int ticks=0;
        while(!engine.routeProgress().returning&&ticks++<1440)engine.step(.25);
        check(engine.routeProgress().returning&&engine.routeProgress().next==0,"return indicated");
        engine.pause();check(engine.interruptedWalk().returning&&engine.resumeWalk(engine.interruptedWalk()),"resume return");
        while(engine.walking&&ticks++<1440)engine.step(.25);
        check(!engine.walking&&engine.longitude==0&&engine.latitude==0,"round trip arrives within estimate");
        java.util.Random random=new java.util.Random(917);
        for(int run=0;run<100;run++){
            double[][] stops=new double[36][2];
            for(int i=0;i<stops.length;i++){
                stops[i][0]=random.nextDouble()*.018-.009;
                stops[i][1]=(179.999+random.nextDouble()*.018-.009+540)%360-180;
            }
            stops[0]=new double[]{0,-179.999};
            int minutes=6+random.nextInt(30);
            RouteComparison result=RouteComparison.roundTrip(0,179.999,stops,minutes,5);
            for(RouteDraft option:result.orders){
                int last=option.size()-1;
                check(!option.loop&&option.lat(last)==0&&option.lon(last)==179.999,"fixed date-line endpoint");
                check(option.walkMeters(0,179.999)<=minutes*5000.0/60+.00001,"round trip within budget");
            }
        }
        System.out.println("PASS: time limits, return labels, speed changes, 100 date-line round trips and uninterrupted arrival");
    }
    private static void comparison(){
        timedTrips();
        MotionEngine engine=new MotionEngine();
        engine.position(0,0);engine.walkUserRoute(new double[][]{{0,.01}},false);
        MotionEngine.RouteProgress walk=engine.routeProgress();
        MotionEngine.Detour a=new MotionEngine.Detour(0,.009,"A");
        MotionEngine.Detour b=new MotionEngine.Detour(0,.001,"B");
        MotionEngine.Detour repeated=new MotionEngine.Detour(0,.001,"C");
        java.util.List<MotionEngine.Detour> queue=new java.util.ArrayList<>(Arrays.asList(a,b,repeated));
        double via=walk.metersToRejoin(0,0,queue);
        check(RouteComparison.shorten(queue,0,0,walk)&&queue.get(2)==a,"fixed-end detour order");
        check(walk.metersToRejoin(0,0,queue)<via&&queue.containsAll(Arrays.asList(a,b,repeated)),"preserve repeated names");
        check(!RouteComparison.shorten(queue,0,0,walk)&&engine.routeProgress().detours.isEmpty(),"preview leaves route alone");
        double[][] points={{0,-.001},{0,.0004},{0,.002},{0,-.007},{0,.004}};
        RouteDraft draft=RouteDraft.from(new GpxRoute("East and west",points),true,false);
        RouteComparison plan=new RouteComparison(draft,0,0);
        RouteDraft best=plan.orders.get(plan.best);
        check(best.walkMeters(0,0)<draft.nearest(0,0).walkMeters(0,0)-100,"beat nearest");
        check(Arrays.deepEquals(draft.route().points(),points),"preserve input");
        check(new RouteComparison(best,0,0).best==0,"keep already short route");
        reject(()->new RouteComparison(draft,0,Double.NaN));
        reject(()->new RouteComparison(RouteDraft.EMPTY,0,0));
        RouteDraft single=RouteDraft.from(new GpxRoute("Nearby",new double[][]{{1,1}}),true,false);
        RouteComparison one=new RouteComparison(single,0,0,"Nearest next");
        check(one.orders.size()==1&&one.orders.get(one.best)==single,"one nearby stop");
        RouteDraft loop=RouteDraft.from(new GpxRoute("Loop",new double[][]{{0,1},{1,1},{1,0},{0,0}}),true,true);
        RouteComparison circle=new RouteComparison(loop,0,0);
        RouteDraft rotated=circle.orders.get(1);
        check(rotated.lat(0)==0&&rotated.lon(0)==0&&rotated.lon(1)==1&&Math.abs(loop.meters-rotated.meters)<.001,"rotate intact lap");
        RouteDraft date=RouteDraft.from(new GpxRoute("Date",new double[][]{{1,179.998},{1,-179.999},{1,-179.999}}),true,false);
        RouteBounds bounds=new RouteBounds(date,1,-179.998);
        check(bounds.width<.0001&&bounds.width>.00001,"dateline with approach");
        check(new RouteComparison(date,1,-179.998).orders.get(1).lon(0)==-179.999,"date line nearest");
        check(RouteComparison.duration(0,5).equals("0s")&&RouteComparison.duration(100,0).equals("Paused"),"zero speed and length");
        check(RouteComparison.duration(100,3.6).equals("1m 40s")&&RouteComparison.duration(5000,5).equals("1h 0m"),"time units");
        java.util.Random random=new java.util.Random(415);
        for(int k=0;k<100;k++){
            double[][] sample=new double[3+k%26][2];
            for(int i=1;i<sample.length;i++)sample[i]=new double[]{random.nextInt(10)*.001,random.nextInt(10)*.001};
            sample[0]=sample[2];
            RouteDraft original=RouteDraft.from(new GpxRoute("Test",sample),true,k%2==0);
            RouteComparison c=new RouteComparison(original,0,0);
            double meters=c.orders.get(c.best).walkMeters(0,0);
            check(meters<=original.walkMeters(0,0)+.01&&meters<=original.nearest(0,0).walkMeters(0,0)+.01,"no regression");
            for(RouteDraft option:c.orders){
                check(option.loop==original.loop&&option.imported&&option.name.equals(original.name),"flags");
                check(Arrays.equals(stops(original),stops(option)),"keep repeated stops");
            }
        }
        System.out.println("Route comparison: nearest "+RouteStart.distance(draft.nearest(0,0).walkMeters(0,0))
            +", refined "+RouteStart.distance(best.walkMeters(0,0))+"; 100 randomized routes passed");
    }
    private static void namedStops(File folder) throws Exception {
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream out=new java.io.DataOutputStream(bytes);
        out.writeInt(1);out.writeUTF("Legacy");out.writeBoolean(true);out.writeBoolean(false);out.writeInt(1);
        out.writeDouble(3);out.writeDouble(4);
        java.util.zip.CRC32 crc=new java.util.zip.CRC32();crc.update(bytes.toByteArray());out.writeInt((int)crc.getValue());
        Files.createDirectories(folder.toPath());
        Files.write(new File(folder,"draft.bin").toPath(),bytes.toByteArray());
        RouteDraftStore store=new RouteDraftStore(folder);
        RouteDraft old=store.load();
        check(old.label(0).isEmpty()&&old.lat(0)==3&&old.lon(0)==4&&old.name.equals("Legacy"),"read v1");
        RouteDraft draft=RouteDraft.from(new GpxRoute("Visits",new double[][]{{1,2},{0,0},{1,2}},
            new String[]{"Start","駅 🚌","Finish"}),true,true);
        RouteDraft moved=draft.move(2,0).remove(1).add(0,1,"Park");
        check(moved.label(0).equals("Finish")&&moved.label(1).equals("駅 🚌")&&moved.label(2).equals("Park"),"edit stop labels");
        check(draft.reverse().route().pointName(0).equals("Finish"),"reverse visits");
        RouteDraft sorted=draft.nearest(0,0);
        check(sorted.label(0).equals("駅 🚌")&&sorted.label(1).equals("Start")&&sorted.label(2).equals("Finish"),"sort visits");
        for(RouteDraft option:new RouteComparison(draft,0,0).orders){
            for(int i=0;i<option.size();i++)check((option.lat(i)==0)==option.label(i).equals("駅 🚌"),"comparison labels");
            store.save(option);same(option,new RouteDraftStore(folder).load());
        }
        System.out.println("PASS: read v1, save v2, preserve distinct names at repeated coordinates");
    }
    public static void main(String[] args) throws Exception {
        comparison();
        namedStops(new File(args[0],"named"));
        File folder=new File(args[0],"profile-a");
        RouteDraftStore writer=new RouteDraftStore(folder);
        RouteDraft blank=writer.load();
        check(blank.size()==0 && blank.route()==null,"missing draft");
        RouteDraft single=blank.add(0,179.99);
        check(!single.canStart(),"one manual stop");
        reject(()->single.add(0,179.99));
        reject(()->single.add(Double.NaN,1));
        reject(()->single.add(0,-181));
        reject(()->single.remove(1));
        reject(()->single.move(-1,0));
        RouteDraft draft=single.add(0,-179.99).add(.01,-179.99);
        check(draft.canStart() && draft.meters>3300 && draft.meters<3400,"dateline crossing");
        check(draft.loop(true).meters>5700 && draft.loop(true).meters<5900,"loop length");
        same(draft,draft.reverse().reverse());
        same(draft,draft.move(0,2).move(2,0));
        same(draft,draft.add(1,2).remove(3));
        same(single,draft.remove(1).remove(1));
        check(single.remove(0)==RouteDraft.EMPTY,"last removal");
        RouteDraft manual=blank;
        for(int i=0;i<50;i++)manual=manual.add(0,i);
        check(!manual.canAdd(),"manual limit");
        RouteDraft full=manual;
        reject(()->full.add(0,50));
        RouteBounds bounds=new RouteBounds(draft);
        check(bounds.width<0.001 && Math.abs(MapProjection.longitude(bounds.centerX))>179.99,"fit across dateline");
        check(Double.isFinite(new RouteBounds(single).pixels(300,400)),"fit one pin");
        double[][] zigzag={{0,.00004},{0,.00001},{0,.00003},{0,.00002},{0,.00001}};
        RouteDraft unsorted=RouteDraft.from(new GpxRoute("Short walk",zigzag),true,false);
        RouteDraft nearest=unsorted.nearest(0,0);
        reject(()->unsorted.nearest(Double.NaN,0));
        check(Arrays.deepEquals(nearest.route().points(),new double[][]{zigzag[1],zigzag[4],zigzag[3],zigzag[2],zigzag[0]}),"nearest with duplicate");
        check(nearest.nearest(0,0)==nearest && nearest.walkMeters(0,0)<unsorted.walkMeters(0,0),"stable shorter order");
        check(unsorted.loop(true).nearest(0,0).loop,"keep loop");
        check(unsorted.lon(0)==zigzag[0][1],"original order preserved");
        MotionEngine walker=new MotionEngine();walker.latitude=0;walker.longitude=0;walker.speedKmh=3.6;
        walker.walkRoute(nearest.route().points(),false);
        walker.step(.25);
        check(walker.walking && walker.longitude>0 && walker.longitude<.00001,"walk first leg gradually");
        for(int i=0;i<20;i++)walker.step(.25);
        check(!walker.walking && walker.routeProgress().visited==5 && Math.abs(walker.longitude-.00004)<1e-10,"walk every stop");
        RouteDraft tie=RouteDraft.from(new GpxRoute("Tie",new double[][]{{0,-1},{0,1}}),true,false);
        check(tie.nearest(0,0)==tie,"first tie wins");
        check(draft.nearest(0,-179.99).lon(0)==-179.99,"nearest across date line");
        writer.save(draft.loop(true));
        RouteDraftStore reopen=new RouteDraftStore(folder);
        same(draft.loop(true),reopen.load());
        check(new RouteDraftStore(new File(args[0],"profile-b")).load().size()==0,"profile isolation");
        reopen.save(draft.reverse());
        try{writer.save(blank);throw new AssertionError("Stale editor erased draft");}
        catch(IOException expected){}
        same(draft.reverse(),writer.load());
        writer.save(blank);check(reopen.load().size()==0,"clear");
        RouteDraft one=RouteDraft.from(new GpxRoute("Single",new double[][]{{1,2}}),true,false);
        writer.save(one);check(reopen.load().canStart(),"one-stop GPX");
        double[][] points=new double[GpxCodec.MAX_POINTS][2];
        for(int i=0;i<points.length;i++){points[i][0]=i/1000.0;points[i][1]=179.9;}
        RouteDraft large=RouteDraft.from(new GpxRoute("仙台 🗺",points),true,true);
        check(large.nearest(0,179.9)==large,"5000 stop plan");
        RouteComparison fullPlan=new RouteComparison(large,0,179.9);
        check(fullPlan.orders.get(fullPlan.best).size()==5000,"compare full GPX");
        writer.save(large);same(large,reopen.load());
        check(!large.canAdd() && large.size()==5000,"large route");
        byte[] data=Files.readAllBytes(new File(folder,"draft.bin").toPath());
        damaged(folder,Arrays.copyOf(data,data.length-1));
        data[100]^=1;damaged(folder,data);
        damaged(folder,new byte[100000]);
        damaged(folder,new byte[0]);
        RouteDraftStore recovery=new RouteDraftStore(folder);
        try{recovery.load();throw new AssertionError();}catch(IOException expected){}
        recovery.save(draft);same(draft,reopen.load());
        System.out.println("PASS: route draft edits, distance, isolation, stale writers, corruption and 5000-point recovery");
        for(int i=1;i<args.length;i++){
            File file=new File(args[i]);
            try(FileInputStream in=new FileInputStream(file)){
                for(GpxRoute route:GpxCodec.read(in,file.getName())){
                    RouteDraft sample=RouteDraft.from(route,true,true);
                    recovery.save(sample);same(sample,reopen.load());
                    System.out.println(file.getName()+" | "+sample.size()+" stops | round trip OK");
                }
            }
        }
    }
}
