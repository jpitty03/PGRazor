package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * "Daily plan": runs automation tasks one after another, each with its own saved settings and a time limit,
 * on Start or once a day at a set time while the game is open. {@link DayPlan} has the rules. All on the main thread.
 */
final class DayPlanner {
    private DayPlanner() {}
    private static final String STORE = "pgrazor-day-plan", KEY = "plan";
    private static final long TICK_MS = 1000;
    private static DayPlan plan;
    private static String account = "";
    private static DayPlan.Run run;
    private static Context app;
    private static long tickedAt;
    private static volatile boolean leave;
    /** The preview app's stand-in for the tasks. */
    static DayPlan.Game preview;

    static DayPlan plan(Context context) {
        String now = String.valueOf(AccountProfiles.currentId());
        if (plan == null || !now.equals(account)) { account = now; plan = DayPlan.read(store(context).getString(KEY, "")); }
        return plan;
    }
    static void save(Context context) { store(context).edit().putString(KEY, plan(context).write()).apply(); }
    private static SharedPreferences store(Context context) { return AccountProfiles.preferences(context.getApplicationContext(), STORE); }

    static boolean running() { return run != null && !run.over(); }
    /** The current or last run, or null. */
    static DayPlan.Run run() { return run; }
    static String status() { return run == null ? "" : run.status(SystemClock.elapsedRealtime()); }

    static void start(Context context) {
        if (running()) return;
        if (plan(context).steps.isEmpty()) throw new IllegalStateException("Add a step first.");
        if (busy()) throw new IllegalStateException("Stop the current automation first.");
        app = context.getApplicationContext(); leave = false;
        run = new DayPlan.Run(plan(context).steps);
        Control.event("day-plan", "Started, " + run.steps.size() + " steps");
    }
    static void stop() { if (running()) { run.stop(game(), "Stopped"); Control.event("day-plan", run.end()); } }
    /** The game leaves the screen, or the account changes: all tasks end then. From any thread. */
    static void reset() { leave = true; }

    private static boolean busy() { return preview == null && (MultiAccount.running() || MultiAccount.otherRunning(null)); }
    static String today() { return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()); }
    static int minute() { Calendar c = Calendar.getInstance(); return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE); }

    /** From each overlay refresh. */
    static void tick(Activity activity) {
        long now = SystemClock.elapsedRealtime();
        if (tickedAt != 0 && now - tickedAt < TICK_MS) return;
        tickedAt = now;
        if (leave) { leave = false; if (running()) { run.stop(null, "Stopped: the game was not on the screen"); Control.event("day-plan", run.end()); } }
        if (running()) {
            int before = run.results.size();
            run.tick(now, game());
            for (int i = before; i < run.results.size(); i++) Control.event("day-plan", run.steps.get(i).job.label + ": " + run.results.get(i));
            return;
        }
        DayPlan p = plan(activity);
        if (!p.due(today(), minute()) || busy() || preview == null && !Control.automationReady()) return;
        p.lastDay = today(); save(activity);
        start(activity);
    }

    private static DayPlan.Game game() { return preview != null ? preview : GAME; }
    private static final DayPlan.Game GAME = new DayPlan.Game() {
        public String start(DayPlan.Step step) {
            switch (step.job) {
                case DAILIES: {
                    if (EzDailies.steps() == 0) throw new IllegalStateException("Choose dailies in EZ Button Dailies.");
                    if (EzDailies.leftToday() == 0) return "Already done today";
                    EzDailies.start(EzDailies.steps()); return null;
                }
                case GIFTS: GiftBatchSettings.start(GiftBatchSettings.fullBagDefault(), GiftBatchSettings.pinPostcardsDefault()); return null;
                case RAID: AutoRaid.start(AutoRaid.preferences()); return null;
                case ROCKET: AutoRocket.start(AutoRocket.preferences()); return null;
                case MAX: AutoMax.start(AutoMax.preferences()); return null;
                case GYM: AutoGym.start(AutoGym.preferences()); return null;
                case TRAINING: EzDailies.startTraining(); return null;
                case TOUR: {
                    if (step.tour.isEmpty()) throw new IllegalStateException("Choose a tour for this step.");
                    StampRally.start(app, step.tour, StampRallyStore.get(app).walk()); return null;
                }
                default:
                    if (!Control.automationReady()) throw new IllegalStateException("Wait for the game and location to be ready.");
                    Control.setVgpEnabled(true);
                    if (!Control.vgpEnabled()) throw new IllegalStateException(Control.vgpStatus());
                    return null;
            }
        }
        public boolean running(DayPlan.Step step) {
            switch (step.job) {
                case DAILIES: return EzDailies.running();
                case GIFTS: return GiftBatchSettings.running();
                case RAID: return AutoRaid.running();
                case ROCKET: return AutoRocket.running();
                case MAX: return AutoMax.running();
                case GYM: return AutoGym.running();
                case TRAINING: return EzDailies.training();
                case TOUR: return StampRally.running();
                default: return Control.vgpEnabled();
            }
        }
        public void stop(DayPlan.Step step) {
            switch (step.job) {
                case DAILIES: EzDailies.stop(); break;
                case GIFTS: GiftBatchSettings.stop(); break;
                case RAID: AutoRaid.stop(); break;
                case ROCKET: AutoRocket.stop(); break;
                case MAX: AutoMax.stop(); break;
                case GYM: AutoGym.stop(); break;
                case TRAINING: EzDailies.stop(); break;
                case TOUR: StampRally.stop(); break;
                default: Control.setVgpEnabled(false);
            }
        }
        public String result(DayPlan.Step step) { return RunningTasks.result(step.job.label); }
    };
}
