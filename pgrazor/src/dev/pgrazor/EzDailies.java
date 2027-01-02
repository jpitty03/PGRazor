package dev.pgrazor;

import android.os.SystemClock;
import java.util.Locale;
import java.util.Properties;
import org.json.JSONObject;

/**
 * EZ Button Dailies: one tap runs the chosen daily tasks in turn. The free Shop box, Buddy hearts, the
 * free Mega Evolution, the free Raid Pass and the research stamp are native steps (native/dailies.cpp,
 * command "D1|token|step|options|latitude|longitude" in transport slot 12); gifts reuse
 * {@link GiftBatchSettings} and the daily Route reuses the game Routes walker for one Route. Each step
 * reports done, skipped or an error, and the list moves on. Steps the game itself limits are checked
 * by the native side each time; the gifts and Route steps are remembered as done for the day. The
 * incense step runs last: native step 7 uses today's Daily Adventure Incense (skipped when there is
 * none), then {@link OneShotAutomation} walks until it ends and the last game Route is confirmed.
 */
public final class EzDailies {
    private EzDailies() {}

    /** The tasks, in the order they run. native: the dailies.cpp step number, 0 for a Java-side step. */
    public enum Step {
        BOX("Free Shop box", 1), GIFTS("Send & open gifts", 0), BUDDY("Buddy hearts", 2), MEGA("Free Mega Evolution", 3),
        RAID("Free Raid Pass", 4), STAMP("Research stamp", 5), ROUTE("Daily Route", 0), LEADER("Team Leader training", 6),
        INCENSE("Daily Incense walk", 7);
        public final String label; final int nativeStep;
        Step(String label, int nativeStep) { this.label = label; this.nativeStep = nativeStep; }
        int bit() { return 1 << ordinal(); }
    }
    public static final int ALL = (1 << Step.values().length) - 1;
    /** The order the steps run and are listed in (bits stay by declaration, so saved choices keep their meaning). */
    public static final Step[] ORDER = {Step.BOX, Step.GIFTS, Step.BUDDY, Step.MEGA, Step.RAID, Step.STAMP, Step.LEADER, Step.ROUTE, Step.INCENSE};
    /** Buddy: treat, play, snapshot and the snapshot's Smeargle photobomb; 16 cycles tagged buddies, 32 adds background battle hearts. */
    private static final int BUDDY_OPTIONS = 1 | 2 | 4 | 8, BUDDY_CYCLE = 16, BUDDY_BATTLE = 32;
    private static final int MEGA_INCLUDE_MAX = 1;
    private static final int LEADER_FAST = 1;
    static final int MAX_LEADER_BATTLES = 999;
    private static final long LEADER_GAP_MS = 2000, LEADER_MAP_WAIT_MS = 60000;
    public static final String DEFAULT_BUDDY_TAG = "buddy";
    private static final long NATIVE_LIMIT_MS = 200000, LEADER_LIMIT_MS = 660000, ROUTE_LIST_MS = 90000, ROUTE_MAP_WAIT_MS = 300000, ROUTE_LIMIT_MS = 3 * 3600000L;

