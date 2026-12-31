package dev.pgrazor;

/** Narrow shell of Control exposing only what ShowcaseHunter touches, plus test counters. */
public class Control {
    public static MotionEngine engine = new MotionEngine();
    public static boolean ready = true, gameRoute, planning;
    public static int teleports, events;
    public static String lastEvent = "";

    public static final String NEEDS_SPOOFING = "Turn on Location spoofing to use this.";
    public static boolean spoofing = true;
    public static boolean desiredEnabled() { return spoofing; }
    public static boolean automationReady() { return ready; }
    public static boolean gameRoutesRunning() { return gameRoute; }
    public static boolean automationPlanning() { return planning; }
    public static double currentLatitude() { return engine.latitude; }
    public static double currentLongitude() { return engine.longitude; }
    public static void teleport(double lat, double lon) { teleports++; engine.position(lat, lon); engine.stop(); }
    public static void event(String kind, String detail) { events++; lastEvent = kind + ": " + detail; }
    public static void showcaseTravel(long session, long serial, double lat, double lon) { ShowcaseHunter.travel(session, serial, lat, lon); }
}
