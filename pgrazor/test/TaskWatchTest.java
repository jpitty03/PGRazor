package dev.pgrazor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class TaskWatchTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static final Map<String, String> NONE = Collections.emptyMap();
    private static Map<String, String> tasks(String... pairs) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put(pairs[i], pairs[i + 1]);
        return out;
    }
    private static double[] read(double xp, double caught) { return new double[]{xp, caught, 0, 0, 0, 0, 0, 0}; }
    private static TaskWatch.News tick(TaskWatch w, Map<String, String> running, long now, double[] reading, long at) {
        return w.tick(running, name -> name.equals("Auto-Raid") ? "Finished" : "", now, reading, at);
    }

    public static void main(String[] args) throws Exception {
        long t = 1_000_000;
        TaskWatch w = new TaskWatch();
        tick(w, tasks("Auto-Raid", "Raid 1"), t, read(100, 1), t - 5000);
        check(w.open().isEmpty(), "too short to show");
        tick(w, tasks("Auto-Raid", "Raid 2"), t + 30_000, read(100, 1), t - 5000);
        check(w.open().size() == 1, "shown while it runs");
        TaskWatch.News news = tick(w, NONE, t + 32_000, read(100, 1), t - 5000);
        check(news.ended.isEmpty(), "a short gap is not the end");
        news = tick(w, NONE, t + 34_000, read(100, 1), t - 5000);
        check(news.ended.size() == 1 && news.closed.isEmpty(), "ended, waits for its numbers");
        TaskWatch.Run raid = news.ended.get(0);
        check(raid.status.equals("Finished") && raid.duration() == 30_000, "last word and time without the gap");
        news = tick(w, NONE, t + 50_000, read(600, 3), t + 49_000);
        check(news.closed.size() == 1 && raid.gain[SessionStatsHistory.XP] == 500 && raid.gain[SessionStatsHistory.CAUGHT] == 2, "numbers after the end");
        check(tick(w, NONE, t + 60_000, read(900, 9), t + 59_000).closed.isEmpty() && raid.gain[0] == 500, "told once");

        w = new TaskWatch();
        tick(w, tasks("Trade", "a"), t, null, 0); tick(w, tasks("Trade", "a"), t + 10_000, null, 0);
        news = tick(w, NONE, t + 20_000, null, 0);
        check(news.ended.isEmpty() && w.open().isEmpty(), "a run of 10 s is dropped");

        w = new TaskWatch();
        tick(w, tasks("Trade", "a"), t, read(100, 0), t - 600_000);  // too old to start from
        tick(w, tasks("Trade", "b"), t + 60_000, read(300, 0), t + 60_000);
        tick(w, tasks("Trade", "c"), t + 120_000, read(350, 0), t + 119_000);
        news = tick(w, NONE, t + 125_000, read(350, 0), t + 119_000);
        check(news.ended.get(0).status.equals("c"), "keeps the last status without a result");
        check(news.closed.isEmpty(), "waits");
        news = tick(w, NONE, t + 211_000, read(350, 0), t + 119_000);
        check(news.closed.size() == 1 && news.closed.get(0).gain[0] == 50, "no later reading: closes with what it has");

        w = new TaskWatch();
        tick(w, tasks("Trade", "a"), t, null, 0); tick(w, tasks("Trade", "a"), t + 30_000, null, 0); tick(w, NONE, t + 40_000, null, 0);
        news = tick(w, NONE, t + 45_000, read(100, 0), t + 44_000);
        check(news.closed.size() == 1 && news.closed.get(0).gain == null, "a first reading after the end gives no numbers");

        w = new TaskWatch();
        check(tick(w, tasks("Autopilot", "Item bag full"), t, null, 0).full.isEmpty(), "full: waits");
        check(tick(w, tasks("Autopilot", "Item bag is full"), t + 61_000, null, 0).full.size() == 1, "full for a minute");
        check(tick(w, tasks("Autopilot", "Item bag is full"), t + 200_000, null, 0).full.isEmpty(), "full is told once");
        check(TaskWatch.full("Pokémon storage is full") && !TaskWatch.full("Walking"), "full texts");

        raid.status = "Finished\nSent 3"; raid.gain[SessionStatsHistory.KM] = 1.234;
        List<TaskWatch.Run> back = TaskReport.read(TaskReport.write(Collections.singletonList(raid)));
        check(back.size() == 1 && back.get(0).name.equals("Auto-Raid") && back.get(0).duration() == 30_000 && back.get(0).gain[0] == 500, "saved and read");
        check(TaskReport.gains(back.get(0)).equals("+500 XP · 2 caught · 1.2 km"), TaskReport.gains(back.get(0)));
        check(TaskReport.perHour(raid).isEmpty(), "too short for a rate");
        raid.endedAt = raid.startedAt + 30 * 60_000;
        check(TaskReport.perHour(raid).equals("1,000 XP and 0 dust per hour"), TaskReport.perHour(raid));
        check(TaskReport.line(raid.status).equals("Finished"), "one line");
        raid.gain = null;
        check(TaskReport.read(TaskReport.write(Collections.singletonList(raid))).get(0).gain == null && TaskReport.gains(raid).startsWith("No numbers"), "no numbers stay unknown");
        check(TaskReport.duration(45_000).equals("45 s") && TaskReport.duration(300_000).equals("5 min") && TaskReport.duration(3_900_000).equals("1 h 5 min"), "durations");
        System.out.println("TaskWatch: start, gap, end, readings, short runs, full bag and saved reports pass");
    }
}
