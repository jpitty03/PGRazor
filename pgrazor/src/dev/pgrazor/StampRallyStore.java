package dev.pgrazor;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The imported stamp rallies and their progress, kept in one JSON file per profile
 * (separate from settings, so a settings import never touches them). Written atomically after every
 * change. Thread-safe: the session records results from the event thread while the dialog edits.
 */
public final class StampRallyStore {
    public static final int MAX_RALLIES = 50;
    private static final String FILE = "pgrazor-stamp-rallies.json";
    private static final Object LOCK = new Object();
    private static StampRallyStore instance;

    private static final int MAX_FILE_BYTES = 16 * 1024 * 1024;
    private final File file;
    private boolean damaged;
    private final List<StampRallyData> rallies = new ArrayList<>();
    private boolean walk, catchRewards, spinStops, stampStops = true, listOpen = true;

    private StampRallyStore(File file) { this.file = file; }

    public static StampRallyStore get(Context context) {
        synchronized (LOCK) {
            if (instance == null) {
                StampRallyStore store = new StampRallyStore(AccountProfiles.file(context.getApplicationContext(),FILE));
                store.load();
                instance = store;
            }
            return instance;
        }
    }

    boolean damaged() { synchronized (LOCK) { return damaged; } }

    /** The rallies by name. */
    public List<StampRallyData> list() {
        synchronized (LOCK) {
            List<StampRallyData> out = new ArrayList<>(rallies);
            out.sort((x, y) -> x.name().compareToIgnoreCase(y.name()));
            return out;
        }
    }
    public StampRallyData find(String id) {
        synchronized (LOCK) { for (StampRallyData r : rallies) if (r.id.equals(id)) return r; return null; }
    }
    public boolean walk() { synchronized (LOCK) { return walk; } }
    public void setWalk(boolean value) throws IOException { synchronized (LOCK) { boolean old = walk; walk = value; commit(() -> walk = old); } }
    /** Whether the dialog shows the rally list unfolded. */
    public boolean listOpen() { synchronized (LOCK) { return listOpen; } }
    public void setListOpen(boolean value) throws IOException { synchronized (LOCK) { boolean old = listOpen; listOpen = value; commit(() -> listOpen = old); } }
    /** Catch a collection reward's Pokémon (Auto throw) instead of running from it. */
    public boolean catchRewards() { synchronized (LOCK) { return catchRewards; } }
    public void setCatchRewards(boolean value) throws IOException { synchronized (LOCK) { boolean old = catchRewards; catchRewards = value; commit(() -> catchRewards = old); } }
    /** Stamp the PokéStop at each point (it has a stamp). */
    public boolean stampStops() { synchronized (LOCK) { return stampStops; } }
    public void setStampStops(boolean value) throws IOException { synchronized (LOCK) { boolean old = stampStops; stampStops = value; commit(() -> stampStops = old); } }
    /** Also spin the PokéStop at each point, waiting out the cooldown first. */
    public boolean spinStops() { synchronized (LOCK) { return spinStops; } }
    public void setSpinStops(boolean value) throws IOException { synchronized (LOCK) { boolean old = spinStops; spinStops = value; commit(() -> spinStops = old); } }

    StampRallyData useRoute(GpxRoute route) throws IOException {
        double[][] points = route.points();
        Map<String,String> names = new HashMap<>();
        for (int i = 0; i < points.length; i++)
            names.put(TourStops.key(points[i][0],points[i][1]),route.pointName(i));
        if (names.size() != points.length) throw new IOException("This tour contains repeated stops.");
        synchronized (LOCK) {
            for (StampRallyData r : rallies) {
                if (r.size() != points.length) continue;
                if (!names.containsKey(TourStops.key(r.latitude(0),r.longitude(0)))) continue;
                Map<String,String> remaining = new HashMap<>(names);
                String[] previous = r.labels(), enriched = previous.clone();
                boolean changed = false;
                for (int i = 0; i < r.size(); i++) {
                    String label = remaining.remove(TourStops.key(r.latitude(i),r.longitude(i)));
                    if (label == null) break;
                    if (!label.isEmpty() && (previous[i] == null || previous[i].isEmpty())) {
                        enriched[i] = label; changed = true;
                    }
                }
                if (!remaining.isEmpty()) continue;
                if (changed) {
                    r.labels(enriched);
                    commit(() -> r.labels(previous));
                }
                return r;
            }
            return add(route,points);
        }
    }

    public StampRallyData add(String name, double[][] points) throws IOException {
        GpxRoute route = new GpxRoute(name,points);
        synchronized (LOCK) { return add(route,route.points()); }
    }

