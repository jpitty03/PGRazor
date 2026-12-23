import android.content.Context;
import dev.pgrazor.GpxRoute;
import dev.pgrazor.GpxStore;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

/**
 * Drives the app-private GPX store against a temp directory through a minimal Context shell.
 * The shell only supplies getApplicationContext()/getFilesDir(); no Android behaviour is simulated.
 */
public final class GpxStoreTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Context context = new Context(new File(args[0]));
        GpxStore store = new GpxStore(context);
        check(store.list().isEmpty(), "A fresh store lists nothing");

        // Global settings: the account's own routes move into the shared folder; a same-named one stays.
        File ownRoot = new File(args[0], "own-account"); check(ownRoot.mkdirs(), "Own folder made");
        GpxStore own = new GpxStore(new Context(ownRoot));
        own.save(new GpxRoute("Mine", new double[][]{{1, 1}}));
        own.save(new GpxRoute("shared", new double[][]{{2, 2}}));
        GpxStore.Entry sharedEntry = store.save(new GpxRoute("Shared", new double[][]{{3, 3}, {4, 4}}));
        System.setProperty("gpx.own", ownRoot.getPath());
        List<GpxStore.Entry> merged = new GpxStore(context).list();
        System.clearProperty("gpx.own");
        check(merged.size() == 2 && merged.get(0).name.equals("Mine") && merged.get(1).count == 2, "Own routes join the shared folder, a duplicate name does not");
        List<GpxStore.Entry> left = own.list();
        check(left.size() == 1 && left.get(0).name.equals("shared"), "The duplicate stays with the account");
        store.delete(merged.get(0).id); store.delete(sharedEntry.id);
        check(store.list().isEmpty(), "Store is empty again");

        GpxStore.Entry alpha = store.save(new GpxRoute("Alpha", new double[][]{{1, 1}, {2, 2}}));
        GpxStore.Entry bravo = store.save(new GpxRoute("Bravo", new double[][]{{3, 3}, {4, 4}, {5, 5}}));
        check(alpha.name.equals("Alpha") && alpha.count == 2, "Saved entry carries name and count");
        check(bravo.count == 3, "Second entry count");

        List<GpxStore.Entry> listed = store.list();
        check(listed.size() == 2, "Two routes listed");
        check(listed.get(0).name.equals("Alpha") && listed.get(1).name.equals("Bravo"), "Listing is sorted by name");

        GpxRoute loaded = store.load(alpha.id);
        check(loaded.name.equals("Alpha") && loaded.size() == 2, "Load preserves name and count");
        double[][] points = loaded.points();
        check(points[0][0] == 1.0 && points[1][0] == 2.0 && points[1][1] == 2.0, "Load preserves point order");

        // Name collisions (case-insensitive) are rejected rather than overwriting an existing route.
        try { store.save(new GpxRoute("alpha", new double[][]{{9, 9}})); throw new AssertionError("Collision was accepted"); }
        catch (IOException expected) { }
        check(store.list().size() == 2, "A rejected collision leaves the store unchanged");

        // Ids that could escape the store are rejected before touching the filesystem.
        for (String bad : new String[]{"../../etc/passwd", "..", "a/b", "....", "not-a-uuid", ""}) {
            try { store.load(bad); throw new AssertionError("Traversal id accepted: " + bad); }
            catch (IOException expected) { }
            try { store.delete(bad); throw new AssertionError("Traversal id accepted on delete: " + bad); }
            catch (IOException expected) { }
        }

        // Delete removes the route and is idempotent on a missing id.
        store.delete(alpha.id);
        check(store.list().size() == 1, "Delete removes the route");
        store.delete(alpha.id);
        try { store.load(alpha.id); throw new AssertionError("Loaded a deleted route"); }
        catch (FileNotFoundException expected) { }

        // The store is bounded: once full, further saves are rejected (count, not silent drop).
        int toFill = GpxStore.MAX_FILES - store.list().size();
        for (int i = 0; i < toFill; i++) store.save(new GpxRoute("Fill " + i, new double[][]{{0, 0}, {1, 1}}));
        check(store.list().size() == GpxStore.MAX_FILES, "Store fills exactly to the limit");
        try { store.save(new GpxRoute("Overflow", new double[][]{{0, 0}})); throw new AssertionError("Saved beyond the limit"); }
        catch (IOException expected) { }
        check(store.list().size() == GpxStore.MAX_FILES, "A rejected overflow leaves the store at the limit");

        // Settings import: routes are added, a same-named one is replaced, and every other one stays.
        File restoreRoot = new File(args[0], "restore"); check(restoreRoot.mkdirs(), "Restore folder made");
        GpxStore target = new GpxStore(new Context(restoreRoot));
        String otherId = target.save(new GpxRoute("Other", new double[][]{{1, 1}})).id;
        String sameId = target.save(new GpxRoute("Same", new double[][]{{2, 2}})).id;
        File folder = new File(restoreRoot, "pgrazor-gpx-routes-v1");
        File damaged = new File(folder, "00000000-0000-0000-0000-000000000000.gpx");
        try (java.io.FileWriter out = new java.io.FileWriter(damaged)) { out.write("not gpx"); }
        List<GpxRoute> incoming = java.util.Arrays.asList(new GpxRoute("same", new double[][]{{7, 7}, {8, 8}}), new GpxRoute("New & <b>", new double[][]{{-90, 180}}));
        GpxStore.Restore undone = target.restore(incoming);
        check(target.list().size() == 4 && target.load(sameId).name.equals("Same"), "The replaced route stays until commit");
        undone.rollback();
        check(target.list().size() == 2 && target.load(sameId).name.equals("Same"), "Rollback keeps exactly the old routes");
        // XML cannot carry U+FFFF: the unreadable result is noticed before anything changes.
        try { target.restore(java.util.Arrays.asList(incoming.get(0), new GpxRoute("Bad\uFFFF", new double[][]{{0, 0}}))); throw new AssertionError("Unreadable route accepted"); }
        catch (IOException expected) { }
        check(target.list().size() == 2 && folder.list().length == 3, "A failed restore leaves no files behind");
        target.restore(incoming).commit();
        List<String> unreadable = new java.util.ArrayList<>();
        List<GpxRoute> all = target.all(unreadable);
        check(all.size() == 3 && all.get(0).name.equals("New & <b>") && all.get(1).name.equals("Other") && all.get(2).points()[1][0] == 8, "The new route is added and the same-named one replaced");
        check(target.load(otherId).name.equals("Other"), "A route the backup does not name stays");
        check(unreadable.size() == 1 && damaged.exists() && folder.list().length == 4, "A damaged file is reported and kept");
        // A second import of the same backup, or an empty one, changes nothing.
        java.util.Set<String> before = new java.util.HashSet<>(java.util.Arrays.asList(folder.list()));
        target.restore(incoming).commit();
        target.restore(java.util.Collections.emptyList()).commit();
        check(before.equals(new java.util.HashSet<>(java.util.Arrays.asList(folder.list()))), "Repeating an import keeps the files as they are");
        // An import that stopped before commit leaves two routes with one name: no later import deletes either.
        target.restore(java.util.Arrays.asList(new GpxRoute("Same", new double[][]{{9, 9}})));
        target.restore(incoming).commit();
        check(target.list().size() == 4, "Neither of two same-named routes is lost");
        // Over the limit the import is refused as a whole.
        List<GpxRoute> many = new java.util.ArrayList<>();
        for (int i = 0; i < GpxStore.MAX_FILES; i++) many.add(new GpxRoute("Many " + i, new double[][]{{0, 0}}));
        try { target.restore(many); throw new AssertionError("Restored beyond the limit"); }
        catch (IOException expected) { }
        check(folder.list().length == 5, "A refused import changes nothing");

        System.out.println("PASS: GpxStore save/list/load/delete, collisions, traversal and bounded count");
    }
}
