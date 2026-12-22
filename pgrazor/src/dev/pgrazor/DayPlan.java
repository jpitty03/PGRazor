package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/** The rules of the daily plan: its steps, when it is due, and one run through the steps. Pure Java. */
final class DayPlan {
    enum Job {
        DAILIES("EZ dailies"), GIFTS("Gifts"), RAID("Auto-Raid"), ROCKET("Auto Rocket"), MAX("Auto Max"), GYM("Auto Gym"),
        TRAINING("Training battles"),
        TOUR("PokéStop Tour"), AUTOPILOT("Autopilot");
        /** The same names as in {@link RunningTasks}. */
        final String label;
        Job(String label) { this.label = label; }
    }
    static final class Step {
        final Job job; int minutes; String tour;
        Step(Job job, int minutes, String tour) { this.job = job; this.minutes = minutes; this.tour = tour; }
    }
    /** What a run does in the game. */
    interface Game {
        /** Null when it started, else a short text why there is nothing to do. Throws a RuntimeException with a message when it cannot start now. */
        String start(Step step);
        boolean running(Step step);
        void stop(Step step);
        String result(Step step);
    }

    static final int MAX_STEPS = 12, OFF = -1, LATE_MINUTES = 120;
    static final int[] LIMITS = {10, 20, 30, 45, 60, 90, 120, 180, 240};

    final List<Step> steps = new ArrayList<>();
    /** Minutes after midnight, or {@link #OFF}. */
    int startAt = OFF;
    /** The day of the last start by the clock, or of a day that must not start any more. */
    String lastDay = "";

    static DayPlan first() {
        DayPlan p = new DayPlan();
        p.steps.add(new Step(Job.DAILIES, 60, "")); p.steps.add(new Step(Job.GIFTS, 20, "")); p.steps.add(new Step(Job.RAID, 60, ""));
        return p;
    }
    /** Broken parts are left out, so an old or damaged text never stops the app. */
    static DayPlan read(String text) {
        DayPlan p = new DayPlan();
        String[] parts = text.split(";", -1);
        if (parts.length < 3) return first();
        try { int at = Integer.parseInt(parts[0]); if (at >= 0 && at < 1440) p.startAt = at; } catch (NumberFormatException off) { p.startAt = OFF; }
        p.lastDay = parts[1];
        for (int i = 2; i < parts.length && p.steps.size() < MAX_STEPS; i++) {
            String[] s = parts[i].split(",", 3);
            try { if (s.length == 3) p.steps.add(new Step(Job.valueOf(s[0]), Math.max(1, Math.min(240, Integer.parseInt(s[1]))), s[2])); }
            catch (IllegalArgumentException unknown) { /* a step of a newer version */ }
        }
        return p;
    }
    String write() {
        StringBuilder out = new StringBuilder().append(startAt).append(';').append(lastDay).append(';');
        for (int i = 0; i < steps.size(); i++) { Step s = steps.get(i); if (i > 0) out.append(';'); out.append(s.job.name()).append(',').append(s.minutes).append(',').append(s.tour); }
        return out.toString();
    }
    void startAt(int minute, String today, int now) {
        startAt = minute;
        lastDay = minute != OFF && minute <= now ? today : "";  // a time that has passed starts tomorrow
    }
    boolean due(String today, int now) {
        return startAt != OFF && !steps.isEmpty() && !today.equals(lastDay) && now >= startAt && now - startAt < LATE_MINUTES;
    }
    static String clock(int minute) { return String.format(java.util.Locale.US, "%02d:%02d", minute / 60, minute % 60); }

    /** One run through the steps; {@link #tick} about once a second. */
    static final class Run {
        static final long RETRY_MS = 3000, STOP_MS = 15 * 60_000;
        /** Shorter in the preview app's tests. */
        static long startMs = 30_000, graceMs = 5000, pauseMs = 5000;
        private enum Phase { START, RUN, STOP, PAUSE }
        final List<Step> steps = new ArrayList<>();
        /** One line for each finished step. */
        final List<String> results = new ArrayList<>();
        private Phase phase = Phase.START;
        private long since, triedAt, goneAt;
        private boolean begun, over;
        private String end = "";

        Run(List<Step> plan) { for (Step s : plan) steps.add(new Step(s.job, s.minutes, s.tour)); }

        boolean over() { return over; }
        String end() { return end; }
        int index() { return results.size(); }
        Step step() { return over || results.size() >= steps.size() ? null : steps.get(results.size()); }

        void tick(long now, Game game) {
            if (over) return;
            if (phase == Phase.PAUSE) { if (now - since < pauseMs) return; phase = Phase.START; begun = false; }
            Step step = step();
            if (step == null) { finish("Done"); return; }
            if (phase == Phase.START) {
                if (!begun) { begun = true; since = now; } else if (now - triedAt < RETRY_MS) return;
                triedAt = now;
                String nothing;
                try { nothing = game.start(step); }
                catch (RuntimeException refused) {
                    if (now - since >= startMs) next(now, "Not started: " + refused.getMessage());
                    return;
                }
                if (nothing != null) { next(now, nothing); return; }
                phase = Phase.RUN; since = now; goneAt = 0; return;
            }
            boolean running = game.running(step);
            if (running) goneAt = 0; else if (goneAt == 0) goneAt = now;
            boolean ended = !running && now - goneAt >= graceMs;
            if (phase == Phase.RUN) {
                if (ended) next(now, said(game, step, "Ended"));
                else if (running && now - since >= step.minutes * 60_000L) { phase = Phase.STOP; since = now; game.stop(step); }
            } else if (ended) next(now, "Time limit reached");
            else if (now - since >= STOP_MS) finish("Stopped: " + step.job.label + " did not end");
        }
        void stop(Game game, String why) {
            if (over) return;
            Step step = step();
            if (step != null && (phase == Phase.RUN || phase == Phase.STOP) && game != null) game.stop(step);
            finish(why);
        }
        private static String said(Game game, Step step, String otherwise) { String s = game.result(step); return s == null || s.isEmpty() ? otherwise : s; }
        private void next(long now, String result) {
            results.add(result);
            if (results.size() == steps.size()) { finish("Done"); return; }
            phase = Phase.PAUSE; since = now;
        }
        private void finish(String text) { over = true; end = text; }

        String status(long now) {
            if (over) return end + ": " + results.size() + " of " + steps.size() + (steps.size() == 1 ? " step" : " steps");
            Step step = step();
            if (step == null) return "Starting";
            String at = "Step " + (index() + 1) + " of " + steps.size() + ": " + step.job.label;
            if (phase == Phase.RUN) return at + ", " + Math.max(1, (step.minutes * 60_000L - (now - since) + 59_999) / 60_000) + " min left";
            return at + (phase == Phase.STOP ? ", stopping" : ", starting");
        }
    }
}
