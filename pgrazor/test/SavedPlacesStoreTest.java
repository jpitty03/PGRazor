package dev.pgrazor;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

public final class SavedPlacesStoreTest {
    static final class Memory implements SharedPreferences {
        final Map<String,String> data = new ConcurrentHashMap<>();
        boolean fail;
        public String getString(String key,String fallback) { return data.getOrDefault(key,fallback); }
        public Editor edit() {
            return new Editor() {
                final Map<String,String> pending = new HashMap<>();
                public Editor putString(String key,String value) { pending.put(key,value); return this; }
                public boolean commit() {
                    pending.forEach((key,value)->{ if(value==null)data.remove(key);else data.put(key,value); });
                    if(fail){fail=false;return false;}
                    return true;
                }
            };
        }
    }

    static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    interface Operation { void run() throws IOException; }
    static void rejects(Operation op) {
        try { op.run(); throw new AssertionError("Expected rejection"); }
        catch (IllegalArgumentException | IOException expected) {}
    }
    static SavedPlaces.Entry place(String name) {return new SavedPlaces.Entry(name,10.0,20.0);}

    public static void main(String[] args)throws Exception{
        Memory memory = new Memory();
        Context context = new Context(memory);
        SavedPlaces map = new SavedPlaces(context), menu = new SavedPlaces(context);
        SavedPlaces.Entry first = place("First"), second = new SavedPlaces.Entry("Café",0,-179.99,"Market");
        map.add(first);menu.add(second);
        FavoriteCatalog catalog=new FavoriteCatalog(map.read(),0,179.99,0,true);
        check(catalog.find("CAFE market",false).size()==1,"accent and folder search");
        check(catalog.find("0.000000, -179.99",false).size()==1,"coordinate search");
        check(catalog.find("",true).get(0).place.id.equals(second.id),"nearest across date line");
        check(catalog.find("",false).get(0).place.id.equals(first.id),"saved order preserved");
        check(catalog.rows.get(1).km<3,"distance wraps at dateline");
        check(new FavoriteCatalog(map.read(),Double.NaN,0,0,false).rows.get(0).distance().isEmpty(),"unknown location");
        menu.edit(first,"Library","Public");
        rejects(()->map.delete(first));
        rejects(()->map.edit(first,"Stale",""));
        rejects(()->menu.add(place("library")));
        SavedPlaces.Entry edited=map.read().entries.get(0);
        check(edited.folder.equals("Public")&&edited.id.equals(first.id)&&edited.latitude==first.latitude,"edit preserves ID and point");
        int index=map.delete(edited);menu.insert(edited,index);
        check(map.read().entries.get(0).id.equals(first.id),"undo restores order");
        memory.fail=true;
        rejects(()->map.delete(edited));
        check(menu.read().entries.size()==2,"failed commit restored in-memory copy");
        List<SavedPlaces.Entry> input=new ArrayList<>(Arrays.asList(place("Library"),place("new"),place("NEW")));
        for(int i=0;i<50;i++)input.add(place("P"+i));
        SavedPlaces.Plan plan=SavedPlaces.plan(map.read(),input);
        check(plan.candidates.size()==51&&plan.available==48&&plan.duplicates==2&&plan.full==3,"review counts");
        check(map.read().entries.size()==2,"review must not write");
        rejects(()->map.importReviewed(plan.candidates));
        menu.add(place("P2"));
        rejects(()->map.importReviewed(plan.candidates.subList(0,4)));
        check(menu.read().entries.size()==3,"no partial import after conflict");
        map.importReviewed(Collections.singletonList(plan.candidates.get(50)));
        check(menu.read().entries.size()==4&&menu.read().entries.get(3).name.equals("P49"),"only checked places");
        String raw=memory.data.get("places");
        String broken=raw.substring(0,raw.length()-1)+",{\"id\":null}]";
        memory.data.put("places",broken);
        check(map.read().damaged&&map.read().entries.size()==4,"partial recovery");
        menu.add(place("Recovered"));
        check(broken.equals(memory.data.get("recovered-from"))&&!map.read().damaged,"original backed up");
        memory.data.put("places","x".repeat(65537));
        rejects(()->menu.add(place("Blocked")));
        check(memory.data.get("places").length()==65537,"do not overwrite oversized storage");

        memory.data.clear();
        ExecutorService pool=Executors.newFixedThreadPool(8);
        try {
            CountDownLatch start=new CountDownLatch(1);
            List<Future<?>> jobs=new ArrayList<>();
            for(int i=0;i<SavedPlaces.LIMIT;i++){
                String name="Place "+i;
                jobs.add(pool.submit(()->{start.await();new SavedPlaces(context).add(place(name));return null;}));
            }
            start.countDown();
            for(Future<?> job:jobs)job.get(10,TimeUnit.SECONDS);
        }finally{pool.shutdownNow();}
        check(menu.read().entries.size()==SavedPlaces.LIMIT&&!map.read().damaged,"concurrent saves");
        rejects(()->map.add(place("Overflow")));
        System.out.println("PASS Favorites store, search, import, recovery, undo and 50 concurrent saves");
    }
}
