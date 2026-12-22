package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

public final class DayPlanTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    /** Tasks that end at a set time, refuse, or have nothing to do. */
    static final class Fake implements DayPlan.Game {
        long now, until; DayPlan.Step on; String refuse; int refuseTimes; String nothing; boolean ignoresStop; long length = 10_000;
        final List<String> log = new ArrayList<>();
        public String start(DayPlan.Step s) {
            log.add("start " + s.job);
            if (refuseTimes > 0) { refuseTimes--; throw new IllegalStateException(refuse); }
            if (nothing != null) return nothing;
            on = s; until = now + length; return null;
        }
        public boolean running(DayPlan.Step s) { return on == s && now < until; }
        public void stop(DayPlan.Step s) { log.add("stop " + s.job); if (!ignoresStop) until = now + 2000; }
        public String result(DayPlan.Step s) { return "did " + s.job; }
        long run(DayPlan.Run r, long limit) { long from = now; while (!r.over() && now - from < limit) { r.tick(now, this); now += 1000; } return now - from; }
    }
    static DayPlan.Run run(DayPlan.Job... jobs) {
        List<DayPlan.Step> steps = new ArrayList<>();
        for (DayPlan.Job j : jobs) steps.add(new DayPlan.Step(j, 1, ""));
        return new DayPlan.Run(steps);
    }

    public static void main(String[] args) {
        // In order, one after the other.
        Fake g = new Fake(); g.now = 1000; DayPlan.Run r = run(DayPlan.Job.DAILIES, DayPlan.Job.RAID);
        g.run(r, 600_000);
        check(r.over() && r.end().equals("Done") && r.results.toString().equals("[did DAILIES, did RAID]"), r.results.toString());
        check(g.log.toString().equals("[start DAILIES, start RAID]"), g.log.toString());
        check(r.status(g.now).equals("Done: 2 of 2 steps"), r.status(g.now));

        // Time limit: the task is asked once to stop, and the next step waits until it ended.
        g = new Fake(); g.now = 1000; g.length = 1_000_000; r = run(DayPlan.Job.RAID, DayPlan.Job.GIFTS);
        while (r.index() == 0) { r.tick(g.now, g); check(g.now < 90_000, "limit"); g.now += 1000; }
        check(g.log.toString().equals("[start RAID, stop RAID]") && r.results.get(0).equals("Time limit reached"), g.log + " " + r.results);
        check(g.now >= 61_000, "not before the limit: " + g.now);

        // A task that never ends must not get a second task beside it.
        g = new Fake(); g.now = 1000; g.length = Long.MAX_VALUE / 2; g.ignoresStop = true; r = run(DayPlan.Job.RAID, DayPlan.Job.GIFTS);
        g.run(r, 60 * 60_000);
        check(r.over() && r.end().contains("Auto-Raid did not end") && !g.log.contains("start GIFTS"), r.end() + g.log);

        // A refusal is tried again for a while, then the plan goes on.
        g = new Fake(); g.now = 1000; g.refuse = "Wait"; g.refuseTimes = 3; r = run(DayPlan.Job.GYM);
        g.run(r, 600_000); check(r.results.get(0).equals("did GYM") && g.log.size() == 4, g.log.toString());
        g = new Fake(); g.now = 1000; g.refuse = "No pass"; g.refuseTimes = 999; r = run(DayPlan.Job.RAID, DayPlan.Job.GIFTS);
        while (r.index() == 0) { r.tick(g.now, g); g.now += 1000; }
        check(r.results.get(0).equals("Not started: No pass") && g.now >= 31_000 && g.log.size() <= 12, r.results + " " + g.log.size());

        // Nothing to do is no error and takes no time.
        g = new Fake(); g.now = 1000; g.nothing = "Already done today"; r = run(DayPlan.Job.DAILIES);
        check(g.run(r, 60_000) == 1000 && r.results.get(0).equals("Already done today"), r.results.toString());

        // Stop ends the running task too; before a start there is nothing to stop.
        g = new Fake(); g.now = 1000; r = run(DayPlan.Job.MAX, DayPlan.Job.GIFTS);
        for (int i = 0; i < 5; i++) { r.tick(g.now, g); g.now += 1000; }
        check(r.status(g.now).equals("Step 1 of 2: Auto Max, 1 min left"), r.status(g.now));
        r.stop(g, "Stopped"); r.tick(g.now, g);
        check(r.over() && g.log.toString().equals("[start MAX, stop MAX]") && r.status(g.now).equals("Stopped: 0 of 2 steps"), g.log + r.status(g.now));
        g = new Fake(); r = run(DayPlan.Job.MAX); r.stop(g, "Stopped"); check(g.log.isEmpty(), "nothing to stop");

        // The clock: once a day, up to 2 hours late, and a time that has passed starts tomorrow.
        DayPlan p = DayPlan.first(); check(!p.due("d1", 600), "off");
        p.startAt(540, "d1", 500); check(!p.due("d1", 539) && p.due("d1", 540) && p.due("d1", 659) && !p.due("d1", 660), "window");
        p.lastDay = "d1"; check(!p.due("d1", 541) && p.due("d2", 541), "once a day");
        p.startAt(540, "d1", 545); check(!p.due("d1", 545) && p.due("d2", 540), "passed today");
        p.steps.clear(); check(!p.due("d2", 540), "no steps");

        // Saved text, also a damaged one.
        p = DayPlan.first(); p.startAt(0, "2026-01-01", 5); p.steps.add(new DayPlan.Step(DayPlan.Job.TOUR, 90, "a-b"));
        DayPlan q = DayPlan.read(p.write());
        check(q.write().equals(p.write()) && q.startAt == 0 && q.steps.get(3).tour.equals("a-b"), q.write());
        check(DayPlan.read("").steps.size() == 3 && DayPlan.read("").startAt == DayPlan.OFF, "first");
        q = DayPlan.read("9999;;NEWER,5,;RAID,x,;RAID,9999,"); check(q.startAt == DayPlan.OFF && q.steps.size() == 1 && q.steps.get(0).minutes == 240, q.write());
        p.steps.clear(); check(DayPlan.read(p.write()).steps.isEmpty(), "an empty plan stays empty: " + p.write());
        check(DayPlan.clock(65).equals("01:05"), "clock");
        System.out.println("DayPlan tests passed");
    }
}