    private static final Object LOCK = new Object();
    private static int steps = ALL;
    static final int MAX_PASS_METERS = 5000;
    private static int passMeters, runPassMeters;
    private static final FreePassWalk passWalk = new FreePassWalk();
    static int passMeters() { synchronized (LOCK) { return passMeters; } }
    static int readPassMeters(Properties p) {
        try {
            int n = Integer.parseInt(p.getProperty("ezPassMeters", "0"));
            return n >= 0 && n <= MAX_PASS_METERS ? n : 0;
        } catch (NumberFormatException invalid) { return 0; }
    }
    static void setPassMeters(int n) {
        if (n < 0 || n > MAX_PASS_METERS) throw new IllegalArgumentException("Invalid distance");
        synchronized (LOCK) { passMeters = n; }
        Control.saveSettings();
    }
    private static final DailyProgress progress = new DailyProgress();
    // A long run can span midnight. Each label belongs to the day that step finished.
    private static final String[] resultDays = new String[Step.values().length];
    private static String statusDay = "";
    private static boolean running;
    private static long token = System.currentTimeMillis(), since;
    private static Step[] runOrder = ORDER;
    private static int queue, current = -1, taskCount;
    private static boolean started;  // the current step's work was handed out
    private static boolean walkingRoute;
    /** Incense step: when the incense ends (elapsedRealtime; 0 until the native side has it going), its
     *  length in seconds when reported, and whether the walk was started. */
    private static long incenseUntil;
    private static int incenseSeconds;
    private static boolean incenseWalkStarted;
    private static boolean autoBird;
    // Keep the run's choice across profile changes. Resolve Auto after any earlier Route finishes.
    static final int CURRENT_HEADING = -1;
    private static int incenseHeading = CURRENT_HEADING, runHeading = CURRENT_HEADING;
    private static boolean incenseRoutes = true, runRoutes;
    private static boolean standaloneIncense;
    private static long routeBegan;
    private static boolean giftRetried;  // the gift pass was cut off once and started again
    private static boolean again;  // this run repeats steps already done today  // the Route step found a Route and is walking it
    private static String message = "Not running";
    private static boolean buddyCycle, buddyBattle, runBuddyBattle;
    private static boolean includeMaxMegas, runMaxMegas;
    private static boolean leaderFast, runLeaderFast;
    private static int leaderBattles = 1, runLeaderBattles = 1, leaderCompleted;
    private static String firstTrainingResult = "";
    private static String buddyTag = DEFAULT_BUDDY_TAG;
    private static final String[] results = new String[Step.values().length];

