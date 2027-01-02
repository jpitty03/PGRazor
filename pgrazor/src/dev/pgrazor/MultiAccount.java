package dev.pgrazor;

import android.content.SharedPreferences;
import android.os.SystemClock;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/**
 * Multi-account runs: one of Auto-Raid, Auto Gym, Auto Rocket, Auto Max or EZ Button Dailies, on each of the
 * saved accounts the user ticked, one after the other. When the automation ends on an account (done, a
 * limit reached, or stopped by a failure) the run switches to the next account ({@link AccountSwitcher},
 * a game restart) and starts it again there with the same settings and any lower limit chosen for that trainer. After the last account it switches
 * back to the account the run started on and stops. An unresolved raid instead waits on that
 * account until the player finishes manually and explicitly continues, or stops the run.
 *
 * <p>Account switching is only offered with Sync location on, so every account starts where the run began.
 * When an account still has a cooldown, the run either waits for it to end or skips that account.
 * The run lives in device-wide preferences, so it carries on after each restart. It is driven from the main
 * thread by {@link #tick}, once a second.
 */
public final class MultiAccount {
    private MultiAccount() {}

    public enum Kind {
        RAID("raid", "Auto-Raid"), GYM("gym", "Auto Gym"), ROCKET("rocket", "Auto Rocket"), MAX("max", "Auto Max"), DAILIES("dailies", "Dailies");
        final String key, label;
        Kind(String key, String label) { this.key = key; this.label = label; }
        static Kind of(String key) { for (Kind k : values()) if (k.key.equals(key)) return k; return null; }
    }

    static final int COOLDOWN_WAIT = 0, COOLDOWN_SKIP = 1;
    private static final String PREFS = "pgrazor-multi-v1", OWNER = "multi";
    /** Longest wait for an account to come up ready after a switch, or for a switch to happen. */
    static final long READY_MS = 4 * 60_000, SWITCH_MS = 4 * 60_000;
    private static final long OVERLAY_HOLD_MS = 30_000, TICK_MS = 1000;
    /** The game says it's ready but the map never showed (stuck loading screen): restart it, at most RESTARTS times. */
    private static final long LOAD_MS = 60_000;
    private static final int RESTARTS = 2;
    private static final Object LOCK = new Object();

    // Saved run (device-wide).
    private static boolean loaded, running;
    private static Kind kind;
    private static String home = "", settings = "", message = "", phase = "idle";
    private static final List<String> ids = new ArrayList<>(), results = new ArrayList<>();
    private static int index, cooldownMode, restarts;
    private static long phaseWall;
    private static long raidStarted;
    private static int raidAccounts;
    private static volatile RaidRunLog raidLog;
    private static volatile int raidSlot = -1;
    static RaidRunLog lastRaidLog() { synchronized (LOCK) { load(); return raidLog; } }
    // Called with the AutoRaid lock held. Never take the multi-account lock here.
    static void recordRaidEvent(org.json.JSONObject event) {
        RaidRunLog log = raidLog;
        int slot = raidSlot;
        if (log != null && slot >= 0) log.event(slot, event);
    }
    private static void openRaidLog() {
        java.io.File current = Control.currentLog();
        raidLog = current == null || raidStarted == 0 ? null :
            new RaidRunLog(current.getParentFile(), raidStarted, raidAccounts);
    }
    private static void noteRaid(String detail) {
        if (kind == Kind.RAID && raidLog != null) raidLog.append(index, detail);
    }
    // Not saved.
    private static long lastTick, endedAt, readyAt;
    /** This process started the current account's automation (a restart loses it with the automation). */
    private static boolean startedHere;
    private static volatile boolean busyFlag;
    private static volatile Kind busyKind;
    private static volatile boolean raidManual;
    static boolean raidPaused() { return raidManual; }

    private static SharedPreferences prefs() { return AccountSwitcher.runStore(PREFS); }

