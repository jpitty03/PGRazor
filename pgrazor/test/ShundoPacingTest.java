package dev.pgrazor;

import dev.pgrazor.ShundoPacing.Timer;

public final class ShundoPacingTest {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    private static void encounterIds() {
        String max = "18446744073709551615";
        check(max.equals(ShundoPacing.encounterId(max)), "unsigned ID without prefix");
        check(max.equals(ShundoPacing.encounterId("pokemon:-1")), "signed feed ID");
        check("123".equals(ShundoPacing.encounterId("shiny:123")), "shiny feed ID");
        for (String invalid : new String[]{null, "", "0", "pokemon:0", "-0", "+1", "shiny:", "s123",
                "spot:123", "pokemon:25:40:5", "18446744073709551616", "-9223372036854775809"})
            check(ShundoPacing.encounterId(invalid) == null, "invalid encounter ID: " + invalid);
    }

    private static void coverage() {
        check(ShundoPacing.feedCoverage(0).equals("worldwide reports"), "shared reports have no local cap");
        check(ShundoPacing.feedCoverage(5).equals("5 km from start"), "feed respects travel limit");
    }

    private static void sharing() {
        check(!SniperSharing.ready(false, true, false), "disabled");
        check(!SniperSharing.ready(true, false, false), "notice required");
        check(!SniperSharing.ready(true, true, true), "server pause");
        check(SniperSharing.ready(true, true, false), "ready");
        check(SniperSharing.sniperRoute("/v1/sniper/feed") && SniperSharing.sniperRoute("/v1/sniper/encounters"),
                "both sniper sources");
        check(!SniperSharing.sniperRoute("/v1/friends/batch") && !SniperSharing.sniperRoute("/v1/sniper/me"),
                "unrelated 409s have their own policy");
        check(SniperSharing.retryAfter("3600") == 3_600_000L && SniperSharing.retryAfter("-5") == 0
                && SniperSharing.retryAfter("bad") == 0 && SniperSharing.retryAfter(null) == 0, "retry header");

        SniperSharing run = new SniperSharing();
        check(!run.allowed() && run.action(1, 0) == SniperSharing.Action.CHECK, "verify before picking targets");
        run.accepted();
        check(run.allowed() && run.action(2, 0) == SniperSharing.Action.CONTINUE, "verified");
        run.defer(1000, 0, true);
        check(!run.allowed() && run.action(30_999, 0) == SniperSharing.Action.WAIT, "no cached or alternate targets");
        check(run.action(31_000, 0) == SniperSharing.Action.CHECK, "retry after 30s");
        run.defer(31_000, 0, false);
        check(!run.allowed() && run.waitingForShare(), "offline does not clear refusal");
        run.defer(61_000, 0, true);
        check(run.action(181_000, 0) == SniperSharing.Action.STOP, "repeated misses cannot restart grace");
        run = new SniperSharing();
        run.defer(1000, 30_000, true);
        check(run.action(31_000, 601_000) == SniperSharing.Action.WAIT, "wait for Discord link backoff");
        check(run.action(600_999, 601_000) == SniperSharing.Action.WAIT, "no early poll");
        check(run.action(601_000, 0) == SniperSharing.Action.CHECK, "registration retry");
        run.accepted();
        check(run.allowed() && !run.waitingForShare(), "recovers automatically");
        run.defer(700_000, 60_000, true);
        check(run.action(759_999, 0) == SniperSharing.Action.WAIT, "honor server delay");
        check(run.action(760_000, 4_300_000) == SniperSharing.Action.STOP, "do not poll across an hour limit");
        check(run.stopReason(760_000, 4_300_000).contains("59 min"), "show remaining server throttle");
        check(!new SniperSharing().allowed(), "restart needs fresh verification");
    }

    private static void timers() {
        check(Timer.fromFeed(null, 100) == Timer.PROVIDER, "old feed without metadata");
        check(Timer.fromFeed("unexpected", 100) == Timer.PROVIDER, "ignore unknown timer tags");
        check(Timer.fromFeed("reported", 0) == Timer.UNKNOWN, "missing deadline");
        check(Timer.fromFeed("spot", 100) == Timer.SPOT, "matched spot timer");
        check(Timer.fromFeed("estimated", 100) == Timer.ESTIMATED, "estimated deadline");
        check(Timer.fromFeed("reported", 100) == Timer.REPORTED, "reported deadline");
        for (Timer other : Timer.values()) {
            if (other == Timer.REPORTED) continue;
            check(Timer.REPORTED.replaces(other, 100, 200), "extend short estimate");
            check(Timer.REPORTED.replaces(other, 200, 100), "shorten long estimate");
            check(!other.replaces(Timer.REPORTED, 200, 100), "preserve report");
        }
        check(Timer.REPORTED.replaces(Timer.REPORTED, 200, 100), "earliest report wins");
        check(!Timer.REPORTED.replaces(Timer.REPORTED, 100, 200), "cannot extend a report");
    }

