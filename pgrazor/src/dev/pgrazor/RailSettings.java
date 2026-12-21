package dev.pgrazor;

import java.util.Properties;

/**
 * Which map buttons show, in which order, and how. Buttons keep a fixed ID: 0 to 7 go down from R, 8 to 13
 * go to its side. New buttons get new IDs at the end of the arrays. Saved by {@link Control} with its other settings.
 */
public final class RailSettings {
    private RailSettings() {}
    static final int COUNT = 14, DOWN = 8;
    static final String[] NAMES = {"Catch", "Teleport", "Speed", "Favorites", "Auto walk", "Autopilot", "Auto battle", "Hide",
        "Auto-Raid", "Auto Rocket", "Auto Max", "Auto Gym", "Shiny Sniper", "EZ dailies"};
    /** The name beside the button: the side rail has room for one short word. */
    static final String[] SHORT = {"Catch", "Teleport", "Speed", "Favorites", "Auto walk", "Autopilot", "Battle", "Hide",
        "Raid", "Rocket", "Max", "Gym", "Sniper", "Dailies"};
    static final String[] ICONS = {"ball", "pin", "gauge", "star", "walk", "spin", "sword", "eyeoff", "raid", "flag", "max", "shield", "sparkle", "check"};
    static final Hue[] HUES = {Hue.CATCH, Hue.MOVE, Hue.MOVE, Hue.MOVE, Hue.MOVE, Hue.EXPLORE, Hue.BATTLE, Hue.APP,
        Hue.BATTLE, Hue.BATTLE, Hue.BATTLE, Hue.BATTLE, Hue.CATCH, Hue.AUTO};
    static final int ALL = (1 << COUNT) - 1;

    private static volatile int hidden, version;
    private static volatile int[] order = parseOrder("");
    private static volatile boolean labels = true, menuHide = true, welcomed;

    /** Goes up when the rails need to be built again. */
    static int version() { return version; }
    static boolean visible(int id) { return (hidden & 1 << id) == 0; }
    static void setVisible(int id, boolean on) {
        if (id < 0 || id >= COUNT || visible(id) == on) return;
        hidden = on ? hidden & ~(1 << id) : hidden | 1 << id; changed();
    }
    static int[] order() { return order.clone(); }
    static void setOrder(int[] value) { order = normal(value); changed(); }
    /** The visible buttons of one rail, first the one next to R. */
    static int[] shown(boolean down) {
        int[] out = new int[COUNT]; int n = 0;
        for (int id : order) if (id < DOWN == down && visible(id)) out[n++] = id;
        return java.util.Arrays.copyOf(out, n);
    }
    /** Names beside the buttons. */
    static boolean labels() { return labels; }
    static void setLabels(boolean on) { if (labels == on) return; labels = on; changed(); }
    /** The buttons fold away while a game menu covers the map. */
    static boolean menuHide() { return menuHide; }
    static void setMenuHide(boolean on) { if (menuHide == on) return; menuHide = on; Control.saveSettings(); }
    /** The start guide was shown. */
    static boolean welcomed() { return welcomed; }
    static void setWelcomed() { if (welcomed) return; welcomed = true; Control.saveSettings(); }
    /** Every button, in the first order. */
    static void reset() { hidden = 0; order = parseOrder(""); changed(); }

    private static void changed() { version++; Control.saveSettings(); }

    static void read(Properties p) {
        int bits; try { bits = Integer.parseInt(p.getProperty("railHidden", "0")); } catch (NumberFormatException bad) { bits = 0; }
        hidden = bits & ALL; order = parseOrder(p.getProperty("railOrder", ""));
        labels = Boolean.parseBoolean(p.getProperty("railLabels", "true"));
        menuHide = Boolean.parseBoolean(p.getProperty("railMenuHide", "true"));
        welcomed = Boolean.parseBoolean(p.getProperty("welcomed", "false"));
        version++;
    }
    static void write(Properties p) {
        p.setProperty("railHidden", String.valueOf(hidden)); p.setProperty("railOrder", orderText(order));
        p.setProperty("railLabels", String.valueOf(labels)); p.setProperty("railMenuHide", String.valueOf(menuHide));
        p.setProperty("welcomed", String.valueOf(welcomed));
    }

    /** Unknown or repeated IDs are dropped; missing ones follow in the first order. */
    static int[] parseOrder(String saved) {
        String[] parts = saved == null || saved.isEmpty() ? new String[0] : saved.split(",", -1);
        int[] ids = new int[parts.length];
        for (int i = 0; i < ids.length; i++) try { ids[i] = Integer.parseInt(parts[i].trim()); } catch (NumberFormatException skip) { ids[i] = -1; }
        return normal(ids);
    }
    private static int[] normal(int[] ids) {
        int[] out = new int[COUNT]; int n = 0, seen = 0;
        if (ids != null) for (int id : ids) if (id >= 0 && id < COUNT && (seen & 1 << id) == 0) { seen |= 1 << id; out[n++] = id; }
        for (int id = 0; id < COUNT; id++) if ((seen & 1 << id) == 0) out[n++] = id;
        return out;
    }
    static String orderText(int[] ids) {
        StringBuilder s = new StringBuilder();
        for (int id : ids) { if (s.length() > 0) s.append(','); s.append(id); }
        return s.toString();
    }
}
