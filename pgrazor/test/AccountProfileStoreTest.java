import dev.pgrazor.AccountProfileStore;
import dev.pgrazor.AccountProfileStore.Profile;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * Drives the dependency-free {@link AccountProfileStore} against temp directories. No Android types,
 * no device, no network, and no captured account data: identities are synthetic strings and only
 * their SHA-256 ever reaches disk. Each scenario uses its own base directory so a "restart" is just a
 * fresh {@code new AccountProfileStore(base)} over the same files.
 */
public final class AccountProfileStoreTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static String canon(File f) throws IOException {
        return f.getCanonicalPath();
    }

    public static void main(String[] args) throws Exception {
        File root = new File(args[0]);

        legacyDefaultPreserved(new File(root, "legacy"));
        identityLifecycle(new File(root, "lifecycle"));
        perProfileSeparation(new File(root, "separation"));
        corruptionFailsClosed(new File(root, "corrupt"));
        oversizeRejected(new File(root, "oversize"));
        invalidInputsRejected(new File(root, "invalid"));
        globalSettings(new File(root, "global"));
        trainerLevelOrder(new File(root, "trainer"));
        profileCapacity(new File(root, "capacity"));

        System.out.println("PASS: AccountProfileStore legacy/identity/separation/restart/corruption/validation");
    }

    private static void profileCapacity(File filesDir) throws Exception {
        filesDir.mkdirs();
        AccountProfileStore store = new AccountProfileStore(filesDir);
        Profile first = store.observeIdentity("primary", "Trainer");
        // Build a large valid index in one write to avoid hundreds of disk syncs in CI.
        File index = new File(filesDir, "pgrazor-accounts-v1/index.properties");
        java.util.Properties props = new java.util.Properties();
        try (java.io.InputStream in = Files.newInputStream(index.toPath())) { props.load(in); }
        StringBuilder ids = new StringBuilder(first.id);
        String label = "界".repeat(200), trainer = "名".repeat(128);
        for (int i = 1; i < 499; i++) {
            String id = java.util.UUID.randomUUID().toString();
            ids.append(',').append(id);
            String prefix = "profile." + id + ".";
            props.setProperty(prefix + "label", label);
            props.setProperty(prefix + "trainer", trainer);
            props.setProperty(prefix + "hash", String.format("%064x", i));
            props.setProperty(prefix + "level", "100");
            props.setProperty(prefix + "lastUsed", "1");
        }
        props.setProperty("ids", ids.toString());
        try (java.io.OutputStream out = Files.newOutputStream(index.toPath())) { props.store(out, null); }
        store = new AccountProfileStore(filesDir);
        Profile last = store.add("Last");
        check(store.list().size() == 500, "500 profiles including the default");
        try {
            store.add("Overflow");
            throw new AssertionError("Manual add accepted profile 501");
        } catch (IOException expected) { check(expected.getMessage().contains("500"), "capacity message"); }
        try {
            store.observeIdentity("unknown", "Unknown");
            throw new AssertionError("New identity accepted profile 501");
        } catch (IOException expected) { check(expected.getMessage().contains("500"), "identity capacity message"); }
        store.prepareSwitch(last.id);
        store.activatePending();
        check(store.observeIdentity("last", "Last").id.equals(last.id), "can bind a free slot at capacity");
        check(store.observeIdentity("primary", "Trainer").id.equals(first.id), "known account still resolved");
        AccountProfileStore reopened = new AccountProfileStore(filesDir);
        List<Profile> profiles = reopened.list();
        check(profiles.size() == 500 && profiles.get(499).id.equals(last.id), "500 profiles survive reload");
        check(profiles.get(1).label.equals(label) && profiles.get(1).trainer.equals(trainer), "long names survive reload");
        check(reopened.selected().id.equals(last.id), "last profile remains selected");
        reopened.remove(profiles.get(1).id);
        reopened.observeIdentity("replacement", "Replacement");
        check(reopened.list().size() == 500, "a removed slot can be reused");
    }

    private static void trainerLevelOrder(File filesDir) throws Exception {
        filesDir.mkdirs();
        AccountProfileStore store = new AccountProfileStore(filesDir);
        Profile ash = store.observeIdentity("G-T-0001", "Ash");
        check(ash.trainer.equals("Ash") && ash.level == 0, "trainer name kept on first sign-in");
        store.setLevel(ash.id, 40);
        Profile b = store.add("Alt");
        check(b.trainer.isEmpty() && b.level == 0, "a new account has no trainer yet");
        Profile c = store.add("Third");
        store.rename(ash.id, "Main");
        check(store.get(ash.id).level == 40 && store.get(ash.id).trainer.equals("Ash"), "rename keeps trainer and level");
        check(store.observeIdentity("G-T-0001", "Ash2").trainer.equals("Ash2"), "a new trainer name replaces the old one");
        check(store.get(ash.id).level == 40, "sign-in keeps the level");
        boolean refused = false;
        try { store.setLevel(ash.id, 0); } catch (IllegalArgumentException expected) { refused = true; }
        check(refused, "level 0 is refused");
        store.reorder(java.util.Arrays.asList(c.id, ash.id, b.id));
        refused = false;
        try { store.reorder(java.util.Arrays.asList(c.id, ash.id)); } catch (IllegalArgumentException expected) { refused = true; }
        check(refused, "an order missing an account is refused");
        refused = false;
        try { store.reorder(java.util.Arrays.asList(c.id, c.id, b.id)); } catch (IllegalArgumentException expected) { refused = true; }
        check(refused, "an order repeating an account is refused");
        AccountProfileStore reopened = new AccountProfileStore(filesDir);
        List<Profile> order = reopened.list();
        check(order.get(0).id.equals(c.id) && order.get(1).id.equals(ash.id) && order.get(2).id.equals(b.id), "order survives a restart");
        check(order.get(1).trainer.equals("Ash2") && order.get(1).level == 40, "trainer and level survive a restart");
        check(reopened.selected().id.equals(store.selected().id), "reorder keeps the selected account");
        // An older index without trainer/level loads with them unknown; bad values are dropped.
        File index = new File(new File(filesDir, "pgrazor-accounts-v1"), "index.properties");
        String text = new String(Files.readAllBytes(index.toPath()), StandardCharsets.UTF_8);
        text = text.replaceAll("(?m)^profile[.][^.]+[.]trainer=.*$", "").replace(".level=40", ".level=999");
        Files.write(index.toPath(), text.getBytes(StandardCharsets.UTF_8));
        Profile old = new AccountProfileStore(filesDir).get(ash.id);
        check(old.trainer.isEmpty() && old.level == 0, "missing trainer and bad level load as unknown");
    }

    private static void globalSettings(File filesDir) throws Exception {
        filesDir.mkdirs();
        AccountProfileStore store = new AccountProfileStore(filesDir);
        Profile alt = store.add("Alt");
        check(!store.globalSettings() && !store.globalLocation() && store.mainId().equals(AccountProfileStore.DEFAULT_ID), "global settings and location default off, main is the default profile");
        check(store.settingsOwner(alt.id).equals(alt.id), "off: each account owns its settings");
        check(store.locationOwner(alt.id).equals(alt.id), "off: each account owns its location");
        store.setGlobalSettings(true, alt.id);
        check(store.settingsOwner(AccountProfileStore.DEFAULT_ID).equals(alt.id) && store.settingsOwner(alt.id).equals(alt.id), "on: every account uses the main's settings");
        check(!store.globalLocation() && store.locationOwner(AccountProfileStore.DEFAULT_ID).equals(AccountProfileStore.DEFAULT_ID), "global settings alone leaves location per-account");
        store.setGlobalSettings(true, true, alt.id);
        check(store.globalLocation() && store.locationOwner(AccountProfileStore.DEFAULT_ID).equals(alt.id) && store.locationOwner(alt.id).equals(alt.id), "sync location on: every account uses the main's location");
        AccountProfileStore reopened = new AccountProfileStore(filesDir);
        check(reopened.globalSettings() && reopened.globalLocation() && reopened.mainId().equals(alt.id), "global settings and sync location survive a restart");
        boolean rejected = false;
        try { reopened.setGlobalSettings(true, true, "00000000-0000-0000-0000-000000000000"); } catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected && reopened.mainId().equals(alt.id), "an unknown main is refused and nothing changes");
        // Deleting the main hands its role to the current account; global settings and sync location stay on.
        reopened.remove(alt.id);
        check(reopened.globalSettings() && reopened.globalLocation() && reopened.mainId().equals(AccountProfileStore.DEFAULT_ID), "the current account becomes main when the main is deleted");
        // Sync location can stay on independently even if global settings are turned off.
        reopened.setGlobalSettings(false, true, AccountProfileStore.DEFAULT_ID);
        AccountProfileStore locOnly = new AccountProfileStore(filesDir);
        check(!locOnly.globalSettings() && locOnly.globalLocation(), "sync location persists independently of global settings");
        locOnly.setGlobalSettings(false, false, AccountProfileStore.DEFAULT_ID);
        AccountProfileStore bothOff = new AccountProfileStore(filesDir);
        check(!bothOff.globalSettings() && !bothOff.globalLocation(), "turning both off persists");
        // An index written before these keys existed loads with global settings and sync location off.
        File index = new File(new File(filesDir, "pgrazor-accounts-v1"), "index.properties");
        String text = new String(Files.readAllBytes(index.toPath()), StandardCharsets.ISO_8859_1).replaceAll("(?m)^(globalSettings|globalLocation|main)=.*\\R", "");
        Files.write(index.toPath(), text.getBytes(StandardCharsets.ISO_8859_1));
        AccountProfileStore legacy = new AccountProfileStore(filesDir);
        check(!legacy.globalSettings() && !legacy.globalLocation() && legacy.mainId().equals(AccountProfileStore.DEFAULT_ID), "older index: both off, default main");
    }

    private static void legacyDefaultPreserved(File filesDir) throws Exception {
        filesDir.mkdirs();
        // A legacy file already lives directly in filesDir; it must stay reachable in place.
        File legacy = new File(filesDir, "pgrazor-settings.json");
        Files.write(legacy.toPath(), "{}".getBytes(StandardCharsets.UTF_8));

        AccountProfileStore store = new AccountProfileStore(filesDir);
        check(store.list().size() == 1, "A fresh store has exactly the default profile");
        Profile def = store.selected();
        check(AccountProfileStore.DEFAULT_ID.equals(def.id), "Default is selected at startup");
        check(!def.bound(), "Default starts unbound");

        check(canon(store.dataFile(def.id, "pgrazor-settings.json")).equals(canon(legacy)),
                "Default data files resolve in place in filesDir");
        check(store.preferenceName(def.id, "settings").equals("settings"),
                "Default keeps the unsuffixed legacy preference name");
    }

    private static void identityLifecycle(File filesDir) throws Exception {
        filesDir.mkdirs();
        AccountProfileStore s1 = new AccountProfileStore(filesDir);

        // First login binds the unbound default to identity A; selected does not move.
        Profile boundA = s1.observeIdentity("G-AAA-0001", "Ash");
        check(AccountProfileStore.DEFAULT_ID.equals(boundA.id), "First login binds the selected default");
        check(boundA.bound(), "Default is now bound");
        check(s1.selected().id.equals(AccountProfileStore.DEFAULT_ID), "observeIdentity never moves selected");

        // Seeing the same identity again re-uses the existing profile instead of opening a new slot.
        Profile again = s1.observeIdentity("G-AAA-0001", "Ash");
        check(again.id.equals(boundA.id), "Duplicate identity binds the existing profile");
        check(s1.list().size() == 1, "Duplicate identity opens no new slot");
        check(s1.observeIdentity("G-AAA-0001", "Renamed trainer").id.equals(boundA.id),
                "Changing trainer name keeps the same profile");

        // Queue a switch to a freshly added (still unbound) profile B. Selected stays put.
        Profile b = s1.add("Second account");
        check(!b.bound(), "A newly added profile is unbound");
        s1.prepareSwitch(b.id);
        check(s1.selected().id.equals(AccountProfileStore.DEFAULT_ID), "prepareSwitch leaves selected unchanged");
        check(s1.pendingId().equals(b.id), "prepareSwitch records the pending target");

        // Restart: the pending marker must survive a fresh open over the same files.
        AccountProfileStore s2 = new AccountProfileStore(filesDir);
        check(s2.pendingId().equals(b.id), "Pending target survives a restart");
        check(s2.selected().id.equals(AccountProfileStore.DEFAULT_ID), "Selected also survives a restart");
        s2.activatePending();
        check(s2.selected().id.equals(b.id), "activatePending promotes the pending target");
        check(s2.pendingId().isEmpty(), "activatePending clears the pending marker");
        s2.prepareSwitch(boundA.id);
        s2.cancelPending();
        check(new AccountProfileStore(filesDir).pendingId().isEmpty(), "Cancelled switch stays cancelled after restart");
        check(s2.selected().id.equals(b.id), "Cancelling a switch preserves selected profile");

        // Restart into B. The user *intended* B, but actually logs into identity A (the default's).
        // observeIdentity must resolve the ACTUAL profile (default), not the intended one, and must
        // not touch the selected namespace.
        AccountProfileStore s3 = new AccountProfileStore(filesDir);
        check(s3.selected().id.equals(b.id) && !s3.selected().bound(), "Restarted into unbound B");
        Profile actual = s3.observeIdentity("G-AAA-0001", "Ash");
        check(actual.id.equals(boundA.id), "Wrong login resolves the actual profile, not the intended one");
        check(s3.selected().id.equals(b.id), "A mismatched login does not move selected");
        check(!s3.get(b.id).bound(), "A mismatched login does not bind the intended profile");

        // Now a genuine new identity is observed while B (the selected profile) is still unbound:
        // it binds B rather than spawning a slot.
        Profile boundB = s3.observeIdentity("G-BBB-0002", "Gary");
        check(boundB.id.equals(b.id) && boundB.bound(), "A new identity binds the unbound selected profile");
        check(s3.list().size() == 2, "Binding the selected profile opens no new slot");

        // With the selected profile (B) now bound, an unrelated identity must create a NEW profile and
        // must never overwrite B's binding.
        Profile boundC = s3.observeIdentity("G-CCC-0003", "Blue");
        check(!boundC.id.equals(b.id) && !boundC.id.equals(boundA.id), "A third identity creates a new profile");
        check(boundC.bound(), "The new profile is bound");
        check(s3.selected().id.equals(b.id), "Creating a new profile never moves the bound selection");
        check(s3.get(b.id).bound(), "The selected bound profile is never overwritten");
        check(s3.list().size() == 3, "The third identity added exactly one slot");

        // selectVerified requires a bound target and clears pending.
        s3.selectVerified(boundC.id);
        check(s3.selected().id.equals(boundC.id) && s3.pendingId().isEmpty(), "selectVerified selects a bound profile");
        s3.rename(AccountProfileStore.DEFAULT_ID, "Main");
        check(s3.get(AccountProfileStore.DEFAULT_ID).label.equals("Main"), "rename updates the label");
    }

    private static void perProfileSeparation(File filesDir) throws Exception {
        filesDir.mkdirs();
        AccountProfileStore store = new AccountProfileStore(filesDir);
        Profile other = store.add("Alt");

        File defFile = store.dataFile(AccountProfileStore.DEFAULT_ID, "state.json");
        File otherFile = store.dataFile(other.id, "state.json");
        check(!canon(defFile).equals(canon(otherFile)), "Two profiles get separate data files");
        check(canon(defFile).equals(canon(new File(filesDir, "state.json"))), "Default stays in filesDir");
        check(canon(otherFile).startsWith(canon(new File(filesDir, "pgrazor-accounts-v1"))),
                "Non-default files are scoped under the account store");
        check(otherFile.getParentFile().isDirectory(), "The scoped profile directory is created on demand");

        check(store.preferenceName(AccountProfileStore.DEFAULT_ID, "settings").equals("settings"),
                "Default preference name is unsuffixed");
        check(store.preferenceName(other.id, "settings").equals("settings__" + other.id),
                "Non-default preference name carries the profile suffix");
    }

    private static void corruptionFailsClosed(File filesDir) throws Exception {
        File base = new File(filesDir, "pgrazor-accounts-v1");
        base.mkdirs();
        File index = new File(base, "index.properties");
        // A valid version line but missing the required selected/ids fields: must fail, not reset.
        Files.write(index.toPath(), "version=1\nprofile.default.label=X\n".getBytes(StandardCharsets.UTF_8));
        try {
            new AccountProfileStore(filesDir);
            throw new AssertionError("A corrupt index was silently accepted");
        } catch (IOException expected) {
            // Expected: corruption surfaces rather than discarding the mapping.
        }
        check(index.isFile(), "A corrupt index is left in place, never reset");
    }

    private static void oversizeRejected(File filesDir) throws Exception {
        File base = new File(filesDir, "pgrazor-accounts-v1");
        base.mkdirs();
        File index = new File(base, "index.properties");
        byte[] huge = new byte[AccountProfileStore.MAX_INDEX_BYTES + 1];
        java.util.Arrays.fill(huge, (byte) 'a');
        Files.write(index.toPath(), huge);
        try {
            new AccountProfileStore(filesDir);
            throw new AssertionError("An oversize index was accepted");
        } catch (IOException expected) {
            // Expected: the size bound guards against foreign/corrupt files.
        }
    }

    private static void invalidInputsRejected(File filesDir) throws Exception {
        filesDir.mkdirs();
        AccountProfileStore store = new AccountProfileStore(filesDir);

        // Unknown profile id.
        try { store.dataFile("not-a-real-id", "x.json"); throw new AssertionError("Unknown id accepted"); }
        catch (IllegalArgumentException expected) { }

        // Unsafe data file names must be rejected before touching the filesystem.
        for (String bad : new String[]{"../escape", "a/b", "..", ".", "", "name with space", "sub\\win", "tab\tname"}) {
            try { store.dataFile(AccountProfileStore.DEFAULT_ID, bad); throw new AssertionError("Unsafe name accepted: " + bad); }
            catch (IOException expected) { }
        }

        // Unsafe preference scopes are rejected too.
        try { store.preferenceName(AccountProfileStore.DEFAULT_ID, "a/b"); throw new AssertionError("Unsafe scope accepted"); }
        catch (IllegalArgumentException expected) { }

        // Blank labels are rejected.
        try { store.add("   "); throw new AssertionError("Blank label accepted"); }
        catch (IllegalArgumentException expected) { }

        // selectVerified on an unbound profile is refused.
        Profile unbound = store.add("Unbound");
        try { store.selectVerified(unbound.id); throw new AssertionError("Selected an unbound profile"); }
        catch (IllegalStateException expected) { }

        // activatePending with nothing queued is refused.
        try { store.activatePending(); throw new AssertionError("Activated an empty pending"); }
        catch (IllegalStateException expected) { }
    }
}
