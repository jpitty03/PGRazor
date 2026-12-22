package dev.pgrazor;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * App-private storage for imported GPX routes, one canonical GPX file per route under the app's
 * internal files directory. Call these methods off the UI thread.
 *
 * <p>Files are named by a freshly generated UUID, so a route's on-disk name is never derived from
 * user text and cannot traverse out of the store. Saves are atomic (write to a temp file, then
 * rename), the store is bounded to {@value #MAX_FILES} routes, and a save whose name collides with
 * an existing route (case-insensitively) is rejected rather than overwriting it. Listing and loading
 * preserve the stored name and point order exactly.
 */
public final class GpxStore {
    /** Largest number of routes the store will hold. */
    public static final int MAX_FILES = 100;
    private static final Pattern ID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private static final Object LOCK=new Object();
    private final File directory;

    public GpxStore(Context context) {
        this(AccountProfiles.file(context.getApplicationContext(), "pgrazor-gpx-routes-v1"), AccountProfiles.ownFile(context.getApplicationContext(), "pgrazor-gpx-routes-v1"));
    }

    /**
     * A store in {@code directory}. While global settings are on that is the main account's folder,
     * shared by every account, and {@code own} is this account's: its routes are moved into the
     * shared folder, except one whose name is already there or that no longer fits, which stays.
     */
    GpxStore(File directory, File own) {
        this.directory = directory;
        if (own != null && !own.equals(directory)) synchronized(LOCK) { adopt(own); }
    }

    private void adopt(File own) {
        File[] mine = own.listFiles((dir, name) -> name.endsWith(".gpx") && ID.matcher(name.substring(0, name.length() - 4)).matches());
        if (mine == null || mine.length == 0) return;
        try {
            if (!directory.isDirectory() && !directory.mkdirs()) return;
            List<String> names = new ArrayList<>();
            for (Entry entry : list()) names.add(entry.name.toLowerCase(Locale.ROOT));
            int count = files().length;
            for (File file : mine) {
                if (count >= MAX_FILES) return;
                String name;
                try (InputStream in = new FileInputStream(file)) {
                    List<GpxRoute> routes = GpxCodec.read(in, idOf(file));
                    if (routes.isEmpty()) continue;
                    name = routes.get(0).name.toLowerCase(Locale.ROOT);
                } catch (IOException damaged) { continue; }
                File target = new File(directory, file.getName());
                if (names.contains(name) || target.exists()) continue;
                if (file.renameTo(target)) { names.add(name); count++; }
            }
        } catch (IOException ignored) {
            // The shared folder could not be read; this account's routes stay where they are.
        }
    }

    /** A stored route's identity and a small summary, without its point data. */
    public static final class Entry {
        public final String id, name;
        public final int count;
        Entry(String id, String name, int count) { this.id = id; this.name = name; this.count = count; }
    }

    /** Stored routes sorted by name (case-insensitive, then id). Unreadable files are skipped. */
    public List<Entry> list() throws IOException { synchronized(LOCK) {
        List<Entry> entries = new ArrayList<>();
        for (File file : files()) {
            String id = idOf(file);
            try (InputStream in = new FileInputStream(file)) {
                List<GpxRoute> routes = GpxCodec.read(in, id);
                if (!routes.isEmpty()) {
                    GpxRoute route = routes.get(0);
                    entries.add(new Entry(id, route.name, route.size()));
                }
            } catch (IOException ignored) {
                // A single damaged or foreign file must not break the whole listing.
            }
        }
        entries.sort(Comparator.comparing((Entry e) -> e.name.toLowerCase(Locale.ROOT)).thenComparing(e -> e.id));
        return Collections.unmodifiableList(entries);
    } }

    /** Save a route under a new id, rejecting a name that already exists or a full store. */
    public Entry save(GpxRoute route) throws IOException { synchronized(LOCK) {
        if (route == null) throw new IOException("No route to save.");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Could not create the route store.");
        File[] existing = files();
        if (existing.length >= MAX_FILES) throw new IOException("The route store is full (" + MAX_FILES + " routes). Delete one before saving another.");
        for (Entry entry : list())
            if (entry.name.equalsIgnoreCase(route.name)) throw new IOException("A route named “" + route.name + "” already exists. Choose another name.");
        String id;
        File target;
        do { id = UUID.randomUUID().toString(); target = new File(directory, id + ".gpx"); } while (target.exists());
        File temp = File.createTempFile("gpx", ".tmp", directory);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                GpxCodec.write(out, route);
                out.getFD().sync();
            }
            if (!temp.renameTo(target)) throw new IOException("Could not save the route to device storage.");
            temp = null;
        } finally {
            if (temp != null) temp.delete();
        }
        return new Entry(id, route.name, route.size());
    } }

    /**
     * Every readable route, for a settings backup, sorted like {@link #list()}. The ids of files that
     * cannot be read are added to {@code unreadable}, so a backup can say what it lacks.
     */
    public List<GpxRoute> all(List<String> unreadable) throws IOException { synchronized(LOCK) {
        List<GpxRoute> routes = new ArrayList<>();
        for (File file : files()) {
            try { routes.add(load(idOf(file))); }
            catch (IOException damaged) { unreadable.add(idOf(file)); }
        }
        routes.sort(Comparator.comparing((GpxRoute r) -> r.name.toLowerCase(Locale.ROOT)));
        return routes;
    } }

    /**
     * Add {@code routes} next to the stored ones as the first half of replacing them all. The stored
     * routes stay until {@link Replacement#commit()}, so an interrupted restore never loses a route.
     * Every new file is written and read back before the first one becomes visible.
     */
    public Replacement replaceAll(List<GpxRoute> routes) throws IOException { synchronized(LOCK) {
        if (routes.size() > MAX_FILES) throw new IOException("The route store holds at most " + MAX_FILES + " routes.");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Could not create the route store.");
        List<File> old = new ArrayList<>(), staged = new ArrayList<>(), added = new ArrayList<>();
        // A damaged file is not in the listing, so replacing the list leaves it alone.
        for (Entry entry : list()) old.add(resolve(entry.id));
        boolean done = false;
        try {
            for (GpxRoute route : routes) {
                File temp = File.createTempFile("gpx", ".tmp", directory);
                staged.add(temp);
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    GpxCodec.write(out, route);
                    out.getFD().sync();
                }
                try (InputStream in = new FileInputStream(temp)) {
                    List<GpxRoute> written = GpxCodec.read(in, "");
                    if (written.size() != 1 || written.get(0).size() != route.size() || !written.get(0).name.equals(route.name))
                        throw new IOException("The route “" + route.name + "” cannot be saved.");
                }
            }
            for (File temp : staged) {
                File target = new File(directory, UUID.randomUUID() + ".gpx");
                if (!temp.renameTo(target)) throw new IOException("Could not save the routes to device storage.");
                added.add(target);
            }
            done = true;
            return new Replacement(old, added);
        } finally {
            if (!done) {
                for (File file : staged) file.delete();
                for (File file : added) file.delete();
            }
        }
    } }

    /** A pending {@link #replaceAll}: commit removes the old routes, rollback the new ones. */
    public static final class Replacement {
        private final List<File> old, added;
        private Replacement(List<File> old, List<File> added) { this.old = old; this.added = added; }
        public void commit() throws IOException { remove(old, "Settings were restored, but some replaced GPX routes could not be deleted."); }
        public void rollback() throws IOException { remove(added, "Could not remove the imported GPX routes."); }
        private static void remove(List<File> files, String failure) throws IOException { synchronized(LOCK) {
            boolean failed = false;
            for (File file : files) if (file.exists() && !file.delete()) failed = true;
            if (failed) throw new IOException(failure);
        } }
    }

    /** Load a stored route by id, preserving its name and point order. */
    public GpxRoute load(String id) throws IOException { synchronized(LOCK) {
        File file = resolve(id);
        if (!file.isFile()) throw new FileNotFoundException("No stored route with that id.");
        try (InputStream in = new FileInputStream(file)) {
            List<GpxRoute> routes = GpxCodec.read(in, id);
            if (routes.isEmpty()) throw new IOException("The stored route is empty or damaged.");
            return routes.get(0);
        }
    } }

    /** Delete a stored route by id; a missing route is treated as already deleted. */
    public void delete(String id) throws IOException { synchronized(LOCK) {
        File file = resolve(id);
        if (file.exists() && !file.delete()) throw new IOException("Could not delete the route.");
    } }

    private File[] files() {
        File[] found = directory.listFiles((dir, name) -> name.endsWith(".gpx") && ID.matcher(name.substring(0, name.length() - 4)).matches());
        return found == null ? new File[0] : found;
    }

    private static String idOf(File file) {
        String name = file.getName();
        return name.substring(0, name.length() - 4);
    }

    private File resolve(String id) throws IOException {
        if (id == null || !ID.matcher(id).matches()) throw new IOException("Invalid route id.");
        File file = new File(directory, id + ".gpx");
        // Defence in depth: the resolved path must stay inside the store even if the id ever slipped through.
        if (!file.getCanonicalPath().startsWith(directory.getCanonicalPath() + File.separator))
            throw new IOException("Invalid route id.");
        return file;
    }
}