    public static int steps() { synchronized (LOCK) { return steps; } }
    static boolean standaloneIncenseRunning() { synchronized (LOCK) { return running && standaloneIncense; } }
    static int incenseHeading() { synchronized (LOCK) { return incenseHeading; } }
    static int displayedHeading() { synchronized (LOCK) { return running ? runHeading : incenseHeading; } }
    static boolean incenseRoutes() { synchronized (LOCK) { return incenseRoutes; } }
    static boolean displayedRoutes() { synchronized (LOCK) { return running ? runRoutes : incenseRoutes; } }
    static boolean readIncenseRoutes(Properties p) { return Boolean.parseBoolean(p.getProperty("incenseRoutes", "true")); }
    static void setIncenseRoutes(boolean value) {
        synchronized (LOCK) { incenseRoutes = value; }
        Control.saveSettings();
    }
    static int readHeading(Properties p) {
        try {
            int n = Integer.parseInt(p.getProperty("incenseHeading", "-1"));
            return n >= 0 && n < 360 ? n : CURRENT_HEADING;
        } catch (NumberFormatException invalid) { return CURRENT_HEADING; }
    }
    static void setIncenseHeading(int heading) {
        if (heading < CURRENT_HEADING || heading >= 360) throw new IllegalArgumentException("Enter a heading from 0 to 359.");
        synchronized (LOCK) { incenseHeading = heading; }
        Control.saveSettings();
    }
    /** Buddy hearts also swaps through each Pokémon with {@link #buddyTag()}, up to 20 swaps. */
    public static boolean buddyCycle() { synchronized (LOCK) { return buddyCycle; } }
    /** Buddy hearts also earns Battle hearts via background NPC training when the buddy is on the map. */
    public static boolean buddyBattle() { synchronized (LOCK) { return buddyBattle; } }
    static boolean includeMaxMegas() { synchronized (LOCK) { return includeMaxMegas; } }
    static void setIncludeMaxMegas(boolean on) { synchronized (LOCK) { includeMaxMegas = on; } Control.saveSettings(); }
    /** Team Leader training uses a fast background NPC training request instead of the battle UI. */
    public static boolean leaderFast() { synchronized (LOCK) { return leaderFast; } }
    public static void setLeaderFast(boolean on) { synchronized (LOCK) { leaderFast = on; } Control.saveSettings(); }
    static int leaderBattles() { synchronized (LOCK) { return leaderBattles; } }
    static int displayedLeaderBattles() { synchronized (LOCK) { return running && !standaloneIncense ? runLeaderBattles : leaderBattles; } }
    static int readLeaderBattles(Properties p) {
        try {
            int n = Integer.parseInt(p.getProperty("ezLeaderBattles", "1"));
            return n >= 1 && n <= MAX_LEADER_BATTLES ? n : 1;
        } catch (NumberFormatException invalid) { return 1; }
    }
    static void setLeaderBattles(int n) {
        if (n < 1 || n > MAX_LEADER_BATTLES) throw new IllegalArgumentException("Invalid battle count");
        synchronized (LOCK) { leaderBattles = n; }
        Control.saveSettings();
    }
    public static String buddyTag() { synchronized (LOCK) { return buddyTag; } }
    public static void setBuddyCycle(boolean on) { synchronized (LOCK) { buddyCycle = on; } Control.saveSettings(); }
    public static void setBuddyBattle(boolean on) { synchronized (LOCK) { buddyBattle = on; } Control.saveSettings(); }
    /** Throws IllegalArgumentException with a message for the user when the tag is not usable. */
    public static void setBuddyTag(String tag) {
        String clean = GymAutomationPreferences.normalizedTag(tag);
        synchronized (LOCK) { buddyTag = clean; }
        Control.saveSettings();
    }
    public static boolean running() { synchronized (LOCK) { return running; } }
    static boolean passActive() { synchronized (LOCK) { return current(Step.RAID) && runPassMeters > 0; } }
    /** True while the Team Leader training step runs. */
    public static boolean trainingRunning() { synchronized (LOCK) { return running && current == Step.LEADER.ordinal(); } }
    /** True while the Daily Route step runs. */
    public static boolean routeRunning() { synchronized (LOCK) { return running && current == Step.ROUTE.ordinal(); } }
    public static String status() {
        synchronized (LOCK) { return running || statusDay.equals(today()) ? message : "Not running"; }
    }
    static String overlayStatus() {
        synchronized (LOCK) {
            if (running && !standaloneIncense) {
                int position = taskCount - Integer.bitCount(queue);
                String next = "";
                for (Step step : runOrder) if ((queue & step.bit()) != 0) { next = " · Next: " + step.label; break; }
                return "Dailies | " + (position > 0 ? position + "/" + taskCount + " · " : "") + message + next;
            }
        }
        if (!standaloneIncenseRunning()) return "Dailies | " + status();
        return OneShotAutomation.incenseRunning() ? OneShotAutomation.overlayStatus() : "Daily Incense | " + status();
    }
    public static String result(Step step) {
        synchronized (LOCK) {
            String day = today();
            int i = step.ordinal();
            if (day.isEmpty()) return "";
            if (day.equals(resultDays[i])) return results[i];
            return progress.isDone(AccountProfiles.currentId(), day, step.bit()) ? "Done today" : "";
        }
    }
    private static void record(Step step, String text, String day) {
        results[step.ordinal()] = text;
        resultDays[step.ordinal()] = day;
    }
    private static void clearResults() {
        java.util.Arrays.fill(results, null);
        java.util.Arrays.fill(resultDays, null);
        statusDay = "";
    }

    public static void read(Properties p) {
        synchronized (LOCK) {
            try { int n = Integer.parseInt(p.getProperty("ezDailiesSteps", String.valueOf(ALL))); steps = n >= 0 && n <= ALL ? n : ALL; }
            catch (NumberFormatException invalid) { steps = ALL; }
            // A location fix may arrive after load. Keep other days and profiles until then.
            progress.read(p.getProperty("ezDailiesDoneBy", ""), ALL);
            passMeters = readPassMeters(p);
            incenseHeading = readHeading(p);
            incenseRoutes = readIncenseRoutes(p);
            buddyCycle = Boolean.parseBoolean(p.getProperty("ezBuddyCycle", "false"));
            buddyBattle = Boolean.parseBoolean(p.getProperty("ezBuddyBattle", "false"));
            includeMaxMegas = Boolean.parseBoolean(p.getProperty("ezIncludeMaxMegas", "false"));
            leaderFast = Boolean.parseBoolean(p.getProperty("ezLeaderFast", "false"));
            leaderBattles = readLeaderBattles(p);
            try { buddyTag = GymAutomationPreferences.normalizedTag(p.getProperty("ezBuddyTag", DEFAULT_BUDDY_TAG)); }
            catch (IllegalArgumentException invalid) { buddyTag = DEFAULT_BUDDY_TAG; }
        }
    }
    public static void write(Properties p) {
        synchronized (LOCK) {
            p.setProperty("ezDailiesSteps", String.valueOf(steps));
            p.setProperty("ezDailiesDoneBy", progress.serialize());
            p.setProperty("ezPassMeters", Integer.toString(passMeters));
            p.setProperty("incenseHeading", Integer.toString(incenseHeading));
            p.setProperty("incenseRoutes", Boolean.toString(incenseRoutes));
            p.setProperty("ezBuddyCycle", String.valueOf(buddyCycle));
            p.setProperty("ezBuddyBattle", String.valueOf(buddyBattle));
            p.setProperty("ezIncludeMaxMegas", String.valueOf(includeMaxMegas));
            p.setProperty("ezLeaderFast", String.valueOf(leaderFast));
            p.setProperty("ezLeaderBattles", Integer.toString(leaderBattles));
            p.setProperty("ezBuddyTag", buddyTag);
        }
    }

