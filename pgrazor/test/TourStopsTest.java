package dev.pgrazor;

import android.content.Context;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import dev.pgrazor.TourStops.Filter;

public final class TourStopsTest {
    static void require(boolean result,String label) { if (!result) throw new AssertionError(label); }
    static StampRallyStore restart(File root) throws Exception {
        java.lang.reflect.Field field = StampRallyStore.class.getDeclaredField("instance");
        field.setAccessible(true);
        field.set(null,null);
        return StampRallyStore.get(new Context(root));
    }
    interface Save { void run() throws IOException; }
    static void fail(Save save) throws IOException {
        try { save.run(); throw new AssertionError("Invalid write succeeded"); }
        catch (IOException expected) {}
    }
    public static void main(String[] args) throws Exception {
        File root = new File(args[0]);
        StampRallyStore store = restart(root);
        double[][] coords = {{0,1},{0,2},{0,3},{0,4},{0,5}};
        StampRallyData first = store.add("My tour",coords);
        String id = first.id;
        for (int i = 0; i < 5; i++) store.setState(id,i,"03124".charAt(i));
        GpxRoute reordered = new GpxRoute("New name",new double[][]{{0,5},{0,3},{-0.0,1},{0,2},{0,4}},
            new String[]{"Pier","Hill","Café & A","Park","Shrine"});
        StampRallyData same = store.useRoute(reordered);
        require(same == first && store.list().size() == 1 && same.name().equals("My tour"),"Reopen by coordinates");
        require(same.statesText().equals("03124") && same.pointName(3).equals("Shrine"),"Remap labels, keep states");
        StampRallyData loaded = restart(root).find(id);
        require(loaded.stamped() == 2 && loaded.visited() == 4 && loaded.pointName(0).equals("Café & A"),"Reload");
        TourStops stops = new TourStops(loaded);
        stops.locate(0,5);
        String states = loaded.statesText();
        require(stops.match(states,Filter.STAMPED,"",false).equals(Arrays.asList(2,3)),"Stamped includes already");
        require(stops.match(states,Filter.SPUN,"",false).equals(Collections.singletonList(4)),"Spun only");
        require(stops.match(states,Filter.MISSED,"#2",false).equals(Collections.singletonList(1)),"Original number");
        require(stops.match(states,Filter.MISSED,"#20",false).isEmpty(),"Exact number");
        require(stops.match(states,Filter.PENDING,"CAFE",false).equals(Collections.singletonList(0)),"Accent insensitive");
        List<Integer> left = stops.match(states,Filter.LEFT,"",true);
        require(left.equals(Arrays.asList(1,0)),"Nearest unresolved");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GpxCodec.write(out,stops.route(left));
        GpxRoute back = GpxCodec.read(new ByteArrayInputStream(out.toByteArray()),"test").get(0);
        require(back.size() == 2 && back.pointName(0).equals("Café & A") && back.pointName(1).equals("Park")
            && back.points()[0][1] == 1 && states.equals(loaded.statesText()),"Filtered export preserves file order and progress");
        File other = new File(root,"second");
        require(other.mkdir() && restart(other).list().isEmpty(),"Separate profile directory");
        StampRallyStore current = restart(root);
        StampRallyData persisted = current.find(id);
        File file = new File(root,"pgrazor-stamp-rallies.json");
        File blocked = new File(root,file.getName()+".tmp");
        require(blocked.mkdir(),"Block temporary file");
        fail(() -> current.reset(id));
        fail(() -> current.delete(id));
        fail(() -> current.rename(id,"Lost"));
        fail(() -> current.setState(id,0,StampRallyData.SPUN));
        fail(() -> current.setWalk(true));
        require(!current.walk() && current.find(id) == persisted && persisted.statesText().equals(states)
            && persisted.name().equals("My tour"),"Failed writes rolled back");
        require(blocked.delete() && restart(root).find(id).statesText().equals(states),"Saved file intact");
        current.setState(id,0,StampRallyData.SPUN);
        require(current.find(id).complete(),"Completion");
        long time = current.find(id).completedAt();
        require(time > 0 && restart(root).find(id).completedAt() == time,"Completion persisted");
        for (String unknown : new String[]{"{\"version\":2,\"rallies\":[]}",
                "{\"rallies\":[{\"id\":\"old\",\"name\":\"Saved\",\"points\":[0,1],\"states\":\"9\"}]}"}) {
            byte[] original = unknown.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            Files.write(file.toPath(),original);
            StampRallyStore protectedStore = restart(root);
            require(protectedStore.damaged(),"Unsupported progress");
            fail(() -> protectedStore.setWalk(true));
            require(Arrays.equals(original,Files.readAllBytes(file.toPath())),"Preserve unsupported progress");
        }
        byte[] broken = {123,34,97};
        Files.write(file.toPath(),broken);
        StampRallyStore damaged = restart(root);
        require(damaged.damaged(),"Unreadable file protected");
        fail(() -> damaged.add("No overwrite",coords));
        require(damaged.list().isEmpty() && Arrays.equals(broken,Files.readAllBytes(file.toPath())),"No data loss");
        double[][] full = new double[GpxCodec.MAX_POINTS][2];
        for (int i = 0; i < full.length; i++) full[i][1] = i * .001;
        GpxRoute many = new GpxRoute("Large",full);
        GpxRoute duplicate = new GpxRoute("Duplicate",new double[][]{{0,0}},new String[]{"Origin"});
        GpxRoute combined = TourStops.combine("Combined",Arrays.asList(many,duplicate));
        require(combined.size() == full.length && combined.pointName(0).equals("Origin"),"Duplicate at limit enriches name");
        fail(() -> TourStops.combine("Too many",Arrays.asList(many,new GpxRoute("One",new double[][]{{1,1}}))));
        try (InputStream in = Files.newInputStream(Paths.get(args[1]))) {
            for (GpxRoute route : GpxCodec.read(in,"Shared")) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                GpxCodec.write(data,route);
                GpxRoute copy = GpxCodec.read(new ByteArrayInputStream(data.toByteArray()),"Shared").get(0);
                for (int i = 0; i < route.size(); i++) require(copy.pointName(i).equals(route.pointName(i)),"Published label");
            }
        }
        System.out.println("PASS tour progress · profile isolation, legacy labels, reload, search, filtered GPX, write rollback and 5,000 stops");
    }
}
