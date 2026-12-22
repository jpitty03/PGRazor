package dev.pgrazor;

import java.util.Properties;

/**
 * The game's bright screens (bag, storage, profile, shop) at night. "Dim game menus" is a dark layer over them,
 * under all PGRazor buttons; {@link Pad} owns the view. "Dark game menus" redraws their light backgrounds dark
 * (native/dark_menu.h). The map and the catch screen stay as they are. Pure rules.
 */
final class GameDim {
    private GameDim() {}
    static final int MAX = 70, STEP = 10;
    /** A cover shorter than this is a flicker of the map, not a menu. */
    static final long SETTLE_MS = 200;
    private static volatile int percent;
    private static long since;
    private static volatile boolean dark, darkNow;

    static boolean dark() { return dark; }
    static void setDark(boolean on) { if (dark == on) return; dark = on; Control.saveSettings(); }
    /** Tells the game's drawing step on each refresh whether a game menu is open. */
    static void see(boolean covered, boolean catching) { darkNow = dark && covered && !catching; }
    static boolean darkNow() { return darkNow; }

    /** How dark, 0 for off. */
    static int percent() { return percent; }
    static void setPercent(int value) { value = clamp(value); if (percent == value) return; percent = value; Control.saveSettings(); }
    static int clamp(int value) { return Math.round(Math.max(0, Math.min(MAX, value)) / (float) STEP) * STEP; }
    static String label(int value) { return value == 0 ? "Off" : value + "%"; }

    /** The opacity of the layer now. Call it on each refresh, because it also times the settle wait. */
    static float alpha(boolean covered, boolean catching, long now) {
        if (!covered || catching || percent == 0) { since = 0; return 0; }
        if (since == 0) since = Math.max(1, now);
        return now - since >= SETTLE_MS ? percent / 100f : 0;
    }

    static void read(Properties p) {
        int value; try { value = Integer.parseInt(p.getProperty("gameDim", "0")); } catch (NumberFormatException bad) { value = 0; }
        percent = clamp(value);
        dark = Boolean.parseBoolean(p.getProperty("gameDark", "false"));
    }
    static void write(Properties p) { p.setProperty("gameDim", String.valueOf(percent)); p.setProperty("gameDark", String.valueOf(dark)); }
}
