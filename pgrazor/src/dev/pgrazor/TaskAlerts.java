package dev.pgrazor;

import java.util.Properties;

/** The switch "Alert when a task ends": a phone notification for a task that ends, or waits with a full bag, while nobody plays. */
final class TaskAlerts {
    private TaskAlerts() {}
    private static volatile boolean on;
    /** A touch this recent means that the player sees the screen. */
    static final long PRESENT_MS = 5000;

    static boolean on() { return on; }
    static void set(boolean value) { if (on == value) return; on = value; Control.saveSettings(); }
    static void read(Properties p) { on = Boolean.parseBoolean(p.getProperty("taskAlerts", "false")); }
    static void write(Properties p) { p.setProperty("taskAlerts", String.valueOf(on)); }
}
