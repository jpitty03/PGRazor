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
    }
    private static void damaged(File folder,byte[] data) throws Exception {
        Files.write(new File(folder,"draft.bin").toPath(),data);
        try{new RouteDraftStore(folder).load();throw new AssertionError("Accepted bad draft");}
        catch(IOException expected){}
    }
    public static void main(String[] args) throws Exception {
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
