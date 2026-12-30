package dev.pgrazor;

import android.app.Activity;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Imports Pokémon Trainer Club accounts from a CSV file ({@link PtcCsv}): each row becomes an account
 * profile with its login kept in the encrypted vault ({@link PtcLogins}), then the run signs in to them
 * one at a time and returns to the account it started on.
 *
 * <p>Signing in is a switch to the new profile (a cold restart into the game's sign-in screens), which
 * the native side taps through to the PTC page; {@link PtcWebAuth} types the login there. The run is
 * kept in device-wide preferences because every step restarts the game. Usernames appear only as the
 * profile labels the user sees; passwords never leave the vault.
 */
final class PtcImport {
    private PtcImport() {}
    private static final String OWNER = "ptc-import", STORE = "pgrazor-ptc-import-v1";
    /** One account may take this long to reach the map (sign-in page, a captcha, first load). */
    private static final long ACCOUNT_MS = 4 * 60_000, TICK_MS = 1000;
    private static final long BETWEEN_ACCOUNTS_MS = 3_000;
    private static final Object LOCK = new Object();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService io = Executors.newSingleThreadExecutor();

    private static boolean loaded, running, onboard;
    private static List<String> ids = new ArrayList<>();
    private static int index, failed;
    private static String origin = "", message = "";
    private static long phaseWall, lastTick;
    // This session only (a new process starts clean): the profile whose sign-in was refused both ways,
    // and when the game first reported being signed in without a trainer.
    private static String gaveUp = "";
    private static long noTrainerSince;
    private static boolean noTrainer, counted;
    /** Times the game was started towards the current target; it can land elsewhere (the login already has a profile). */
    private static int tries;
    private static final int MAX_TRIES = 2;
    /** A signed-in new account is taken as such once it has stayed without a trainer this long. */
    private static final long NO_TRAINER_MS = 6_000;
    /** Setting up one new account (terms, look, starter, name) may take this long. */
    private static final long SETUP_MS = 6 * 60_000;
    private static final int MAX_NAMES = 6;
    // Setting up the current new account, this session: the name being tried and how many were refused.
    private static final String FINISH_ONLY = "0";
    /** A set-up account is given this long after its name to end its first steps; then it counts anyway. */
    private static final long FINISH_MS = 90_000;
    /** An imported account whose first steps were left open is helped to end them this long after a start. */
    private static final long FINISH_WINDOW_MS = 180_000;
    private static boolean setupDone, finishing;
    private static long verifiedAt, firstTick;
    private static String setupName = "";
    private static long setupSince, starterAt;

    /**
     * The trainer name the native side should set this new account up with, or "" when it is not
     * setting one up. Only during a run with the option on, on the account being imported, once the
     * game is signed in without a trainer.
     */
    static String setupName() {
        synchronized (LOCK) {
            if (running && onboard && noTrainer && !setupDone) return setupName;
            // "0": only the end of the first steps (the last tips and the game's mark that they are over).
            return finishing ? FINISH_ONLY : "";
        }
    }
    static boolean settingUp() { String name = setupName(); return !name.isEmpty() && !FINISH_ONLY.equals(name); }

    /** The file's trainer name first, then generated ones. Letters and digits, at most 15. */
    private static String candidate(String id, int refused) {
        String[] login = PtcLogins.cached(id);
        String wanted = login == null ? "" : login[2];
        java.security.SecureRandom random = new java.security.SecureRandom();
        if (!wanted.isEmpty() && refused == 0) return wanted;
        if (!wanted.isEmpty() && refused <= 2) {
            // Taken or not allowed: the same name with a number, as the game itself suggests.
            String digits = String.valueOf(100 + random.nextInt(900));
            return (wanted.length() > 12 ? wanted.substring(0, 12) : wanted) + digits;
        }
        String consonants = "bdfgklmnprstvz", vowels = "aeiou";
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 3; i++) { name.append(consonants.charAt(random.nextInt(consonants.length()))).append(vowels.charAt(random.nextInt(vowels.length()))); }
        name.append(consonants.charAt(random.nextInt(consonants.length())));
        name.setCharAt(0, Character.toUpperCase(name.charAt(0)));
        return name.append(1000 + random.nextInt(9000)).toString();
    }
    /** From the native side while it sets an account up. */
    static void setupEvent(String detail) {
        if (detail == null) return;
        synchronized (LOCK) {
            if (detail.contains("\"phase\":\"done\"")) {
                String cur = AccountProfiles.currentId();
                SharedPreferences p = AccountSwitcher.runStore(STORE);
                if (p != null && PtcLogins.cached(cur) != null) p.edit().putBoolean("done3:" + cur, true).apply();
                setupDone = true; finishing = false; return;
            }
            if (setupName.isEmpty()) return;
            if (detail.contains("\"name-refused\"")) {
                SharedPreferences p = AccountSwitcher.runStore(STORE);
                String cur = AccountProfiles.currentId();
                int refused = (p == null ? 0 : p.getInt("refused:" + cur, 0)) + 1;
                if (p != null) p.edit().putInt("refused:" + cur, refused).commit();
                if (refused >= MAX_NAMES) { gaveUp = cur; setupName = ""; return; }
                setupName = candidate(cur, refused);
            }
        }
    }
    /** The starter was caught. The game's own first steps do not notice a catch made for it, so it is restarted to carry on from there. */
    static void caught() {
        synchronized (LOCK) { if (setupName.isEmpty() || starterAt != 0) return; starterAt = SystemClock.elapsedRealtime(); }
        Control.event("ptc-import", "starter caught; restarting to continue");
        main.postDelayed(AccountProfiles::restartSignIn, 4000);
    }

    static boolean running() { synchronized (LOCK) { load(); return running; } }
    static String status() {
        synchronized (LOCK) {
            load();
            long remaining = phaseWall - System.currentTimeMillis();
            if (running && index > 0 && index < ids.size() && remaining > 0 && remaining <= BETWEEN_ACCOUNTS_MS)
                return "Next account " + (index + 1) + "/" + ids.size() + " in " + ((remaining + 999) / 1000) + "s";
            return message;
        }
    }
    /**
     * How the game's sign-in screens should be tapped through to the PTC page for this profile: 0 not at
     * all (no imported login, or already signed in), 1 as a returning player, 2 as a new player. An
     * account that has never played is refused as a returning player, and the other way round, so a
     * refusal flips the choice once ({@link #signInMessage}).
     */
    static int signInMode() {
        String cur = AccountProfiles.currentId();
        if (AccountProfiles.verified() || "cancelled".equals(PtcWebAuth.status()) || PtcLogins.cached(cur) == null) return 0;
        synchronized (LOCK) { load(); if (gaveUp.equals(cur) || noTrainer) return 0; return asNew(cur) ? 2 : 1; }
    }
    private static boolean asNew(String id) {
        if (knownTrainer(id)) return false;
        SharedPreferences p = AccountSwitcher.runStore(STORE);
        return p != null && p.getBoolean("new:" + id, running && onboard);
    }
    private static boolean knownTrainer(String id) {
        AccountProfileStore store = AccountProfiles.store();
        AccountProfileStore.Profile profile = store == null ? null : store.get(id);
        return profile != null && profile.bound();
    }
    /** The game showed a message box during sign-in: right after the PTC page finished, the sign-in was refused. */
    static void signInMessage() {
        if (!PtcWebAuth.justFinished(20_000)) return;
        main.post(() -> {
            String cur = AccountProfiles.currentId();
            SharedPreferences p = AccountSwitcher.runStore(STORE);
            if (p == null || AccountProfiles.verified() || !PtcWebAuth.justFinished(20_000) || PtcLogins.cached(cur) == null) return;
            synchronized (LOCK) {
                load();
                if (gaveUp.equals(cur)) return;
                if (knownTrainer(cur)) {
                    gaveUp = cur;
                    Control.event("ptc-import", "returning trainer sign-in paused");
                    return;
                }
                if (p.getBoolean("flipped:" + cur, false)) {
                    // Refused both ways: leave it for the user (wrong password, a ban, ...).
                    gaveUp = cur; Control.event("ptc-import", "sign-in refused both ways"); return;
                }
                boolean next = !asNew(cur);
                p.edit().putBoolean("new:" + cur, next).putBoolean("flipped:" + cur, true).commit();
                Control.event("ptc-import", "sign-in refused; retrying as a " + (next ? "new" : "returning") + " player");
            }
            AccountProfiles.restartSignIn();
        });
    }
    /** The game is signed in but has no trainer name yet: a new account before its first steps. */
    static void signedInWithoutTrainer(boolean now) {
        if (PtcLogins.cached(AccountProfiles.currentId()) == null) return;
        // Any other report from the game (signed out, no service, a full identity) ends the wait.
        synchronized (LOCK) { if (!now) noTrainerSince = 0; else if (noTrainerSince == 0) noTrainerSince = SystemClock.elapsedRealtime(); }
    }

    private static void load() {
        if (loaded) return;
        SharedPreferences p = AccountSwitcher.runStore(STORE);
        if (p == null) return;
        loaded = true;
        running = p.getBoolean("running", false); onboard = p.getBoolean("onboard", false);
        String queue = p.getString("ids", "");
        ids = queue.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(queue.split(",")));
        index = p.getInt("index", 0); failed = p.getInt("failed", 0); tries = p.getInt("tries", 0);
        origin = p.getString("origin", ""); message = p.getString("message", ""); phaseWall = p.getLong("phaseWall", 0);
    }
    private static void save() {
        SharedPreferences p = AccountSwitcher.runStore(STORE);
        if (p == null) return;
        p.edit().putBoolean("running", running).putBoolean("onboard", onboard).putString("ids", String.join(",", ids))
            .putInt("index", index).putInt("failed", failed).putInt("tries", tries).putString("origin", origin).putString("message", message)
            .putLong("phaseWall", phaseWall).commit();
    }

    /** Asks for the file, then imports it and starts signing in. */
    static void pick(Activity activity, boolean doOnboarding) {
        if (activity == null || running() || !AccountProfiles.canSwitch()) return;
        GpxDocuments.open(activity, new GpxDocuments.Callback() {
            @Override public void onPicked(Uri uri) { io.execute(() -> importFile(activity, uri, doOnboarding)); }
            @Override public void onCancelled() {}
        });
    }

    private static void importFile(Activity activity, Uri uri, boolean doOnboarding) {
        String note;
        try {
            byte[] bytes;
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new java.io.IOException("unreadable");
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                for (int n; (n = in.read(chunk)) > 0; ) { buffer.write(chunk, 0, n); if (buffer.size() > PtcCsv.MAX_BYTES) throw new java.io.IOException("File too large"); }
                bytes = buffer.toByteArray();
            }
            PtcCsv.Result parsed = PtcCsv.parse(new String(bytes, StandardCharsets.UTF_8));
            if (parsed.error != null) { toast(activity, parsed.error); return; }
            AccountProfileStore store = AccountProfiles.store();
            if (store == null) { toast(activity, "Accounts unavailable"); return; }
            List<String> queue = new ArrayList<>();
            int known = 0, full = 0, added = 0, skipped = parsed.skipped;
            for (String[] account : parsed.accounts) {
                String existing = PtcLogins.profileFor(account[0]);
                if (existing != null && store.get(existing) != null) {
                    // Already imported: refresh the password; sign in again only if it never finished.
                    PtcLogins.put(existing, account[0], account[1], account[2]); known++; forget(existing);
                    if (!store.get(existing).bound()) queue.add(existing);
                    continue;
                }
                AccountProfileStore.Profile created;
                try { created = store.add(account[0].length() > 40 ? account[0].substring(0, 40) : account[0]); }
                catch (AccountProfileStore.ProfileLimitException limit) { full++; continue; }
                catch (java.io.IOException notSaved) { skipped++; continue; }
                try { PtcLogins.put(created.id, account[0], account[1], account[2]); }
                catch (java.io.IOException notSaved) { try { store.remove(created.id); } catch (Exception ignored) {} skipped++; continue; }
                queue.add(created.id); added++;
            }
            note = "Imported " + added + (known > 0 ? ", " + known + " known" : "")
                + (skipped > 0 ? ", " + skipped + " skipped" : "")
                + (full > 0 ? ". Skipped " + full + " because the " + AccountProfileStore.MAX_PROFILES + "-account limit was reached." : "");
            Control.event("ptc-import", "file read: new=" + added + " toSignIn=" + queue.size() + " known=" + known + " skipped=" + (skipped + full) + " limitReached=" + full);
            if (!queue.isEmpty()) synchronized (LOCK) {
                load();
                if (running) { toast(activity, "Import already running"); return; }
                ids = queue; index = 0; failed = 0; tries = 0; counted = false; origin = AccountProfiles.currentId(); onboard = doOnboarding;
                running = true; message = "Signing in 1/" + ids.size(); phaseWall = System.currentTimeMillis();
                save();
            }
        } catch (Exception error) { note = "Import failed"; Control.event("ptc-import", "failed: " + error.getClass().getSimpleName()); }
        toast(activity, note);
    }

    private static void toast(Activity activity, String text) { main.post(() -> AccountSessions.toast(activity, text)); }

    /**
     * Startup, before the game's first screen: the PTC sign-in page is put in place and imported logins
     * are loaded (the sign-in screens can open within a second, and must find them). Logins left behind
     * by a delete that was cut short are dropped afterwards.
     */
    static void startup(android.app.Application app, AccountProfileStore store) {
        PtcWebAuth.install();
        if (new java.io.File(app.getNoBackupFilesDir(), "pgrazor-account-sessions-v1/" + AccountSessionVault.PTC_ID + ".bin").isFile()) PtcLogins.warm();
        io.execute(() -> {
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (AccountProfileStore.Profile p : store.list()) ids.add(p.id);
            PtcLogins.prune(ids);
        });
    }
    /** The profile has an imported login. */
    static boolean imported(String id) { return PtcLogins.cached(id) != null; }

    static boolean browserSignIn(Activity activity, String id) {
        return activity.getSharedPreferences(STORE, 0).getBoolean("browser:" + id, false);
    }

    static void setBrowserSignIn(Activity activity, String id, boolean enabled) {
        activity.getSharedPreferences(STORE, 0).edit().putBoolean("browser:" + id, enabled).apply();
    }

    static void updatePassword(Activity activity, String id, String username, String password) {
        io.execute(() -> {
            try {
                PtcLogins.updatePassword(id, username, password);
                toast(activity, "Saved PTC password updated");
            } catch (Exception error) {
                toast(activity, "Could not update the saved PTC password");
            }
        });
    }
    /**
     * An imported profile never tied to a trainer may be left without being verified. One that has been
     * is not: its saved sign-in must never be replaced by whatever is signed in now.
     */
    static boolean leavable(AccountProfileStore store, String id) {
        AccountProfileStore.Profile p = store.get(id);
        return imported(id) && p != null && !p.bound();
    }
    /** A deleted account takes its login and sign-in notes with it. */
    static void forgetDeleted(String id) {
        PtcLogins.remove(id);
        SharedPreferences p = AccountSwitcher.runStore(STORE);
        if (p != null) p.edit().remove("browser:" + id).apply();
        forget(id);
    }
    static void forget(String id) {
        SharedPreferences p = AccountSwitcher.runStore(STORE);
        if (p != null) p.edit().remove("new:" + id).remove("flipped:" + id).remove("refused:" + id).remove("setup:" + id).remove("done3:" + id).apply();
    }
    static void stop() {
        synchronized (LOCK) {
            load(); if (!running) return;
            AccountProfileStore store = AccountProfiles.store();
            boolean away = !AccountProfiles.currentId().equals(origin) && store != null && store.get(origin) != null;
            // Stopped on an imported account: the run's last step, going back, still happens.
            if (away) { index = ids.size(); message = "Returning"; phaseWall = System.currentTimeMillis(); tries = 0; counted = false; }
            else { running = false; message = "Import stopped"; }
            save();
            if (!away) AccountSwitcher.cancel(OWNER);
        }
        Control.event("ptc-import", "stopped");
    }

    /** Session reset (new process): the saved run carries on. */
    static void reset() { synchronized (LOCK) { lastTick = 0; } }

    /** Drives the run; called about once a second on the main thread. */
    static void tick() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastTick < TICK_MS) return;
        lastTick = now;
        synchronized (LOCK) {
            load();
            if (firstTick == 0) firstTick = now;
            if (finishing || now - firstTick < FINISH_WINDOW_MS) {
                String here = AccountProfiles.currentId();
                SharedPreferences p = AccountSwitcher.runStore(STORE);
                finishing = !setupDone && now - firstTick < FINISH_WINDOW_MS && AccountProfiles.verified() && p != null
                    && !p.getBoolean("done3:" + here, false) && PtcLogins.cached(here) != null;
            }
            if (!running) return;
            AccountProfileStore store = AccountProfiles.store();
            if (store == null) return;
            String cur = AccountProfiles.currentId();
            long wall = System.currentTimeMillis();
            // Past the end: back to where the run started.
            if (index >= ids.size()) {
                if (cur.equals(origin) || store.get(origin) == null || wall - phaseWall > ACCOUNT_MS) { finish(); return; }
                go(origin);
                return;
            }
            // The saved phase start doubles as the earliest switch time, even after a restart.
            if (index > 0 && wall < phaseWall) {
                if (phaseWall - wall <= BETWEEN_ACCOUNTS_MS) return;
                phaseWall = wall; // The device clock moved backwards. Don't stall the queue.
                save();
            }
            String target = ids.get(index);
            if (store.get(target) == null) { next(false, wall); return; }  // deleted meanwhile
            if (!cur.equals(target)) {
                if (!counted) { counted = true; tries++; save(); }
                if (wall - phaseWall > ACCOUNT_MS) { Control.event("ptc-import", "account " + (index + 1) + " could not be opened"); next(false, wall); return; }
                // Signing in kept landing on another profile: that login already has one. Leave it there.
                if (tries > MAX_TRIES) { Control.event("ptc-import", "account " + (index + 1) + " already has a profile"); next(false, wall); return; }
                go(target); return;
            }
            if (AccountProfiles.verified()) {
                // A new account being set up has its name now; the last steps get a moment to end.
                if (onboard && noTrainer && !setupDone) { if (verifiedAt == 0) verifiedAt = now; if (now - verifiedAt < FINISH_MS) return; }
                Control.event("ptc-import", "account " + (index + 1) + " signed in"); next(true, wall); return;
            }
            if (noTrainerSince != 0 && now - noTrainerSince > NO_TRAINER_MS) {
                // A new account: signed in, its first steps (name, avatar, tutorial) still to do.
                if (!noTrainer) {
                    noTrainer = true;
                    if (onboard) {
                        SharedPreferences p = AccountSwitcher.runStore(STORE);
                        setupName = candidate(cur, p == null ? 0 : p.getInt("refused:" + cur, 0)); setupSince = now;
                        // Setup has its own, longer limit, counted from its start and kept across its restart.
                        if (p != null && !p.getBoolean("setup:" + cur, false)) { p.edit().putBoolean("setup:" + cur, true).commit(); phaseWall = wall; }
                        message = "Setting up " + (index + 1) + "/" + ids.size(); save();
                        Control.event("ptc-import", "account " + (index + 1) + " signed in; setting it up");
                    }
                }
                if (!onboard) {
                    Control.event("ptc-import", "account " + (index + 1) + " signed in; new account, first steps not done");
                    next(true, wall); return;
                }
                if (gaveUp.equals(cur)) { Control.event("ptc-import", "account " + (index + 1) + " signed in; no trainer name was accepted"); next(false, wall); return; }
                // Each restart during setup (after the starter) starts this clock again; the account's own limit still holds.
                if (now - setupSince > SETUP_MS || wall - phaseWall > 2 * SETUP_MS) {
                    Control.event("ptc-import", "account " + (index + 1) + " signed in; setup did not finish");
                    setupName = ""; next(false, wall);
                }
                return;
            }
            if ("cancelled".equals(PtcWebAuth.status())) { Control.event("ptc-import", "account " + (index + 1) + " sign-in cancelled"); next(false, wall); return; }
            if (gaveUp.equals(cur)) { Control.event("ptc-import", "account " + (index + 1) + " could not sign in"); next(false, wall); return; }
            SharedPreferences notes = AccountSwitcher.runStore(STORE);
            long limit = onboard && notes != null && notes.getBoolean("setup:" + cur, false) ? 2 * SETUP_MS : ACCOUNT_MS;
            if (wall - phaseWall > limit) { Control.event("ptc-import", "account " + (index + 1) + " did not reach the map"); next(false, wall); }
        }
    }
    private static void next(boolean ok, long wall) {
        if (!ok) failed++;
        AccountSwitcher.cancel(OWNER);
        index++; tries = 0; counted = false; setupName = ""; setupDone = false; verifiedAt = 0;
        // Start the next account's timeout after the pause. Returning home needs no delay.
        phaseWall = wall + (index < ids.size() ? BETWEEN_ACCOUNTS_MS : 0);
        message = index < ids.size() ? "Signing in " + (index + 1) + "/" + ids.size() : "Returning";
        save();
    }
    private static void finish() {
        running = false;
        message = "Imported " + (ids.size() - failed) + "/" + ids.size();
        save();
        Control.event("ptc-import", "done: ok=" + (ids.size() - failed) + " failed=" + failed);
    }
    /** Switches to the profile when the game can; asks again until the restart happens. */
    private static void go(String id) {
        if (AccountSwitcher.pending(OWNER)) { AccountSwitcher.tick(); return; }
        if (AccountProfiles.canSwitch()) AccountSwitcher.request(OWNER, id);
        else AccountProfiles.leaveUnverified(id);
    }
}
