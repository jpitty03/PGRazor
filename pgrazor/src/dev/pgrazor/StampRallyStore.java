package dev.pgrazor;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The imported stamp rallies and their progress, kept in one JSON file in the app's files directory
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
    private final List<StampRallyData> rallies = new ArrayList<>();
    private boolean walk, catchRewards, spinStops, stampStops = true, listOpen = true, visitOnly;

    private StampRallyStore(File file) { this.file = file; }

    public static StampRallyStore get(Context context) {
        synchronized (LOCK) {
            if (instance == null) {
                StampRallyStore store = new StampRallyStore(new File(context.getApplicationContext().getFilesDir(), FILE));
                store.load();
                instance = store;
            }
            return instance;
        }
    }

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
    public void setWalk(boolean value) throws IOException { synchronized (LOCK) { walk = value; save(); } }
    /** Whether the dialog shows the rally list unfolded. */
    public boolean listOpen() { synchronized (LOCK) { return listOpen; } }
    public void setListOpen(boolean value) throws IOException { synchronized (LOCK) { listOpen = value; save(); } }
    /** Catch a collection reward's Pokémon (Auto throw) instead of running from it. */
    public boolean catchRewards() { synchronized (LOCK) { return catchRewards; } }
    public void setCatchRewards(boolean value) throws IOException { synchronized (LOCK) { catchRewards = value; save(); } }
    /** Stamp the PokéStop at each point (it has a stamp). */
    public boolean stampStops() { synchronized (LOCK) { return stampStops; } }
    public void setStampStops(boolean value) throws IOException { synchronized (LOCK) { stampStops = value; save(); } }
    /** Also spin the PokéStop at each point, waiting out the cooldown first. */
    public boolean spinStops() { synchronized (LOCK) { return spinStops; } }
    public void setSpinStops(boolean value) throws IOException { synchronized (LOCK) { spinStops = value; save(); } }
    /** Only go to each point: no stamps, spins or reward catches, and no change to the tour's progress. */
    public boolean visitOnly() { synchronized (LOCK) { return visitOnly; } }
    public void setVisitOnly(boolean value) throws IOException { synchronized (LOCK) { visitOnly = value; save(); } }

    StampRallyData useRoute(GpxRoute route) throws IOException {
        double[][] points = route.points();
        Set<String> keys = new HashSet<>();
        for (double[] p : points) keys.add(p[0] + "," + p[1]);
        if (keys.size() != points.length) throw new IOException("This tour contains repeated stops.");
        synchronized (LOCK) {
            for (StampRallyData r : rallies) {
                if (r.size() != points.length) continue;
                if (!keys.contains(r.latitude(0) + "," + r.longitude(0))) continue;
                Set<String> remaining = new HashSet<>(keys);
                for (int i = 0; i < r.size(); i++)
                    if (!remaining.remove(r.latitude(i) + "," + r.longitude(i))) break;
                if (remaining.isEmpty()) return r;
            }
            return add(route.name, points);
        }
    }

    public StampRallyData add(String name, double[][] points) throws IOException {
        synchronized (LOCK) {
            if (rallies.size() >= MAX_RALLIES) throw new IOException("You can keep at most " + MAX_RALLIES + " tours. Delete one first.");
            StampRallyData r = new StampRallyData(UUID.randomUUID().toString(), name, points, "", 0);
            rallies.add(r);
            try { save(); } catch (IOException e) { rallies.remove(r); throw e; }
            return r;
        }
    }
    public void rename(String id, String name) throws IOException { synchronized (LOCK) { StampRallyData r = need(id); r.rename(name); save(); } }
    public void reset(String id) throws IOException { synchronized (LOCK) { need(id).reset(); save(); } }
    public void delete(String id) throws IOException { synchronized (LOCK) { rallies.remove(need(id)); save(); } }
    public void setState(String id, int point, char state) throws IOException {
        synchronized (LOCK) { StampRallyData r = find(id); if (r == null) return; r.setState(point, state, System.currentTimeMillis()); save(); }
    }

    private StampRallyData need(String id) throws IOException {
        StampRallyData r = find(id);
        if (r == null) throw new IOException("That tour no longer exists.");
        return r;
    }

    private void load() {
        rallies.clear();
        if (!file.isFile()) return;
        try (InputStream in = new FileInputStream(file)) {
            if (file.length() > MAX_FILE_BYTES) throw new IOException("Tour file is too large.");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) bytes.write(buf, 0, n);
            JSONObject root = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            walk = root.optBoolean("walk", false);
            // One setting now; an earlier per-mode pair carries over as the one for the chosen travel mode.
            catchRewards = root.has("catchRewards") ? root.optBoolean("catchRewards", false)
                : walk ? root.optBoolean("catchWalk", true) : root.optBoolean("catchTeleport", false);
            spinStops = root.optBoolean("spinStops", false);
            visitOnly = root.optBoolean("visitOnly", false);
            stampStops = root.optBoolean("stampStops", true);
            listOpen = root.optBoolean("listOpen", true);
            JSONArray list = root.optJSONArray("rallies");
            for (int i = 0; list != null && i < list.length() && rallies.size() < MAX_RALLIES; i++) {
                try {
                    JSONObject o = list.getJSONObject(i);
                    JSONArray flat = o.getJSONArray("points");
                    if (flat.length() % 2 != 0 || flat.length() > GpxCodec.MAX_POINTS * 2) throw new IllegalArgumentException("Invalid tour length.");
                    double[][] points = new double[flat.length() / 2][];
                    for (int j = 0; j < points.length; j++) points[j] = new double[]{flat.getDouble(2 * j), flat.getDouble(2 * j + 1)};
                    rallies.add(new StampRallyData(o.getString("id"), o.getString("name"), points, o.optString("states", ""), o.optLong("completedAt", 0)));
                } catch (JSONException | IllegalArgumentException skipped) {
                    Control.event("stamp-rally", "Skipped an unreadable tour: " + skipped.getMessage());
                }
            }
        } catch (IOException | JSONException e) {
            Control.event("stamp-rally", "Could not read tours: " + e.getMessage());
        }
    }

    private void save() throws IOException {
        if (file.length() > MAX_FILE_BYTES) throw new IOException("Tour file is too large. Saved data was left intact.");
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("walk", walk);
            root.put("catchRewards", catchRewards);
            root.put("spinStops", spinStops);
            root.put("visitOnly", visitOnly);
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
                o.put("states", r.statesText());
                o.put("completedAt", r.completedAt());
                list.put(o);
            }
            root.put("rallies", list);
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(file)) { tmp.delete(); throw new IOException("Could not save tours."); }
        } catch (JSONException e) {
            throw new IOException("Could not save tours.", e);
        }
    }
}
