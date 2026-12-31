package dev.pgrazor;

import android.os.Handler;
import android.os.SystemClock;
import java.util.regex.Pattern;

/** Drives the real ShowcaseHunter session through scan, travel, entry and its stop paths. */
public final class ShowcaseHunterTest {
    // The native parser's shape (showcase_policy.h parse_command).
    private static final Pattern COMMAND = Pattern.compile("W1\\|[1-9][0-9]*\\|[01]\\|[0-9]+\\|[0-2]\\|[0-9]+\\|[01]\\|[01]\\|[0-9]+\\|[0-9]+\\|[0-9A-Za-z._-]*");
    private static int checks;

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        checks++;
    }

    private static String[] fields() {
        String c = ShowcaseHunter.config();
        check(c != null && COMMAND.matcher(c).matches(), "command shape: " + c);
        return c.split("\\|", -1);
    }

    private static String token() { return fields()[1]; }

    private static void event(String json) { ShowcaseHunter.publish(json); }

    private static String found(String token, long job, String fort, double lat, double lon, int distance, String decision) {
        return "{\"token\":\"" + token + "\",\"phase\":\"found\",\"job\":" + job + ",\"fort\":\"" + fort + "\",\"lat\":" + lat + ",\"lon\":" + lon
            + ",\"distance\":" + distance + ",\"decision\":\"" + decision + "\",\"message\":\"\",\"total\":2,\"third\":-1,\"lower\":false,\"dex\":25,\"cp\":812,\"estimate\":-1,\"contest\":\"c1\"}";
    }

    private static String result(String token, long job, String result, String extra) {
        return "{\"token\":\"" + token + "\",\"phase\":\"result\",\"job\":" + job + ",\"result\":\"" + result + "\",\"message\":\"done\"" + extra + "}";
    }

    private static void arrive() {
        Handler.drain();                // the posted teleport
        ShowcaseHunter.tick(false);     // within 25 m: arriving
        SystemClock.now += 1600;
        ShowcaseHunter.tick(false);     // settled: the entry job starts
    }

    private static void reset() {
        ShowcaseHunter.reset();
        Handler.queue.clear();
        Control.teleports = 0;
        Control.ready = true;
        Control.engine.position(37.7749, -122.4194);
        Control.engine.stop();
        ShowcaseHunter.setEstimate(false);
        ShowcaseHunter.setMinScore(0);
        ShowcaseHunter.setFavorites(false);
    }

    public static void main(String[] args) {
        // A minimum score needs the estimate; options are refused while running.
        reset();
        ShowcaseHunter.setMinScore(600);
        try { ShowcaseHunter.start(true); check(false, "min without estimate starts"); }
        catch (IllegalStateException expected) { check(!ShowcaseHunter.running(), "refused start stays stopped"); }
        try { ShowcaseHunter.setMinScore(-1); check(false, "negative minimum accepted"); }
        catch (IllegalArgumentException expected) { checks++; }

        // Scan only: one scan job, then finished.
        reset();
        ShowcaseHunter.start(false);
        String[] f = fields();
        check(f[2].equals("1") && f[3].equals("1") && f[4].equals("1") && f[10].isEmpty(), "scan job");
        event(found(f[1], 1, "aa.16", 37.776, -122.42, 150, "enter"));
        event(found("999", 1, "bb.16", 37.776, -122.42, 150, "enter"));  // another session
        event(found(f[1], 7, "cc.16", 37.776, -122.42, 150, "enter"));   // another job
        check(ShowcaseHunter.findings().size() == 1, "only this session's findings");
        event(result(f[1], 1, "scanned", ",\"limit\":false"));
        check(!ShowcaseHunter.running() && ShowcaseHunter.config() == null && Control.teleports == 0, "scan only ends without travel");

        // Find and enter: teleports to each qualifying Showcase, nearest first, and enters.
        reset();
        ShowcaseHunter.setEstimate(true);
        ShowcaseHunter.setMinScore(650);
        ShowcaseHunter.setFavorites(true);
        ShowcaseHunter.start(true);
        f = fields();
        check(f[5].equals("650") && f[6].equals("1") && f[7].equals("1"), "options in the command");
        event(found(f[1], 1, "near.16", 37.7760, -122.4200, 120, "enter"));
        event(found(f[1], 1, "skip.16", 37.7770, -122.4200, 250, "not-top3"));
        event(found(f[1], 1, "far.16", 37.7800, -122.4200, 600, "enter"));
        event(result(f[1], 1, "scanned", ",\"limit\":false"));
        check(Control.teleports == 0 && Handler.queue.size() == 1, "travel waits for the main thread");
        arrive();
        check(Control.teleports == 1, "teleported once");
        f = fields();
        check(f[3].equals("2") && f[4].equals("2") && f[10].equals("near.16"), "enter job for the nearest: " + String.join("|", f));
        check(f[8].equals(Long.toString(Math.round((37.7760 + 90) * 1e6))) && f[9].equals(Long.toString(Math.round((-122.42 + 180) * 1e6))), "encoded location");
        event(result(f[1], 2, "entered", ""));
        arrive();
        f = fields();
        check(f[3].equals("3") && f[10].equals("far.16") && Control.teleports == 2, "then the next");
        event(result(f[1], 2, "entered", ""));  // stale job
        check(ShowcaseHunter.running(), "stale job result ignored");
        event(result(f[1], 3, "skipped", ",\"decision\":\"not-top3\""));
        check(!ShowcaseHunter.running() && ShowcaseHunter.status().startsWith("Finished: entered 1"), "finished: " + ShowcaseHunter.status());

        // A refused entry stops the run.
        reset();
        ShowcaseHunter.start(true);
        String t = token();
        event(found(t, 1, "a.16", 37.776, -122.42, 100, "enter"));
        event(found(t, 1, "b.16", 37.777, -122.42, 200, "enter"));
        event(result(t, 1, "scanned", ",\"limit\":false"));
        arrive();
        event(result(t, 2, "failed", ""));
        check(!ShowcaseHunter.running() && Control.teleports == 1, "refused entry stops before the next");

        // The entry limit ends the run, from the scan or from an entry.
        reset();
        ShowcaseHunter.start(true);
        t = token();
        event(found(t, 1, "a.16", 37.776, -122.42, 100, "enter"));
        event(result(t, 1, "scanned", ",\"limit\":true"));
        check(!ShowcaseHunter.running() && Control.teleports == 0, "limit from the scan");

        // Native stop / error ends the run.
        reset();
        ShowcaseHunter.start(true);
        event("{\"token\":\"" + token() + "\",\"phase\":\"error\",\"job\":1,\"message\":\"Showcase Hunter stopped: x\"}");
        check(!ShowcaseHunter.running() && ShowcaseHunter.status().startsWith("Showcase Hunter stopped"), "native error");

        // Manual movement and silence stop the run.
        reset();
        ShowcaseHunter.start(false);
        ShowcaseHunter.tick(true);
        check(!ShowcaseHunter.running(), "manual movement stops");
        reset();
        ShowcaseHunter.start(false);
        SystemClock.now += 61000;
        ShowcaseHunter.tick(false);
        check(!ShowcaseHunter.running(), "silence stops");

        // A travel posted before a stop does nothing.
        reset();
        ShowcaseHunter.start(true);
        t = token();
        event(found(t, 1, "a.16", 37.776, -122.42, 100, "enter"));
        event(result(t, 1, "scanned", ",\"limit\":false"));
        ShowcaseHunter.stop();
        Handler.drain();
        check(Control.teleports == 0, "stale travel ignored");

        // A walk started while the teleport waited on the main thread wins; the session stops.
        reset();
        ShowcaseHunter.start(true);
        t = token();
        event(found(t, 1, "a.16", 37.776, -122.42, 100, "enter"));
        event(result(t, 1, "scanned", ",\"limit\":false"));
        Control.engine.walkRoute(new double[][]{{37.78, -122.41}});
        Handler.drain();
        check(Control.teleports == 0 && !ShowcaseHunter.running(), "manual walk before the queued teleport");
        Control.engine.stop();

        // Another automation blocks the start.
        reset();
        AutoRaid.active = true;
        try { ShowcaseHunter.start(false); check(false, "started beside Auto-Raid"); }
        catch (IllegalStateException expected) { checks++; }
        AutoRaid.active = false;
        MultiAccount.active = true; blocked("Multi-Account"); MultiAccount.active = false;
        EzDailies.active = true; blocked("EZ Button Dailies"); EzDailies.active = false;
        AutoGym.active = true; blocked("Auto Gym"); AutoGym.active = false;
        Friends.active = true; blocked("Friends"); Friends.active = false;
        Trade.active = true; blocked("Trade"); Trade.active = false;
        Control.spoofing = false; blocked("the device location"); Control.spoofing = true;

        System.out.println("PASS ShowcaseHunter: " + checks + " checks");
    }

    private static void blocked(String by) {
        try { ShowcaseHunter.start(false); }
        catch (IllegalStateException expected) { checks++; return; }
        check(false, "started beside " + by);
    }
}