    private static String today() {
        if (!Control.locationKnown()) return "";
        return DailyProgress.localDay(Control.currentLatitude(), Control.currentLongitude(), System.currentTimeMillis());
    }

    public static void start(int mask) { start(mask, Control.incenseBirdAuto(), passMeters(), includeMaxMegas(), buddyBattle(), leaderFast(), leaderBattles(), incenseHeading(), incenseRoutes()); }
    static void startOrdered(int mask, Step[] order) {
        if (MultiAccount.running())
            throw new IllegalStateException("Custom order is for a single account.");
        if (order == null) throw new IllegalArgumentException("Choose a task order.");
        Step[] copy = order.clone();
        int seen = 0;
        for (Step step : copy) {
            if (step == null || (seen & step.bit()) != 0 || (seen & Step.INCENSE.bit()) != 0)
                throw new IllegalArgumentException("Choose each daily once and leave Incense last.");
            seen |= step.bit();
        }
        if (seen != mask) throw new IllegalArgumentException("Check the selected dailies.");
        start(mask, incenseHeading(), true, Control.incenseBirdAuto(), passMeters(), includeMaxMegas(),
            buddyBattle(), leaderFast(), leaderBattles(), incenseRoutes(), copy);
    }
    static void start(int mask, boolean birds, int meters, boolean maxMegas, boolean battle, boolean fastLeader, int battles, int heading, boolean routes) {
        start(mask, heading, true, birds, meters, maxMegas, battle, fastLeader, battles, routes, ORDER);
    }
    /** Run only the incense step, preserving the EZ Button Dailies checklist. */
    public static void startIncense() {
        if (MultiAccount.running()) throw new IllegalStateException("Stop the current automation first.");
        start(Step.INCENSE.bit(), incenseHeading(), false, Control.incenseBirdAuto(), 0, false, false, false, 1, incenseRoutes(), ORDER);
    }
    private static void start(int mask, int heading, boolean remember, boolean birds, int meters, boolean maxMegas, boolean battle, boolean fastLeader, int battles, boolean routes, Step[] order) {
        if ((mask & ALL) == 0) throw new IllegalArgumentException("Choose at least one daily.");
        if (!Control.automationReady()) throw new IllegalStateException("Wait for the game and location to be ready.");
        if (MultiAccount.blocks(MultiAccount.Kind.DAILIES) || AutoRaid.running() || AutoRocket.running() || AutoMax.running() || AutoGym.running() || StampRally.running() || OneShotAutomation.enabled()
            || GiftBatchSettings.running()||Friends.running()||Trade.running() || BatchEvolutionSettings.enabled() || ShundoSniper.active() || GymAutomationSettings.running())
            throw new IllegalStateException("Stop the current automation first.");
        synchronized (LOCK) {
            if (running) return;
            if (remember) steps = mask & ALL;
            autoBird = birds;
            runMaxMegas = maxMegas;
            runBuddyBattle = battle;
            runLeaderFast = fastLeader;
            runLeaderBattles = battles;
            leaderCompleted = 0;
            firstTrainingResult = "";
            runPassMeters = meters;
            runHeading = heading;
            runRoutes = routes;
            standaloneIncense = !remember;
            runOrder = order; taskCount = Integer.bitCount(mask & ALL);
            queue = mask & ALL; current = -1; started = false; token++; running = true; giftRetried = false;
            // Only steps already done today ticked: the user wants them again, so run them anyway.
            int done = progress.mask(AccountProfiles.currentId(), today());
            again = (queue & done) == queue;
            clearResults();
            message = "Starting";
        }
        Control.saveSettings();
        Control.event("ez-dailies-session", "Started");
    }

