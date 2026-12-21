package dev.pgrazor;

import java.util.HashMap;
import java.util.Map;

/** Path data for the app icons (rails, dock, settings and dialogs) (24x24, stroke only). Pure Java so tests can parse every icon. */
final class RailIconPaths {
    private RailIconPaths() {}

    private static String circle(float r) {
        String d = fmt(2 * r);
        return "M12 12m-" + fmt(r) + " 0a" + fmt(r) + " " + fmt(r) + " 0 1 0 " + d + " 0a" + fmt(r) + " " + fmt(r) + " 0 1 0-" + d + " 0";
    }
    private static String fmt(float v) { return v == (int) v ? String.valueOf((int) v) : String.valueOf(v); }

    static final Map<String, String[]> PATHS = new HashMap<>();
    static {
        PATHS.put("lock", new String[]{"M6 11h12v9H6z", "M8.5 11V8a3.5 3.5 0 0 1 7 0v3"});
        PATHS.put("ball", new String[]{circle(8), "M4 12h5", "M15 12h5", circle(3)});
        PATHS.put("pin", new String[]{"M12 21s-6-6.3-6-11a6 6 0 0 1 12 0c0 4.7-6 11-6 11z", "M12 10m-2 0a2 2 0 1 0 4 0a2 2 0 1 0-4 0"});
        PATHS.put("gauge", new String[]{"M4 17a8 8 0 1 1 16 0", "M12 17l4-5", "M7 17h.01"});
        PATHS.put("star", new String[]{"M12 4l2.5 5 5.5.8-4 3.9.9 5.5L12 16.6l-4.9 2.6.9-5.5-4-3.9 5.5-.8z"});
        PATHS.put("walk", new String[]{"M13 4.5m-1.5 0a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0", "M9 21l2.5-6.5 3 3V21", "M7.5 12.5L10 8l4 1 2.5 3.5"});
        PATHS.put("spin", new String[]{"M20 12a8 8 0 0 1-14.2 5", "M4 12a8 8 0 0 1 14.2-5", "M18.5 3v4h-4", "M5.5 21v-4h4"});
        PATHS.put("size", new String[]{"M14 4h6v6", "M10 20H4v-6", "M20 4l-7 7", "M4 20l7-7"});
        PATHS.put("sword", new String[]{"M4 4h3l10 10", "M4 4v3l10 10", "M13 18l5-5", "M16 16l4 4", "M20 4h-3l-4 4", "M20 4v3l-4 4", "M7.5 12.5L6 14", "M6 13l5 5", "M8 16l-4 4"});
        PATHS.put("eyeoff", new String[]{"M3 3l18 18", "M10.6 6.1c.5-.1.9-.1 1.4-.1 4.5 0 7.5 3.5 9 6-.6 1-1.4 2.1-2.4 3", "M6.6 7.6C4.9 8.8 3.8 10.5 3 12c1.5 2.5 4.5 6 9 6 1.6 0 3-.4 4.2-1.1"});
        PATHS.put("raid", new String[]{"M12 3.5l7.5 4.2v8.6L12 20.5l-7.5-4.2V7.7z", "M12 8.5l1.2 2.4 2.6.4-1.9 1.8.5 2.6L12 14.5l-2.4 1.2.5-2.6-1.9-1.8 2.6-.4z"});
        PATHS.put("flag", new String[]{"M5 21V4", "M5 4h12l-2.5 4L17 12H5"});
        PATHS.put("max", new String[]{"M6.5 20L12 4l5.5 16", "M8.7 14h6.6"});
        PATHS.put("shield", new String[]{"M12 3l7 3v6c0 4.5-3 7.5-7 9-4-1.5-7-4.5-7-9V6z", "M9 12l2 2 4-4"});
        PATHS.put("sparkle", new String[]{"M11 3l1.8 5.2L18 10l-5.2 1.8L11 17l-1.8-5.2L4 10l5.2-1.8z", "M18.5 15.5l.7 1.8 1.8.7-1.8.7-.7 1.8-.7-1.8-1.8-.7 1.8-.7z"});
        PATHS.put("check", new String[]{"M5 12.5l4.5 4.5L19 7.5"});
        PATHS.put("paste", new String[]{"M9 3.5h6v3H9z", "M6.5 5H5v15.5h14V5h-1.5", "M12 10v7", "M9 14l3 3 3-3"});
        PATHS.put("map", new String[]{"M9 4.5L3.5 6.5v13l5.5-2 6 2 5.5-2v-13l-5.5 2z", "M9 4.5v13", "M15 6.5v13"});
        PATHS.put("fire", new String[]{"M12 21c-3.6 0-6-2.6-6-6 0-3.4 2.8-5.4 3-9 2 1.2 6 4 6 8 .8-.8 1.4-1.8 1.5-3 1.2 1.3 1.5 2.8 1.5 4 0 3.4-2.4 6-6 6z"});
        PATHS.put("route", new String[]{"M6 19m-2 0a2 2 0 1 0 4 0a2 2 0 1 0-4 0", "M18 6m-2 0a2 2 0 1 0 4 0a2 2 0 1 0-4 0", "M8 19h7.5a3.5 3.5 0 0 0 0-7h-7a3.5 3.5 0 0 1 0-7H16"});
        PATHS.put("clock", new String[]{circle(8), "M12 8v4l2.5 2"});
        PATHS.put("target", new String[]{circle(8), circle(4), "M12 12h.01"});
        PATHS.put("heart", new String[]{"M12 20s-7-4.5-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.5-7 10-7 10z"});
        PATHS.put("grid", new String[]{"M4 4h7v7H4z", "M13 4h7v7h-7z", "M4 13h7v7H4z", "M13 13h7v7h-7z"});
        PATHS.put("sliders", new String[]{"M4 7h9", "M17 7h3", "M4 17h3", "M11 17h9", "M15 5v4", "M9 15v4"});
        PATHS.put("bolt", new String[]{"M13 3L5 14h6l-1 7 8-11h-6z"});
        PATHS.put("play", new String[]{"M8 5l11 7-11 7z"});
        PATHS.put("stop", new String[]{"M7 7h10v10H7z"});
        PATHS.put("radar", new String[]{circle(8), circle(4), "M12 12l5.5-5.5"});
        PATHS.put("trash", new String[]{"M4.5 7h15", "M9.5 7V4.5h5V7", "M6.5 7l1 13h9l1-13"});
        PATHS.put("chev", new String[]{"M9.5 6l6 6-6 6"});
        PATHS.put("back", new String[]{"M14.5 6l-6 6 6 6"});
        PATHS.put("battery", new String[]{"M3.5 8h15v8h-15z", "M21 11v2", "M6.5 11v2", "M9.5 11v2"});
        PATHS.put("berry", new String[]{"M12 14m-6 0a6 6 0 1 0 12 0a6 6 0 1 0-12 0", "M12 8c0-2 1-3.8 3.5-5"});
        PATHS.put("box", new String[]{"M3.5 7.5h17v3h-17z", "M5 10.5h14V20H5z", "M10 14h4"});
        PATHS.put("bell", new String[]{"M4.5 17.5L6 15.5V11a6 6 0 0 1 12 0v4.5l1.5 2z", "M10 20.5h4"});
        PATHS.put("bug", new String[]{"M8 8.5a4 4 0 0 1 8 0V15a4 4 0 0 1-8 0z", "M4 12h4", "M16 12h4", "M5 18l3-2", "M19 18l-3-2", "M9 4.5L7.5 3", "M15 4.5L16.5 3"});
        PATHS.put("calendar", new String[]{"M4 6h16v14H4z", "M4 10h16", "M8 3.5V7", "M16 3.5V7"});
        PATHS.put("clipboard", new String[]{"M9 3.5h6v3H9z", "M6.5 5H5v15.5h14V5h-1.5", "M8.5 12h7", "M8.5 16h4.5"});
        PATHS.put("close", new String[]{"M6.5 6.5l11 11", "M17.5 6.5l-11 11"});
        PATHS.put("cloud", new String[]{"M7 18.5a4.5 4.5 0 0 1-.5-9A6 6 0 0 1 18 10a4.3 4.3 0 0 1-.5 8.5z"});
        PATHS.put("curve", new String[]{"M5 19C5 10.5 10.5 5 19 5", "M15.5 3.5L19 5l-1.5 3.5"});
        PATHS.put("egg", new String[]{"M12 3c3.5 0 6.5 6 6.5 10.5a6.5 6.5 0 0 1-13 0C5.5 9 8.5 3 12 3z"});
        PATHS.put("evolve", new String[]{"M12 20V6", "M6.5 11.5L12 6l5.5 5.5", "M6 20h12"});
        PATHS.put("game", new String[]{"M7 9h10a4 4 0 0 1 0 8c-1.5 0-2.3-1-3-2h-4c-.7 1-1.5 2-3 2a4 4 0 0 1 0-8z", "M8 11.5v3", "M6.5 13h3", "M16 12.5h.01"});
        PATHS.put("gift", new String[]{"M4 11h16v9H4z", "M3 7.5h18V11H3z", "M12 7.5V20", "M12 7.5C10.5 4.5 7 4.3 7 6s3 1.5 5 1.5 5 .2 5-1.5-3.5-1.5-5 1.5"});
        PATHS.put("hash", new String[]{"M5 9h14", "M5 15h14", "M10.5 4L8.5 20", "M15.5 4l-2 16"});
        PATHS.put("moon", new String[]{"M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z"});
        PATHS.put("more", new String[]{"M5.5 12h.01", "M12 12h.01", "M18.5 12h.01"});
        PATHS.put("pause", new String[]{"M8.5 5.5v13", "M15.5 5.5v13"});
        PATHS.put("save", new String[]{"M7 4h10v16l-5-3.5L7 20z"});
        PATHS.put("search", new String[]{"M11 11m-6 0a6 6 0 1 0 12 0a6 6 0 1 0-12 0", "M20 20l-4.5-4.5"});
        PATHS.put("user", new String[]{"M12 8m-4 0a4 4 0 1 0 8 0a4 4 0 1 0-8 0", "M5 20a7 7 0 0 1 14 0"});
        PATHS.put("users", new String[]{"M9 9m-3 0a3 3 0 1 0 6 0a3 3 0 1 0-6 0", "M3 19.5a6 6 0 0 1 12 0", "M16 6a3 3 0 0 1 0 6", "M18 14.5a6 6 0 0 1 3 5"});
    }
}