    private static void load() {
        if (loaded) return;
        SharedPreferences p = prefs();
        if (p == null) return;
        running = p.getBoolean("running", false); kind = Kind.of(p.getString("kind", ""));
        home = p.getString("home", ""); settings = p.getString("settings", ""); message = p.getString("message", "");
        phase = p.getString("phase", "idle"); index = p.getInt("index", 0); cooldownMode = p.getInt("cooldown", COOLDOWN_WAIT);
        phaseWall = p.getLong("phaseWall", 0);
        raidStarted = p.getLong("raidStarted", 0);
        raidAccounts = p.getInt("raidAccounts", 0);
        openRaidLog();
        restarts = p.getInt("restarts", 0);
        ids.clear(); ids.addAll(split(p.getString("ids", "")));
        results.clear(); for (String r : p.getString("results", "").split("\n")) if (!r.isEmpty()) results.add(r);
        if (kind == null) running = false;
        loaded = true;
        publishState();
    }

    private static void publishState() {
        busyFlag = running; busyKind = running ? kind : null;
        raidManual = running && kind == Kind.RAID && "manual".equals(phase);
        raidSlot = running && kind == Kind.RAID && "active".equals(phase) ? index : -1;
    }

    private static void save() {
        publishState();
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit().putBoolean("running", running).putString("kind", kind == null ? "" : kind.key).putString("home", home)
            .putString("settings", settings).putString("message", message).putString("phase", phase).putInt("index", index)
            .putInt("cooldown", cooldownMode).putLong("phaseWall", phaseWall).putInt("restarts", restarts).putString("ids", String.join(",", ids))
            .putLong("raidStarted", raidStarted).putInt("raidAccounts", raidAccounts)
            .putString("results", String.join("\n", results)).commit();
    }

    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        for (String id : s.split(",")) if (!id.trim().isEmpty() && !out.contains(id.trim())) out.add(id.trim());
        return out;
    }

    // --- Per-automation choices (device-wide, so every account sees the same list) ----------------------------

    /** The accounts ticked for this automation, in the saved-account order. Empty = this account only. */
    public static List<String> selected(Kind k) {
        SharedPreferences p = prefs();
        List<String> saved = p == null ? Collections.emptyList() : split(p.getString("sel." + k.key, ""));
        List<String> out = new ArrayList<>();
        for (AccountProfileStore.Profile a : accounts()) if (saved.contains(a.id)) out.add(a.id);
        return out;
    }
    public static void setSelected(Kind k, List<String> chosen) {
        SharedPreferences p = prefs();
        if (p != null) p.edit().putString("sel." + k.key, String.join(",", chosen)).commit();
    }
    static Properties caps(Kind k) {
        SharedPreferences p = prefs();
        return p == null ? new Properties() : read(p.getString("caps." + k.key, ""));
    }

    static boolean saveSelection(Kind k, List<String> chosen, Properties caps) {
        SharedPreferences p = prefs();
        return p != null && p.edit().putString("sel." + k.key, String.join(",", chosen))
            .putString("caps." + k.key, write(caps)).commit();
    }

    /** Adjust a private copy, keyed by profile rather than queue position. A cap never raises the shared limit. */
    static Properties limited(Kind k, Properties config, String id) {
        String value = config.getProperty("cap." + id);
        if (value == null || k == Kind.DAILIES) return config;
        String field;
        switch (k) {
            case RAID: field = "autoRaidMaxRaids"; break;
            case GYM: field = "autoGymMaxGyms"; break;
            case ROCKET: field = "autoRocketMaxBattles"; break;
            case MAX: field = "autoMaxMaxBattles"; break;
            default: return config;
        }
        try {
            int cap = Integer.parseInt(value), common = Integer.parseInt(config.getProperty(field));
            if (common > 0 && cap > 0) {
                config.setProperty(field, Integer.toString(Math.min(cap, common)));
                return config;
            }
        } catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException("Check account limits before starting.");
    }

    /** The automation's "Multi-account" switch (off by default). */
    public static boolean switchedOn(Kind k) { SharedPreferences p = prefs(); return p != null && p.getBoolean("on." + k.key, false); }
    public static void setSwitchedOn(Kind k, boolean on) { SharedPreferences p = prefs(); if (p != null) p.edit().putBoolean("on." + k.key, on).commit(); }
    /** Multi-account is on for this automation: switched on, and at least one account other than this one is ticked. */
    public static boolean enabled(Kind k) {
        if (!switchedOn(k)) return false;
        String cur = AccountSwitcher.current();
        for (String id : selected(k)) if (!id.equals(cur)) return true;
        return false;
    }
    public static int cooldownMode(Kind k) { SharedPreferences p = prefs(); return p == null ? COOLDOWN_WAIT : p.getInt("cool." + k.key, COOLDOWN_WAIT); }
    static TrainerTeam.Mode teamMode(Kind k) {
        SharedPreferences p = prefs();
        return p == null ? TrainerTeam.Mode.ASK : TrainerTeam.Mode.read(p.getString("team." + k.key, ""));
    }
    static void setTeamMode(Kind k, TrainerTeam.Mode mode) {
        SharedPreferences p = prefs();
        if (p != null) p.edit().putString("team." + k.key, mode.name()).commit();
    }
    public static void setCooldownMode(Kind k, int mode) { SharedPreferences p = prefs(); if (p != null) p.edit().putInt("cool." + k.key, mode == COOLDOWN_SKIP ? COOLDOWN_SKIP : COOLDOWN_WAIT).commit(); }

    /** Saved accounts that can be switched to without signing in (the current one included). */
    static List<AccountProfileStore.Profile> accounts() {
        List<AccountProfileStore.Profile> out = new ArrayList<>();
        AccountProfileStore store = AccountProfiles.store();
        if (store == null) return out;
        String cur = AccountSwitcher.current();
        for (AccountProfileStore.Profile p : store.list()) if (p.id.equals(cur) || AccountSwitcher.usable(p.id)) out.add(p);
        return out;
    }

    // --- Status --------------------------------------------------------------------------------------------

    public static boolean running() { return busyFlag; }
    public static boolean running(Kind k) { return busyFlag && busyKind == k; }
    /** Another automation's multi-account run is under way, so {@code k} can't start now. */
    public static boolean blocks(Kind k) { return busyFlag && busyKind != k; }

    public static String status() {
        synchronized (LOCK) {
            load();
            if (!running && results.isEmpty()) return message;
            StringBuilder b = new StringBuilder(running ? progress() : message);
            for (String r : results) b.append('\n').append(r);
            return b.toString();
        }
    }

    public static boolean overlayVisible() {
        return busyFlag || endedAt != 0 && SystemClock.elapsedRealtime() - endedAt < OVERLAY_HOLD_MS;
    }

    /** "Auto Rocket 2/3 | trainer: what it is doing". */
    public static String overlayStatus() {
        synchronized (LOCK) {
            load();
            if (kind == null) return message;
            if (!running) return kind.label + " | " + message;
            return kind.label + " " + Math.min(index + 1, ids.size()) + "/" + ids.size() + " | " + progress();
        }
    }

    private static String progress() {
        String who = AccountSwitcher.trainer(AccountSwitcher.current());
        if ("active".equals(phase) && kind != null) return (who.isEmpty() ? "" : who + ": ") + automationStatus(kind);
        return message;
    }

    public static Kind kind() { synchronized (LOCK) { load(); return kind; } }

    // --- Runs ----------------------------------------------------------------------------------------------

    /**
     * Starts a multi-account run of {@code k} with {@code prefs} (the automation's settings, used on every
     * account). Throws with a short reason when it can't start.
     */
    public static void start(Kind k, Properties prefs) {
        if (TrainerTeam.pending() != null) throw new IllegalStateException("Finish the current team check first.");
        if (!AccountProfiles.globalLocation()) throw new IllegalStateException("Turn on Sync location in Accounts first.");
        if (!AccountSwitcher.ready() || AccountSwitcher.trainer(AccountSwitcher.current()).isEmpty()) throw new IllegalStateException("Game not ready.");
        if (Trade.running() || otherRunning(null)) throw new IllegalStateException("Stop the current automation first.");
        if (k == Kind.GYM) {
            AutoGymPreferences g = new AutoGymPreferences(); g.read(prefs);
            if (g.maxGyms <= 0) throw new IllegalStateException("Set Gyms to take down for multi-account.");
        }
        List<String> chosen = selected(k);
        String cur = AccountSwitcher.current();
        for (String id : chosen) if (!id.equals(cur) && !AccountSwitcher.usable(id)) throw new IllegalStateException("Sign in to " + AccountSwitcher.trainer(id) + " once first.");
        List<String> order = new ArrayList<>();
        if (chosen.contains(cur)) order.add(cur);
        for (String id : chosen) if (!id.equals(cur)) order.add(id);
        if (!enabled(k)) throw new IllegalStateException("Pick another account.");
        synchronized (LOCK) {
            load();
            if (running) throw new IllegalStateException("A multi-account run is already going.");
            Properties frozen = new Properties(); frozen.putAll(prefs);
            if (k != Kind.DAILIES) {
                Properties limits = caps(k);
                for (String id : order) {
                    String value = limits.getProperty(id);
                    if (value == null) continue;
                    frozen.setProperty("cap." + id, value);
                    limited(k, new Properties(frozen), id);
                }
            }
            if (TrainerTeam.required(k)) frozen.setProperty("unassignedTeam", teamMode(k).name());
            kind = k; home = cur; settings = write(frozen); ids.clear(); ids.addAll(order); results.clear();
            if (kind == Kind.RAID) {
                raidStarted = System.currentTimeMillis();
                raidAccounts = order.size();
                openRaidLog();
            }
            index = 0; cooldownMode = cooldownMode(k); running = true; endedAt = 0; AccountSwitcher.cancel(OWNER);
            enter(order.get(0).equals(cur) ? "wait" : "switch", "Starting");
            save();
        }
        Control.event("multi-account", "Started " + k.label + " on " + count(order.size()));
        lastTick = 0;
    }

    /** Stops the run (and the automation, if it is running now). Returns false when no run of {@code k} is going. */
    public static boolean stop(Kind k) {
        boolean active;
        synchronized (LOCK) {
            load();
            if (!running || kind != k) return false;
            active = "active".equals(phase);
            end("Stopped");
        }
        if (active) stopAutomation(k);
        return true;
    }

    private static void end(String text) {
        TrainerTeam check = TrainerTeam.pending();
        if (check != null && check.single == null) check.release();
        noteRaid("run stopped during " + phase);
        running = false; phase = "idle"; message = text; endedAt = SystemClock.elapsedRealtime(); AccountSwitcher.cancel(OWNER); save();
        Control.event("multi-account", text + (results.isEmpty() ? "" : " · " + String.join(" · ", results)));
    }

    private static void enter(String next, String text) {
        phase = next; message = text; phaseWall = System.currentTimeMillis(); startedHere = false; readyAt = 0; restarts = 0;
    }

    /** The account at {@link #index} is finished: note how it went and go on to the next, or home. */
    private static void advance(String result) {
        noteRaid("advance " + result);
        String who = AccountSwitcher.trainer(ids.get(Math.min(index, ids.size() - 1)));
        results.add((who.isEmpty() ? "Account " + (index + 1) : who) + ": " + result);
        index++;
        if (index >= ids.size()) enter("home", "Back to " + AccountSwitcher.trainer(home));
        else enter("switch", "Next: " + AccountSwitcher.trainer(ids.get(index)));
        save();
    }

    static void continueAfterRaid() {
        synchronized (LOCK) {
            load();
            if (!raidManual) return;
            if (index < 0 || index >= ids.size() || !AccountSwitcher.current().equals(ids.get(index)) || !AccountSwitcher.ready()
                    || !Control.automationReady() || Control.catchScreenVisible() || !Control.automationMapReady())
                throw new IllegalStateException("Finish the raid and return to the map on this account first.");
            Control.event("multi-account", "Player confirmed raid review on account " + (index + 1));
            advance("Manually reviewed");
        }
    }

    /** Session reset (new process): the saved run carries on; only in-memory timing is cleared. */
    public static void reset() { synchronized (LOCK) { lastTick = 0; readyAt = 0; } }

    // --- Driving the run (main thread, Pad's motion tick) -----------------------------------------------------

    public static void tick() {
        TrainerTeam.tickSingle();
        long now = SystemClock.elapsedRealtime();
        if (now - lastTick < TICK_MS) return;
        lastTick = now;
        Kind startKind = null; Properties startPrefs = null; String startWho = ""; boolean restart = false;
        synchronized (LOCK) {
            load();
            if (!running || kind == null) return;
            if (raidManual) return; // No load timeout, restart, switch or automatic pass retry.
            long wall = System.currentTimeMillis(), inPhase = wall - phaseWall;
            String cur = AccountSwitcher.current();
            // Each account must start where the run began: never go on without Sync location.
            if (!AccountProfiles.globalLocation() && !"active".equals(phase)) { end("Stopped: Sync location is off"); return; }
            // A switch restarts the game and would cut off any other automation: wait for it to finish.
            if (("home".equals(phase) || "switch".equals(phase) || "wait".equals(phase)) && otherRunning(null)) {
                phaseWall = wall; message = "Waiting for another automation to stop"; return;
            }
            switch (phase) {
                case "home":
                    if (cur.equals(home)) { end("Done: " + count(ids.size())); return; }
                    if (!go(home, inPhase)) end("Couldn't switch back to " + AccountSwitcher.trainer(home));
                    return;
                case "switch":
                case "wait": {
                    String target = ids.get(index), name = AccountSwitcher.trainer(target);
                    if (!cur.equals(target)) {
                        if (!go(target, inPhase)) advance("couldn't switch");
                        return;
                    }
                    if ("switch".equals(phase)) { enter("wait", "Waiting for " + name); save(); return; }
                    if (!AccountSwitcher.ready() || !Control.automationReady()) {
                        if (inPhase > READY_MS) advance("game not ready");
                        else message = "Waiting for " + name;
                        return;
                    }
                    if (!Control.mapShown()) {
                        if (readyAt == 0) readyAt = now;
                        if (now - readyAt < LOAD_MS) { message = "Waiting for " + name; return; }
                        if (restarts >= RESTARTS || Control.accountActivity() == null) { advance("game stuck loading"); return; }
                        restarts++; readyAt = 0; phaseWall = wall; message = name + ": restarting the game"; save();
                        Control.event("multi-account", name + ": stuck loading; restarting the game");
                        restart = true;
                        break;
                    }
                    long cooldown = Cooldown.remaining();
                    if (cooldown > 0 && kind != Kind.DAILIES) {
                        if (cooldownMode == COOLDOWN_SKIP) { advance("skipped (cooldown " + clock(cooldown) + ")"); return; }
                        message = name + ": cooldown " + clock(cooldown);
                        return;
                    }
                    Properties config;
                    try { config = limited(kind, read(settings), target); }
                    catch (IllegalArgumentException bad) { end("Stopped: invalid saved account limits"); return; }
                    if (TrainerTeam.required(kind)) {
                        try {
                            validateTeamStart(kind, config);
                            TrainerTeam.begin(kind, TrainerTeam.Mode.read(config.getProperty("unassignedTeam")), null);
                        } catch (IllegalArgumentException | IllegalStateException e) {
                            advance("not started: " + e.getMessage()); return;
                        }
                        enter("team", name + ": checking team"); save(); return;
                    }
                    noteRaid("starting");
                    startKind = kind; startPrefs = config; startWho = name;
                    break;
                }
                case "team": {
                    TrainerTeam check = TrainerTeam.pending();
                    if (check == null || check.kind != kind || !cur.equals(ids.get(index)) || otherRunning(null)) {
                        end("Stopped: team check interrupted"); return;
                    }
                    check.poll();
                    message = check.trainer + ": " + check.message;
                    if (check.state == TrainerTeam.State.STOP) { end(message); return; }
                    if (check.state == TrainerTeam.State.SKIP) { check.release(); advance(check.message); return; }
                    if (check.state != TrainerTeam.State.READY) return;
                    check.release();
                    if (!Control.mapShown() || Cooldown.remaining() > 0) {
                        enter("wait", check.trainer + ": waiting for map"); save(); return;
                    }
                    noteRaid("starting");
                    try { startPrefs = limited(kind, read(settings), cur); }
                    catch (IllegalArgumentException bad) { end("Stopped: invalid saved account limits"); return; }
                    startKind = kind; startWho = check.trainer;
                    break;
                }
                case "active": {
                    if (automationRunning(kind)) return;
                    // A stopped walk can still have an open bird encounter. Don't restart the game over it.
                    if (kind == Kind.DAILIES && OneShotAutomation.birdPending()) { message = AccountSwitcher.trainer(cur) + ": Galarian bird. Catch it to continue."; return; }
                    String result = automationStatus(kind);
                    // A reset or restart loses the controller's last result. Never replay a pass or
                    // treat this as completion. Other automations retain their stop-on-reset policy.
                    boolean interrupted = !startedHere || result.isEmpty() || result.startsWith("Not running");
                    if (kind == Kind.RAID && (interrupted || !AutoRaid.rotationSafe() || Control.catchScreenVisible())) {
                        if (interrupted) result = "Raid interrupted before the result was saved.";
                        noteRaid("manual review " + result);
                        enter("manual", "Paused. Check the raid, then continue from the map. " + result);
                        AccountSwitcher.cancel(OWNER);
                        save();
                        Control.event("multi-account", "Paused on account " + (index + 1) + ". " + result);
                        return;
                    }
                    if (interrupted) {
                        end("Stopped: " + AccountSwitcher.trainer(cur) + " was interrupted"); return;
                    }
                    advance(result);
                    return;
                }
                default:
                    end("Stopped"); return;
            }
        }
        if (restart) {
            // Same account, so no switch: the saved run carries on in "wait" in the new process.
            if (!AccountRestartActivity.launch(Control.accountActivity(), false)) {
                synchronized (LOCK) { if (running) advance("game stuck loading"); }
            }
            return;
        }
        // Outside LOCK: the automations take their own locks (and Control's).
        String refused = null;
        try { startAutomation(startKind, startPrefs); }
        catch (RuntimeException e) { refused = e.getMessage() == null ? "couldn't start" : e.getMessage(); }
        boolean orphan;
        synchronized (LOCK) {
            orphan = !running || kind != startKind;
            if (!orphan) {
                if (refused != null) advance("not started: " + refused);
                else { enter("active", startWho + ": started"); startedHere = true; save(); }
            }
        }
        if (orphan && refused == null) stopAutomation(startKind);  // stopped meanwhile
    }

    /** Asks for (or keeps waiting on) a switch to {@code id}; false once the switch has taken too long. */
    private static boolean go(String id, long inPhase) {
        if (kind == Kind.RAID && Control.catchScreenVisible()) {
            message = "Waiting for the encounter to close";
            phaseWall = System.currentTimeMillis();
            return true;
        }
        if (inPhase > SWITCH_MS) return false;
        if (AccountSwitcher.pending(OWNER)) { AccountSwitcher.tick(); message = "Switching to " + AccountSwitcher.trainer(id); return true; }
        if (!AccountSwitcher.ready()) { message = "Waiting to switch"; return true; }
        if (!AccountSwitcher.request(OWNER, id)) return false;
        message = "Switching to " + AccountSwitcher.trainer(id);
        Control.event("multi-account", message);
        return true;
    }

    private static String count(int n) { return n + (n == 1 ? " account" : " accounts"); }

    private static String clock(long ms) { long s = (ms + 999) / 1000; return s / 60 + ":" + String.format(java.util.Locale.US, "%02d", s % 60); }

    // --- The automations ------------------------------------------------------------------------------------

    static void validateTeamStart(Kind k, Properties prefs) {
        if (k == Kind.RAID) {
            AutoRaidPreferences raid = new AutoRaidPreferences(); raid.read(prefs); AutoRaid.validateStart(raid);
        } else if (k == Kind.GYM) {
            AutoGymPreferences gym = new AutoGymPreferences(); gym.read(prefs); AutoGym.validateStart(gym);
        }
    }

    static boolean otherRunning(Kind except) {
        for (Kind k : Kind.values()) if (k != except && automationRunning(k)) return true;
        return StampRally.running() || OneShotAutomation.enabled() || GiftBatchSettings.running() && except != Kind.DAILIES || Friends.running()
            || BatchEvolutionSettings.enabled() || ShundoSniper.active() || Trade.running();
    }

    static boolean automationRunning(Kind k) {
        switch (k) {
            case RAID: return AutoRaid.running();
            case GYM: return AutoGym.running();
            case ROCKET: return AutoRocket.running();
            case MAX: return AutoMax.running();
            default: return EzDailies.running();
        }
    }

    static String automationStatus(Kind k) {
        switch (k) {
            case RAID: return AutoRaid.status();
            case GYM: return AutoGym.status();
            case ROCKET: return AutoRocket.status();
            case MAX: return AutoMax.status();
            default: return EzDailies.status();
        }
    }

    private static void startAutomation(Kind k, Properties p) {
        switch (k) {
            case RAID: { AutoRaidPreferences v = new AutoRaidPreferences(); v.read(p); AutoRaid.start(v, false); break; }
            case GYM: { AutoGymPreferences v = new AutoGymPreferences(); v.read(p); AutoGym.start(v, false); break; }
            case ROCKET: { AutoRocketPreferences v = new AutoRocketPreferences(); v.read(p); AutoRocket.start(v, false); break; }
            case MAX: { AutoMaxPreferences v = new AutoMaxPreferences(); v.read(p); AutoMax.start(v, false); break; }
            default: EzDailies.start(Integer.parseInt(p.getProperty("steps", "0")),
                Boolean.parseBoolean(p.getProperty("incenseBirdAuto", "false")), EzDailies.readPassMeters(p),
                Boolean.parseBoolean(p.getProperty("ezIncludeMaxMegas", "false")),
                Boolean.parseBoolean(p.getProperty("ezBuddyBattle", "false")),
                Boolean.parseBoolean(p.getProperty("ezLeaderFast", "false")), EzDailies.readLeaderBattles(p),
                EzDailies.readHeading(p), EzDailies.readIncenseRoutes(p)); break;
        }
    }

    private static void stopAutomation(Kind k) {
        switch (k) {
            case RAID: AutoRaid.stop(); break;
            case GYM: AutoGym.stop(); break;
            case ROCKET: AutoRocket.stop(); break;
            case MAX: AutoMax.stop(); break;
            default: EzDailies.stop(); break;
        }
    }

    /** Keep the run's choices across restarts without changing another profile's preferences. */
    public static Properties dailies(int mask) {
        Properties p = new Properties();
        p.setProperty("steps", Integer.toString(mask));
        p.setProperty("incenseBirdAuto", Boolean.toString(Control.incenseBirdAuto()));
        p.setProperty("incenseHeading", Integer.toString(EzDailies.incenseHeading()));
        p.setProperty("incenseRoutes", Boolean.toString(EzDailies.incenseRoutes()));
        p.setProperty("ezPassMeters", Integer.toString(EzDailies.passMeters()));
        p.setProperty("ezIncludeMaxMegas", Boolean.toString(EzDailies.includeMaxMegas()));
        p.setProperty("ezBuddyBattle", Boolean.toString(EzDailies.buddyBattle()));
        p.setProperty("ezLeaderFast", Boolean.toString(EzDailies.leaderFast()));
        p.setProperty("ezLeaderBattles", Integer.toString(EzDailies.leaderBattles()));
        return p;
    }

    static String write(Properties p) {
        StringWriter w = new StringWriter();
        try { p.store(w, null); } catch (IOException impossible) { throw new IllegalStateException(impossible); }
        return w.toString();
    }

    static Properties read(String s) {
        Properties p = new Properties();
        try { p.load(new StringReader(s == null ? "" : s)); } catch (IOException impossible) { throw new IllegalStateException(impossible); }
        return p;
    }
}