    public static void stop() {
        Step step;
        synchronized (LOCK) {
            if (!running) return;
            step = current >= 0 ? Step.values()[current] : null;
            passWalk.clear(Control.engine);
            statusDay = today();
            if (step != null) record(step, withBattleCount(step, "Stopped"), statusDay);
            running = false; current = -1; token++; message = "Stopped";
        }
        // Outside LOCK: these take their own locks.
        if (step == Step.GIFTS) GiftBatchSettings.stop();
        if (step == Step.INCENSE && OneShotAutomation.incenseRunning()) OneShotAutomation.stopIncense();
        if (step == Step.ROUTE) { Control.setGameRoutesPlanning(false); if (Control.gameRoutesRunning()) Control.stopGameRoutes(); }
    }

    public static void reset() { synchronized (LOCK) { passWalk.clear(Control.engine); running = false; current = -1; token++; message = "Not running"; } }
    /** A different game account is coming (after a restart): its done record is kept by account id. */
    public static void accountChanged() { synchronized (LOCK) { clearResults(); message = "Not running"; } }

    public static boolean canResetProgress() {
        synchronized (LOCK) { return !running && !MultiAccount.running() && !today().isEmpty(); }
    }
    public static void resetProgress() {
        synchronized (LOCK) {
            if (running || MultiAccount.running()) return;
            String day = today();
            if (day.isEmpty()) return;
            progress.reset(AccountProfiles.currentId(), day);
            clearResults();
            statusDay = day;
            message = "Today's record cleared";
        }
        Control.saveSettings();
        Control.event("ez-dailies-session", "Local daily record cleared for today");
    }

    /** The slot-12 command while a native step runs, else null. */
    public static String config() {
        synchronized (LOCK) {
            if (!running || current < 0 || !started) return null;
            Step s = Step.values()[current];
            if (s == Step.RAID && passWalk.pending()) return null;
            if (s.nativeStep == 0 || (s == Step.INCENSE && incenseUntil > 0)) return null;
            boolean cycle = s == Step.BUDDY && buddyCycle;
            int options = s == Step.BUDDY ? BUDDY_OPTIONS | (cycle ? BUDDY_CYCLE : 0) | (runBuddyBattle ? BUDDY_BATTLE : 0) : 0;
            if (s == Step.MEGA && runMaxMegas) options = MEGA_INCLUDE_MAX;
            if (s == Step.LEADER && runLeaderFast) options = LEADER_FAST;
            return "D1|" + token + "|" + s.nativeStep + "|" + options + "|"
                + String.format(Locale.US, "%.6f", Control.currentLatitude()) + "|" + String.format(Locale.US, "%.6f", Control.currentLongitude())
                + (cycle ? "|" + buddyTag : "");
        }
    }

