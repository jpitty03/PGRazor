package dev.pgrazor;

/** Shell: only the competing-automation query AutoRaid consults, plus Control's lifecycle calls. */
public final class Trade {
    public static boolean active;
    public static boolean running() { return active; }
    public static void reset() {}
    public static String config() { return null; }
    public static void publish(String s) {}
}