    public static void main(String[] args) {
        encounterIds();
        timers();
        coverage();
        sharing();
        walking();
        check(ShundoPacing.waitReason(true,true,true,true,true).isEmpty(), "healthy search is unchanged");
        check(ShundoPacing.waitReason(true,true,true,false,false).contains("game account"), "location working during account handoff must not permit teleport");
        check(ShundoPacing.waitReason(true,true,true,true,false).contains("game readiness"), "native prerequisites are required");
        check(ShundoPacing.waitReason(true,true,false,true,true).startsWith("Paused"), "background or disabled location cannot teleport");
        check(!ShundoPacing.waitReason(false,true,true,true,true).isEmpty(), "adapter absent");
        check(!ShundoPacing.waitReason(true,false,true,true,true).isEmpty(), "location unknown");
        check(ShundoPacing.feedDelay(4000, false) == ShundoPacing.FEED_MS, "a full queue waits the long interval");
        check(ShundoPacing.feedDelay(ShundoPacing.FEED_LOW_QUEUE, false) == ShundoPacing.FEED_MS, "the threshold itself is not low");
        check(ShundoPacing.feedDelay(ShundoPacing.FEED_LOW_QUEUE - 1, false) == ShundoPacing.FEED_SOON_MS, "a short queue reads again soon");
        check(ShundoPacing.feedDelay(0, false) == ShundoPacing.FEED_SOON_MS, "an empty queue reads again soon");
        check(ShundoPacing.feedDelay(4000, true) == ShundoPacing.FEED_SOON_MS, "a failed read retries soon");


        ShundoPacing.EmptyStops stops = new ShundoPacing.EmptyStops();
        check(!stops.missed(0, 78) && !stops.missed(0, 78) && !stops.missed(0, 78), "three empty stops are not enough");
        check(stops.missed(0, 78), "the fourth empty stop in a row stops the sniper");

        stops = new ShundoPacing.EmptyStops();
        stops.missed(0, 78); stops.missed(0, 78); stops.missed(0, 78);
        check(!stops.missed(3, 78), "seeing wild Pokémon clears the count");
        check(!stops.missed(0, 78) && !stops.missed(0, 78) && !stops.missed(0, 78), "the count starts over after that");

        stops = new ShundoPacing.EmptyStops();
        stops.missed(0, 78); stops.missed(0, 78); stops.missed(0, 78);
        stops.reset();
        check(!stops.missed(0, 78), "a spawn found (reset) clears the count");

        stops = new ShundoPacing.EmptyStops();
        for (int i = 0; i < 10; i++) check(!stops.missed(0, ShundoPacing.EMPTY_MIN_SCANS - 1), "a hidden map never counts");
        stops.missed(0, 78); stops.missed(0, 78); stops.missed(0, 78);
        check(!stops.missed(0, 0), "a hidden map neither counts nor clears");
        check(stops.missed(0, 78), "the count carries on once the map is back");
    }

    private static void walking() {
        long now = 100_000;
        check(ShundoWalk.reachable(1, 10, now, now + 510_000, 150_000), "one km fits with time to check");
        check(!ShundoWalk.reachable(1, 10, now, now + 509_999, 150_000), "skip if time is too short");
        check(!ShundoWalk.reachable(1, 0, now, 0, 0), "paused speed cannot start a leg");
        MotionEngine e = new MotionEngine();
        e.position(0, 0);
        e.speed(5);
        e.walkRoute(new double[][]{{0, .003}});
        ShundoWalk leg = new ShundoWalk(e.routeGeneration(), now + 600_000);
        for (int i = 0; i < 800; i++) e.step(.25);
        check(leg.state(e, now + 200_000) == ShundoWalk.State.WALKING, "longer than encounter timeout is OK");
        check(e.longitude > 0 && e.longitude < .003, "moving progressively");
        e.speed(0);
        check(leg.state(e, now + 210_000) == ShundoWalk.State.WALKING, "pause isn't arrival");
        e.speed(5);
        for (int i = 0; i < 200; i++) e.step(.25);
        check(leg.state(e, now + 260_000) == ShundoWalk.State.ARRIVED, "arrival at the target");
        e.walkRoute(new double[][]{{0, .003}});
        leg = new ShundoWalk(e.routeGeneration(), 0);
        check(leg.state(e, now) == ShundoWalk.State.ARRIVED, "already there");
        e.walkRoute(new double[][]{{0, .004}});
        leg = new ShundoWalk(e.routeGeneration(), now + 200_000);
        e.speed(1);
        check(leg.state(e, now) == ShundoWalk.State.EXPIRED, "slower speed makes target unreachable");
        e.speed(0);
        check(leg.state(e, now + 200_000) == ShundoWalk.State.EXPIRED, "despawn during pause");
        leg.cancel(e);
        check(!e.walking, "stopping cancels the owned walk");
        e.speed(5);
        e.walkRoute(new double[][]{{0, .004}});
        leg = new ShundoWalk(e.routeGeneration(), 0);
        e.walkRoute(new double[][]{{0, .005}});
        check(leg.state(e, now) == ShundoWalk.State.INTERRUPTED, "replacement isn't arrival");
        leg.cancel(e);
        check(e.walking && e.targetLongitude == .005, "preserve replacement route");
    }
}
