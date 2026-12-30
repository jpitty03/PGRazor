package dev.pgrazor;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Favorites: a small app-private destination library. Call persistence methods off the UI thread. */
public final class SavedPlaces {
    public static final int LIMIT = 200;
    public static final int NAME_LIMIT = 40;
    // Allow full-length names and folders, including JSON escapes, for all 200 entries.
    static final int JSON_LIMIT = 128 * 1024;
    private final SharedPreferences preferences;

    public static final class Entry {
        public final String id, name;
        /** Optional group name ("" for none), shown with the place; set by an import. */
        public final String folder;
        public final double latitude, longitude;
        public Entry(String name, double latitude, double longitude) {
            this(UUID.randomUUID().toString(), name, latitude, longitude, "");
        }
        public Entry(String name, double latitude, double longitude, String folder) {
            this(UUID.randomUUID().toString(), name, latitude, longitude, folder);
        }
        private Entry(String id, String name, double latitude, double longitude, String folder) {
            if (id == null || id.length() == 0 || id.length() > 64) throw new IllegalArgumentException("Invalid favorite ID");
            if (name == null || name.trim().length() == 0) throw new IllegalArgumentException("Enter a name for this place.");
            name = name.trim();
            if (name.length() > NAME_LIMIT) throw new IllegalArgumentException("Names can contain at most 40 characters.");
            for (int i = 0; i < name.length(); i++) if (Character.isISOControl(name.charAt(i))) throw new IllegalArgumentException("Use a name without line breaks or control characters.");
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude) || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180)
                throw new IllegalArgumentException("Coordinates are outside the valid range.");
            folder = folder == null ? "" : folder.trim();
            if (folder.length() > NAME_LIMIT) throw new IllegalArgumentException("Folder names can contain at most 40 characters.");
            for (int i = 0; i < folder.length(); i++) if (Character.isISOControl(folder.charAt(i))) throw new IllegalArgumentException("Use a folder name without line breaks or control characters.");
            this.id = id; this.name = name; this.latitude = latitude; this.longitude = longitude; this.folder = folder;
        }
    }
    public static final class Snapshot {
        public final List<Entry> entries;
        public final boolean damaged;
        Snapshot(List<Entry> entries, boolean damaged) { this.entries = Collections.unmodifiableList(entries); this.damaged = damaged; }
    }

    static final Object LOCK = new Object();
    public SavedPlaces(Context context) { preferences = AccountProfiles.preferences(context.getApplicationContext(),"pgrazor-saved-places-v1"); }

    public Snapshot read() {
        synchronized (LOCK) {
            List<Entry> entries = new ArrayList<>();
            boolean damaged = false;
            try {
                String raw = preferences.getString("places", "[]");
                if (raw == null || raw.length() > JSON_LIMIT) return new Snapshot(entries, true);
                JSONArray array = new JSONArray(raw);
                Set<String> names = new HashSet<>(), ids = new HashSet<>();
                if (array.length() > LIMIT) damaged = true;
                // Bound recovery even if a corrupt document contains extra entries.
                for (int i = 0; i < Math.min(array.length(), LIMIT); i++) {
                    try {
                        JSONObject object = array.getJSONObject(i);
                        Entry entry = new Entry(object.getString("id"), object.getString("name"), object.getDouble("latitude"), object.getDouble("longitude"), object.optString("folder", ""));
                        String normalized = entry.name.toLowerCase(Locale.ROOT);
                        if (ids.contains(entry.id) || names.contains(normalized)) { damaged = true; continue; }
                        ids.add(entry.id); names.add(normalized); entries.add(entry);
                    } catch (JSONException | IllegalArgumentException e) { damaged = true; }
                }
            } catch (JSONException | ClassCastException e) { damaged = true; }
            return new Snapshot(entries, damaged);
        }
    }

    public void add(Entry entry) throws IOException {
        synchronized (LOCK) {
            List<Entry> entries = new ArrayList<>(read().entries);
            if (entries.size() >= LIMIT) throw new IllegalArgumentException("You have " + LIMIT + " favorites. Delete one before adding another.");
            for (Entry existing : entries) if (existing.name.equalsIgnoreCase(entry.name)) throw new IllegalArgumentException("A place with this name already exists. Choose another name.");
            entries.add(entry);
            write(entries);
        }
    }

    public boolean remove(String id) throws IOException {
        synchronized (LOCK) {
            List<Entry> entries = new ArrayList<>(read().entries);
            boolean removed = false;
            for (int i = entries.size() - 1; i >= 0; i--) if (entries.get(i).id.equals(id)) { entries.remove(i); removed = true; }
            if (removed) write(entries);
            return removed;
        }
    }

    /** Renames a place, keeping its position in the list; false when it no longer exists. */
    public boolean rename(String id, String name) throws IOException {
        synchronized (LOCK) {
            List<Entry> entries = new ArrayList<>(read().entries);
            for (int i = 0; i < entries.size(); i++) {
                Entry old = entries.get(i);
                if (!old.id.equals(id)) continue;
                Entry renamed = new Entry(old.id, name, old.latitude, old.longitude, old.folder);
                for (Entry other : entries)
                    if (!other.id.equals(id) && other.name.equalsIgnoreCase(renamed.name))
                        throw new IllegalArgumentException("A place with this name already exists. Choose another name.");
                entries.set(i, renamed);
                write(entries);
                return true;
            }
            return false;
        }
    }

    /** What {@link #addAll} did: added, skipped because the name was taken, skipped because Favorites was full. */
    public static final class Added {
        public final int added, duplicates, full;
        Added(int added, int duplicates, int full) { this.added = added; this.duplicates = duplicates; this.full = full; }
    }

    /**
     * Adds places in order with one save. A name already in Favorites (or earlier in the list) is
     * skipped, so importing the same file twice adds nothing; places past the limit are skipped.
     */
    public Added addAll(List<Entry> incoming) throws IOException {
        synchronized (LOCK) {
            List<Entry> entries = new ArrayList<>(read().entries);
            Set<String> names = new HashSet<>();
            for (Entry e : entries) names.add(e.name.toLowerCase(Locale.ROOT));
            int added = 0, duplicates = 0, full = 0;
            for (Entry e : incoming) {
                if (!names.add(e.name.toLowerCase(Locale.ROOT))) { duplicates++; continue; }
                if (entries.size() >= LIMIT) { full++; continue; }
                entries.add(e); added++;
            }
            if (added > 0) write(entries);
            return new Added(added, duplicates, full);
        }
    }

    private void write(List<Entry> entries) throws IOException {
        JSONArray array = new JSONArray();
        try {
            for (Entry entry : entries) {
                JSONObject object = new JSONObject();
                object.put("id", entry.id); object.put("name", entry.name); object.put("latitude", entry.latitude); object.put("longitude", entry.longitude);
                if (!entry.folder.isEmpty()) object.put("folder", entry.folder);
                array.put(object);
            }
        } catch (JSONException e) { throw new IOException("Could not encode favorites.", e); }
        String encoded = array.toString();
        if (encoded.length() > JSON_LIMIT) throw new IOException("Favorites exceed the storage limit.");
        SharedPreferences.Editor editor = preferences.edit();
        // Preserve one bounded copy of a damaged document before replacing it with salvaged valid entries.
        if (read().damaged) {
            try {
                String raw = preferences.getString("places", "[]");
                if (raw != null && raw.length() <= JSON_LIMIT) editor.putString("recovered-from", raw);
            } catch (ClassCastException ignored) { }
        }
        if (!editor.putString("places", encoded).commit()) throw new IOException("Could not save places to device storage. Please retry.");
    }
}