    private StampRallyData add(GpxRoute route,double[][] points) throws IOException {
        if (rallies.size() >= MAX_RALLIES) throw new IOException("You can keep at most " + MAX_RALLIES + " tours. Delete one first.");
        StampRallyData r = new StampRallyData(UUID.randomUUID().toString(),route.name,points,"",0);
        String[] labels = new String[route.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = route.pointName(i);
        r.labels(labels);
        rallies.add(r);
        commit(() -> rallies.remove(r));
        return r;
    }

    public void rename(String id,String name) throws IOException {
        synchronized (LOCK) {
            StampRallyData r = need(id);
            String old = r.name();
            r.rename(name);
            commit(() -> r.rename(old));
        }
    }
    public void delete(String id) throws IOException {
        synchronized (LOCK) {
            StampRallyData r = need(id);
            int index = rallies.indexOf(r);
            rallies.remove(index);
            commit(() -> rallies.add(index,r));
        }
    }
    public void reset(String id) throws IOException {
        synchronized (LOCK) {
            StampRallyData r = need(id);
            String before = r.statesText(); long completed = r.completedAt();
            r.reset();
            commit(() -> r.restore(before,completed));
        }
    }
    public void setState(String id, int point, char state) throws IOException {
        synchronized (LOCK) {
            StampRallyData r = need(id);
            String before = r.statesText(); long completed = r.completedAt();
            r.setState(point,state,System.currentTimeMillis());
            commit(() -> r.restore(before,completed));
        }
    }

    private void commit(Runnable rollback) throws IOException {
        try { save(); }
        catch (IOException failed) { rollback.run(); throw failed; }
        catch (RuntimeException failed) { rollback.run(); throw new IOException("Could not save tours.",failed); }
    }

    private StampRallyData need(String id) throws IOException {
        StampRallyData r = find(id);
        if (r == null) throw new IOException("That tour no longer exists.");
        return r;
    }

    private void load() {
        rallies.clear();
        if (!file.exists()) return;
        try (InputStream in = new FileInputStream(file)) {
            if (file.length() > MAX_FILE_BYTES) throw new IOException("Tour file is too large.");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) bytes.write(buf, 0, n);
            JSONObject root = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            if (root.has("version") && root.getInt("version") != 1) throw new IOException("Unknown saved tour format.");
            walk = root.optBoolean("walk", false);
            // One setting now; an earlier per-mode pair carries over as the one for the chosen travel mode.
            catchRewards = root.has("catchRewards") ? root.optBoolean("catchRewards", false)
                : walk ? root.optBoolean("catchWalk", true) : root.optBoolean("catchTeleport", false);
            spinStops = root.optBoolean("spinStops", false);
            stampStops = root.optBoolean("stampStops", true);
            listOpen = root.optBoolean("listOpen", true);
            JSONArray list = root.getJSONArray("rallies");
            if (list.length() > MAX_RALLIES) throw new IOException("Too many saved tours.");
            for (int i = 0; i < list.length(); i++) {
                try {
                    JSONObject o = list.getJSONObject(i);
                    JSONArray flat = o.getJSONArray("points");
                    if (flat.length() % 2 != 0 || flat.length() > GpxCodec.MAX_POINTS * 2) throw new IllegalArgumentException("Invalid tour length.");
                    double[][] points = new double[flat.length() / 2][];
                    for (int j = 0; j < points.length; j++) points[j] = new double[]{flat.getDouble(2 * j), flat.getDouble(2 * j + 1)};
                    String states = o.optString("states","");
                    if (!states.isEmpty() && (states.length() != points.length || !states.matches("[0-4]+")))
                        throw new IllegalArgumentException("Invalid tour progress.");
                    StampRallyData tour = new StampRallyData(o.getString("id"),o.getString("name"),points,
                        states,o.optLong("completedAt",0));
                    if (find(tour.id) != null) throw new IllegalArgumentException("Duplicate tour ID.");
                    if (o.has("labels")) {
                        JSONArray saved = o.getJSONArray("labels");
                        if (saved.length() != points.length) throw new IllegalArgumentException("Incomplete stop names.");
                        String[] labels = new String[points.length];
                        for (int j = 0; j < labels.length; j++) labels[j] = saved.getString(j);
                        tour.labels(labels);
                    }
                    rallies.add(tour);
                } catch (JSONException | IllegalArgumentException skipped) {
                    damaged = true;
                    Control.event("stamp-rally", "Skipped an unreadable tour: " + skipped.getMessage());
                }
            }
        } catch (IOException | JSONException e) {
            damaged = true;
            Control.event("stamp-rally", "Could not read tours: " + e.getMessage());
        }
    }

    private void save() throws IOException {
        if (damaged) throw new IOException("Tour file is unreadable. Saved data was left intact.");
        if (file.length() > MAX_FILE_BYTES) throw new IOException("Tour file is too large. Saved data was left intact.");
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("walk", walk);
            root.put("catchRewards", catchRewards);
            root.put("spinStops", spinStops);
            root.put("stampStops", stampStops);
            root.put("listOpen", listOpen);
            JSONArray list = new JSONArray();
            for (StampRallyData r : rallies) {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("name", r.name());
                JSONArray flat = new JSONArray();
                for (int i = 0; i < r.size(); i++) { flat.put(r.latitude(i)); flat.put(r.longitude(i)); }
                o.put("points", flat);
                JSONArray labels = new JSONArray();
                boolean named = false;
                for (String label : r.labels()) {
                    labels.put(label == null ? "" : label);
                    if (label != null && !label.isEmpty()) named = true;
                }
                if (named) o.put("labels",labels);
                o.put("states", r.statesText());
                o.put("completedAt", r.completedAt());
                list.put(o);
            }
            root.put("rallies", list);
            byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_FILE_BYTES) throw new IOException("Tour file would exceed 16 MB. Saved data was left intact.");
            File tmp = new File(file.getPath() + ".tmp");
            try {
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(bytes);
                    out.getFD().sync();
                }
                try { Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING); }
                catch (IOException e) { throw new IOException("Could not save tours.", e); }
            } finally { if (tmp.isFile()) tmp.delete(); }
        } catch (JSONException e) {
            throw new IOException("Could not save tours.", e);
        }
    }
}