    /** Native step results: {token, step, phase running|done|skipped|error|stopped|info, message}. */
    public static void publish(String detail) {
        try {
            JSONObject event = new JSONObject(detail);
            long received = Long.parseLong(event.getString("token"));
            String phase = event.optString("phase", "");
            if (event.has("detail")) return;  // diagnostics only go to the log
            synchronized (LOCK) {
                if (!running || !started || received != token || current < 0) return;
                Step s = Step.values()[current];
                if (event.optInt("step") != s.nativeStep || (s == Step.RAID && passWalk.pending())
                        || (s == Step.INCENSE && incenseUntil > 0)) return;
                String text = event.optString("message", "");
                if (s == Step.RAID && "skipped".equals(phase) && Boolean.TRUE.equals(event.opt("outOfRange"))
                        && passWalk.offer(runPassMeters, event.optDouble("gymLat", Double.NaN), event.optDouble("gymLon", Double.NaN))) {
                    token++; // Retire the original command. Only arrival can authorize a new one.
                    message = "Free Raid Pass: checking walking distance";
                    return;
                }
                if ("running".equals(phase)) { message = stepLabel(s) + ": " + text; since = SystemClock.elapsedRealtime(); return; }
                if ("done".equals(phase) && s == Step.LEADER) {
                    leaderCompleted++;
                    // Later background results may only say that the daily reward was already claimed.
                    if (runLeaderFast && leaderCompleted == 1) firstTrainingResult = text;
                    if (leaderCompleted < runLeaderBattles) {
                        // Each native command handles one battle. Retire its token before the next tick
                        // so a late result cannot count twice or complete the whole daily.
                        token++;
                        started = false;
                        since = SystemClock.elapsedRealtime();
                        message = withBattleCount(s, s.label);
                        return;
                    }
                    if (!firstTrainingResult.isEmpty()) text = firstTrainingResult;
                }
                if ("done".equals(phase) && s == Step.INCENSE) {
                    // The incense is going; the walk follows ("... · 490 s" left, or "... · 15 min" from older
                    // native code). Its end is fixed now, so a slow start of the walk doesn't move it.
                    int seconds = 15 * 60;
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+) (s|min)$").matcher(text);
                    if (m.find()) seconds = Integer.parseInt(m.group(1)) * ("min".equals(m.group(2)) ? 60 : 1);
                    seconds = Math.max(1, Math.min(3600, seconds));
                    incenseSeconds = seconds; incenseUntil = SystemClock.elapsedRealtime() + seconds * 1000L; incenseWalkStarted = false;
                    message = s.label + ": incense on, walking " + clock(seconds);
                    return;
                }
                if ("done".equals(phase)) finishStep(s, text, true);
                else if ("skipped".equals(phase)) finishStep(s, "Skipped: " + text, false);
                else finishStep(s, ("stopped".equals(phase) ? "Stopped: " : "Error: ") + text, false);
            }
        } catch (Exception invalid) {
            Control.event("ez-dailies-diagnostic", "Invalid controller event: " + invalid.getClass().getSimpleName() + ": " + invalid.getMessage());
        }
    }

    private static String stepLabel(Step s) {
        return s == Step.LEADER && runLeaderBattles > 1
            ? s.label + " " + (leaderCompleted + 1) + "/" + runLeaderBattles : s.label;
    }

    private static String withBattleCount(Step s, String text) {
        return s == Step.LEADER && runLeaderBattles > 1
            ? text + " · " + leaderCompleted + "/" + runLeaderBattles + " battles completed" : text;
    }

    // Holds LOCK.
    private static void finishStep(Step s, String text, boolean done) {
        if (s == Step.RAID) passWalk.clear(Control.engine);
        String day = today();
        record(s, withBattleCount(s, text.isEmpty() ? (done ? "Done" : "Skipped") : text), day);
        if (done) progress.mark(AccountProfiles.currentId(), day, s.bit());
        current = -1; started = false; token++; incenseUntil = 0; incenseWalkStarted = false;
        Control.event("ez-dailies-step", s.label + ": " + results[s.ordinal()]);
    }

    /** Called by the main movement loop: hands out the next step and watches the Java-side ones. */
    public static void tick(boolean manual) {
        Step step; boolean begin;
        synchronized (LOCK) {
            if (!running) return;
            if (current < 0) {
                int next = -1;
                for (Step s : runOrder) if ((queue & s.bit()) != 0) { next = s.ordinal(); break; }
                if (next < 0) {
                    StringBuilder bad = new StringBuilder();
                    for (Step s : runOrder) {
                        String r = results[s.ordinal()];
                        if (r != null && (r.startsWith("Stopped") || r.startsWith("Error") || r.toLowerCase(Locale.US).startsWith("batch stopped")))
                            bad.append(bad.length() == 0 ? "" : ", ").append(s.label);
                    }
                    running = false; statusDay = today(); message = bad.length() == 0 ? "Done" : "Done; didn't finish: " + bad;
                    Control.saveSettings(); Control.event("ez-dailies-session", message); return;
                }
                queue &= ~(1 << next); current = next; started = false; since = SystemClock.elapsedRealtime();
                Step s = Step.values()[next];
                message = stepLabel(s) + ": starting";
                String day = today();
                // A buddy cycle spends the game's daily buddy swaps, so a second run waits for tomorrow too.
                if (!again && (s == Step.GIFTS || s == Step.ROUTE || s == Step.LEADER || (s == Step.BUDDY && buddyCycle)) && progress.isDone(AccountProfiles.currentId(), day, s.bit())) { record(s, "Done earlier today", day); current = -1; return; }
                if ((s == Step.ROUTE || s == Step.INCENSE) && !Control.desiredEnabled()) { record(s, "Skipped: needs Location spoofing", day); current = -1; return; }
                incenseUntil = 0; incenseWalkStarted = false;
                if (s == Step.RAID) passWalk.begin(Control.engine);
            }
            step = Step.values()[current]; begin = !started;
            if (step == Step.INCENSE && incenseUntil > 0) begin = !incenseWalkStarted;
            else if (step.nativeStep != 0 && !(step == Step.RAID && passWalk.pending())) {
                if (step == Step.LEADER && begin && leaderCompleted > 0) {
                    long now = SystemClock.elapsedRealtime();
                    if (now - since < LEADER_GAP_MS) return;
                    // The regular flow can resume an open battle. Wait for the old screens to close
                    // before sending a new command, so their results cannot count as a second battle.
                    if (!runLeaderFast && !Control.automationMapReady()) {
                        message = stepLabel(step) + ": waiting for the map";
                        if (now - since >= LEADER_MAP_WAIT_MS) finishStep(step, "Error: the map did not return", false);
                        return;
                    }
                    since = now;
                    message = stepLabel(step) + ": starting";
                }
                started = true;
                if (SystemClock.elapsedRealtime() - since > (step == Step.LEADER ? LEADER_LIMIT_MS : NATIVE_LIMIT_MS)) finishStep(step, "Error: no answer from the game", false);
                return;
            }
        }
        // Java-side steps run outside LOCK: they call into other automations' locks.
        if (step == Step.GIFTS) tickGifts(begin);
        else if (step == Step.RAID) tickPassWalk(manual);
        else if (step == Step.ROUTE) tickRoute(begin);
        else if (step == Step.INCENSE) tickIncense(begin);
    }

    private static void tickPassWalk(boolean manual) {
        boolean allowed = !manual && Control.motionAllowed() && !Control.gameRoutesRunning();
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            if (!current(Step.RAID) || !passWalk.pending()) return;
            FreePassWalk.State state = passWalk.tick(Control.engine, now, allowed);
            message = "Free Raid Pass: " + passWalk.status;
            if (state == FreePassWalk.State.SKIP) finishStep(Step.RAID, "Skipped: " + passWalk.status, false);
            else if (state == FreePassWalk.State.RETRY) {
                since = now;
                Control.event("ez-dailies-pass", "Reached the gym. Retrying once.");
            }
        }
    }

    /** Both entry points keep the same deadline, even when a Route outlasts the incense. */
    private static void tickIncense(boolean begin) {
        if (begin) {
            long until;
            int heading;
            boolean birds, routes;
            synchronized (LOCK) {
                if (!current(Step.INCENSE)) return;
                until = incenseUntil;
                incenseWalkStarted = true;
                if (runHeading == CURRENT_HEADING) runHeading = CompassHeading.degrees(Control.engine.bearing);
                heading = runHeading;
                birds = autoBird;
                routes = runRoutes;
            }
            try { OneShotAutomation.walkActiveIncense(heading, until, birds, routes); }
            catch (IllegalStateException | IllegalArgumentException refused) {
                synchronized (LOCK) { if (current(Step.INCENSE)) finishStep(Step.INCENSE, "Error: incense on, but the walk did not start: " + refused.getMessage(), false); }
            }
            return;
        }
        boolean walking = OneShotAutomation.incenseRunning();
        String status = OneShotAutomation.incenseStatus();
        boolean done = OneShotAutomation.incenseCompleted();
        synchronized (LOCK) {
            if (!current(Step.INCENSE)) return;
            if (walking) { message = Step.INCENSE.label + ": " + status; return; }
            if (!done && !status.startsWith("Stopped") && !status.startsWith("Error")) status = "Stopped: " + status;
            finishStep(Step.INCENSE, done ? "Walked the incense (" + clock(incenseSeconds) + ")" : status, done);
        }
    }

    private static String clock(int seconds) { return seconds / 60 + ":" + String.format(Locale.US, "%02d", seconds % 60); }
    private static boolean current(Step step) { return running && current == step.ordinal(); }

    private static void tickGifts(boolean begin) {
        if (begin) {
            try { GiftBatchSettings.start(GiftBatchSettings.fullBagDefault(), GiftBatchSettings.pinPostcardsDefault()); }
            catch (IllegalStateException | IllegalArgumentException refused) {
                synchronized (LOCK) { if (current(Step.GIFTS)) finishStep(Step.GIFTS, "Skipped: " + refused.getMessage(), false); }
                return;
            }
            synchronized (LOCK) { if (current(Step.GIFTS)) { started = true; message = Step.GIFTS.label + ": sending and opening"; } }
            return;
        }
        if (GiftBatchSettings.running()) return;
        String result = GiftBatchSettings.status();
        int cut = result.indexOf('\n');
        String line = cut < 0 ? result : result.substring(0, cut);
        // A pass cut off by the game (not by Stop, which ends the session first) gets one more try.
        String low = line.toLowerCase(Locale.US);
        boolean interrupted = low.startsWith("batch stopped") || low.startsWith("stopping");
        synchronized (LOCK) {
            if (!current(Step.GIFTS)) return;
            if (interrupted && !giftRetried) {
                giftRetried = true; started = false; message = Step.GIFTS.label + ": retrying";
                Control.event("ez-dailies-step", Step.GIFTS.label + ": " + line + "; retrying");
                return;
            }
            // A stopped pass isn't done: it must not count as today's gifts, so the next run tries again.
            finishStep(Step.GIFTS, line, !low.contains("error") && !interrupted);
        }
    }

    private static void tickRoute(boolean begin) {
        long now = SystemClock.elapsedRealtime();
        if (begin) {
            Control.setGameRoutesPlanning(true);  // asks the game for the nearby Routes
            synchronized (LOCK) { if (current(Step.ROUTE)) { started = true; walkingRoute = false; since = routeBegan = now; message = Step.ROUTE.label + ": looking for a Route"; } }
            return;
        }
        boolean walking = Control.gameRoutesRunning();
        String routeStatus = Control.gameRoutesStatus();
        boolean mapShown = Control.automationMapReady();
        boolean release = false, tryStart = false, stopRoute = false;
        synchronized (LOCK) {
            if (!current(Step.ROUTE)) return;
            long age = now - since;
            if (!walkingRoute && !walking && !mapShown && now - routeBegan <= ROUTE_MAP_WAIT_MS) {
                // Another screen (a battle still running, a dialog) covers the map. The game does not count
                // Route progress there, so the walk would reach the end without being completable.
                message = Step.ROUTE.label + ": waiting for the map";
                since = now;  // the Route list wait starts once the map is back
                return;
            }
            if (!walkingRoute) {
                if (walking) { walkingRoute = true; since = now; release = true; message = Step.ROUTE.label + ": " + routeStatus; }
                else if (age > ROUTE_LIST_MS) {
                    finishStep(Step.ROUTE, "Skipped: " + (routeStatus == null || routeStatus.isEmpty() ? "no Route nearby" : routeStatus), false);
                    release = true;
                } else tryStart = true;
            } else if (!walking) {
                boolean done = routeStatus != null && routeStatus.startsWith("Done: 1 ");
                finishStep(Step.ROUTE, done ? "Completed a Route" : routeStatus != null && routeStatus.startsWith("Stopped") ? routeStatus : "Stopped: " + routeStatus, done);
            } else if (age > ROUTE_LIMIT_MS) {
                finishStep(Step.ROUTE, "Error: the Route took too long", false);
                release = true; stopRoute = true;
            } else message = Step.ROUTE.label + ": " + routeStatus;
        }
        if (release) Control.setGameRoutesPlanning(false);
        if (stopRoute) Control.stopGameRoutes();
        if (tryStart) { try { Control.startGameRoutes(1); } catch (IllegalArgumentException notReady) { } }
    }
}
