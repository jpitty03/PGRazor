package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The words and the saved form of finished runs ({@link TaskWatch.Run}). No Android framework calls. */
final class TaskReport {
    private TaskReport() {}
    static final int MAX = 50;
    static final String LOST = "The game closed while this ran";
    private static final String[] KEYS = {"xp", "caught", "seen", "stops", "km", "hatched", "dust"};

    static String write(List<TaskWatch.Run> runs) throws JSONException {
        JSONArray out = new JSONArray();
        for (TaskWatch.Run r : runs) {
            JSONObject o = new JSONObject().put("name", r.name).put("from", r.startedAt).put("to", r.endedAt).put("status", r.status);
            if (r.gain != null) for (int i = 0; i < KEYS.length && i < r.gain.length; i++) o.put(KEYS[i], Math.round(r.gain[i] * 100) / 100.0);
            out.put(o);
        }
        return out.toString();
    }
    static List<TaskWatch.Run> read(String text) throws JSONException {
        List<TaskWatch.Run> out = new ArrayList<>();
        JSONArray all = new JSONArray(text);
        for (int i = 0; i < all.length() && out.size() < MAX; i++) {
            JSONObject o = all.getJSONObject(i);
            TaskWatch.Run r = new TaskWatch.Run(o.getString("name"), o.getLong("from"));
            r.endedAt = o.getLong("to"); r.status = o.getString("status");
            if (o.has(KEYS[0])) { r.gain = new double[KEYS.length]; for (int k = 0; k < KEYS.length; k++) r.gain[k] = o.optDouble(KEYS[k], 0); }
            out.add(r);
        }
        return out;
    }

    static String duration(long ms) {
        long minutes = ms / 60_000;
        if (minutes < 1) return ms / 1000 + " s";
        return minutes < 60 ? minutes + " min" : minutes / 60 + " h " + minutes % 60 + " min";
    }
    /** "+12,300 XP · 5 caught · 8 stops", or why there are no numbers. */
    static String gains(TaskWatch.Run r) {
        if (r.gain == null) return "No numbers: the game sent none in this time";
        StringBuilder out = new StringBuilder(String.format(Locale.US, "+%,d XP", (long) value(r, SessionStatsHistory.XP)));
        add(out, value(r, SessionStatsHistory.DUST), "dust"); add(out, value(r, SessionStatsHistory.CAUGHT), "caught");
        add(out, value(r, SessionStatsHistory.STOPS), "stops"); add(out, value(r, SessionStatsHistory.HATCHED), "hatched");
        double km = value(r, SessionStatsHistory.KM);
        if (km >= .1) out.append(String.format(Locale.US, " · %.1f km", km));
        return out.toString();
    }
    private static double value(TaskWatch.Run r, int i) { return i < r.gain.length ? r.gain[i] : 0; }
    private static void add(StringBuilder out, double value, String word) {
        if (value >= 1) out.append(String.format(Locale.US, " · %,d %s", (long) value, word));
    }
    /** XP and dust for each hour, once a run is long enough for that to mean something. */
    static String perHour(TaskWatch.Run r) {
        if (r.gain == null || r.duration() < 10 * 60_000) return "";
        double hours = r.duration() / 3600_000.0;
        return String.format(Locale.US, "%,d XP and %,d dust per hour", Math.round(value(r, SessionStatsHistory.XP) / hours), Math.round(value(r, SessionStatsHistory.DUST) / hours));
    }
    /** The first line of a status, short enough for a row or a notification. */
    static String line(String status) {
        int end = status.indexOf('\n');
        return end < 0 ? status : status.substring(0, end);
    }
}
