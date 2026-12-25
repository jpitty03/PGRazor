package dev.pgrazor;

/** Shell: only the competing-automation query AutoRaid consults. */
public final class AutoGym extends OtherAutomation {
    static void validateStart(AutoGymPreferences p) {}
    static int starts;
    static void start(AutoGymPreferences p, boolean save) { starts++; active=true; }
    static void stop() { active=false; }
    public static boolean active;
    public static boolean running() { return active; }
}
