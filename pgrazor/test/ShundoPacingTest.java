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
        for (int iv : new int[]{0, 80, 90, 100}) {
            for (int limit : new int[]{0, 1, 25, 500}) {
                check(!ShundoPacing.regionsEnabled(false, iv, limit), "disabled source never enables regions");
                check(ShundoPacing.regionsEnabled(true, iv, limit) == (iv == 100 && limit == 0),
                        "only unrestricted perfect searches use regions");
                String live = ShundoPacing.liveCoverage(iv, limit, "na");
                if (iv < 100) check(live.equals("up to 5 km around you"), "local coverage follows player");
                else if (limit > 0) check(live.equals(limit + " km from start"), "distance replaces region");
                else check(live.equals("North America"), "saved region returns");
            }
        }
        check(ShundoPacing.liveCoverage(100, 0, "world").equals("Whole world"), "world coverage");
        check(ShundoPacing.liveCoverage(100, 0, "na,eu").equals("2 regions"), "multiple regions");
        check(ShundoPacing.feedCoverage(0).equals("worldwide reports"), "shared reports have no local cap");
        check(ShundoPacing.feedCoverage(5).equals("5 km from start"), "feed respects travel limit");
        check(ShundoPacing.pogoRadius(0, false) == 1000 && ShundoPacing.pogoCoverage(0, false, false).equals("1000 km around you"),
                "all species search stays centered on player");
        check(Double.isInfinite(ShundoPacing.pogoRadius(0, true)) && ShundoPacing.pogoCoverage(0, true, true).equals("worldwide"),
                "selected species search is worldwide");
        check(ShundoPacing.pogoCoverage(0, true, false).equals("species unavailable"), "unsuitable selection");
        for (boolean selected : new boolean[]{true, false})
            check(ShundoPacing.pogoRadius(25, selected) == 25 && ShundoPacing.pogoCoverage(25, selected, true).equals("25 km from start"),
                    "limited searches are centered on the start");
        check(ShundoPacing.pogoMapCoverage(100, 0).equals("France") && ShundoPacing.pogoMapCoverage(100, 25).equals("25 km from start")
                && ShundoPacing.pogoMapCoverage(90, 5).equals("5 km from start") && ShundoPacing.pogoMapCoverage(0, 5).equals("5 km from start")
                && ShundoPacing.pogoMapCoverage(90, 0).equals("up to 5 km around you") && ShundoPacing.pogoMapCoverage(0, 0).equals("up to 5 km around you"),
                "PogoMap.fr coverage is the travel limit when there is one");
        double[] all = ShundoPacing.pogoMapBox(100, 0, 48.85, 2.35, 45, 5), near = ShundoPacing.pogoMapBox(100, 25, 48.85, 2.35, 45, 5),
                local = ShundoPacing.pogoMapBox(90, 0, 48.85, 2.35, 45, 5), any = ShundoPacing.pogoMapBox(0, 0, 48.85, 2.35, 45, 5);
        check(all[0] == -85 && all[1] == 85 && all[2] == -180 && all[3] == 180, "PogoMap.fr 100% IV asks for all the site has");
        check(near[0] < 48.85 && near[1] > 48.85 && Math.abs(near[1] - near[0] - 50 / 111.0) < 1e-9, "PogoMap.fr 100% IV respects the travel limit");
        for (int floor : new int[]{90, 80, 0}) {
            double[] limited = ShundoPacing.pogoMapBox(floor, 5, 48.85, 2.35, 45, 5);
            check(Math.abs((limited[0] + limited[1]) / 2 - 48.85) < 1e-9 && Math.abs(limited[1] - limited[0] - 10 / 111.0) < 1e-9
                    && limited[2] < 2.35 && limited[3] > 2.35, "PogoMap.fr searches the whole travel limit from the start at any floor");
        }
        check(Math.abs((local[0] + local[1]) / 2 - 45) < 1e-9 && Math.abs((local[2] + local[3]) / 2 - 5) < 1e-9
                && Math.abs(local[1] - local[0] - 10 / 111.0) < 1e-9 && Math.abs(any[1] - any[0] - 10 / 111.0) < 1e-9
                && local[3] - local[2] > local[1] - local[0], "PogoMap.fr with no travel limit searches 5 km around the player below 100% IV");
        double[] unplaced = ShundoPacing.pogoMapBox(90, 5, Double.NaN, Double.NaN, 45, 5);
        check(Math.abs((unplaced[0] + unplaced[1]) / 2 - 45) < 1e-9 && Math.abs(unplaced[1] - unplaced[0] - 10 / 111.0) < 1e-9,
                "PogoMap.fr never asks for the whole map below 100% IV, even before the start is known");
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

        check(ShundoPacing.LIVE_AREAS.length == ShundoPacing.LIVE_AREA_LABELS.length, "live area labels match options");
        check(ShundoPacing.liveArea("eu").equals("eu") && ShundoPacing.liveArea("moon").equals("world") && ShundoPacing.liveArea(null).equals("world") && ShundoPacing.liveArea("").equals("world"), "unknown live area is the whole world");
        check(ShundoPacing.liveArea("eu,na").equals("na,eu") && ShundoPacing.liveArea("eu,moon").equals("world") && ShundoPacing.liveArea("na,sa,eu,af,as,oc").equals("world"), "region lists are ordered; every region is the whole world");
        check(ShundoPacing.liveAreaLabel("world").equals("Whole world") && ShundoPacing.liveAreaLabel("eu").equals("Europe") && ShundoPacing.liveAreaLabel("na,eu").equals("2 regions"), "area labels");
        check(ShundoPacing.liveAreaPicked("na,eu", 2) && !ShundoPacing.liveAreaPicked("na,eu", 1) && !ShundoPacing.liveAreaPicked("world", 0), "picked regions");
        for (String a : ShundoPacing.LIVE_AREAS) {
            double[] b = ShundoPacing.liveBox(a, 0, Double.NaN, Double.NaN);
            check(b[0] < b[1] && b[2] < b[3] && b[0] >= -85 && b[1] <= 85 && b[2] >= -180 && b[3] <= 180, "area box is valid: " + a);
        }
        double[] world = ShundoPacing.liveBox("world", 0, 40, -100), eu = ShundoPacing.liveBox("eu", 0, 40, -100), both = ShundoPacing.liveBox("na,eu", 0, 40, -100);
        check(world[2] == -180 && world[3] == 180, "no limit and no area asks for the world");
        check(eu[0] <= 48.85 && eu[1] >= 48.85 && eu[2] <= 2.35 && eu[3] >= 2.35 && eu[3] - eu[2] < 100, "Europe holds Paris and is smaller than the world");
        check(both[2] == -168 && both[3] == 45 && both[0] == 7 && both[1] == 72, "two regions ask for the box around both");
        check(ShundoPacing.inLiveArea("na,eu", 48.85, 2.35) && ShundoPacing.inLiveArea("na,eu", 40.7, -74) && !ShundoPacing.inLiveArea("na,eu", 20, -20) && !ShundoPacing.inLiveArea("eu", 35.7, 139.7), "spawns between the picked regions are dropped");
        check(ShundoPacing.inLiveArea("world", 20, -20) && ShundoPacing.inLiveArea("as", 35.7, 139.7) && ShundoPacing.inLiveArea("oc", -33.9, 151.2), "world takes everything; Tokyo is Asia, Sydney Oceania");
        double[] near = ShundoPacing.liveBox("eu", 25, 40, -100);
        check(Math.abs((near[1] - near[0]) / 2 * 111 - 25) < 0.01 && near[0] < 40 && near[1] > 40, "a max distance wins over the area and spans it north to south");
        check((near[3] - near[2]) / 2 * 111 * Math.cos(Math.toRadians(near[1])) >= 24.99, "the distance box is wide enough at its narrow edge");
        check(ShundoPacing.liveBox("eu", 25, Double.NaN, Double.NaN)[3] == eu[3], "an unknown start uses the area");
        check(ShundoPacing.liveBox("oc", 500, -17, 179)[3] == 180 && ShundoPacing.liveBox("oc", 500, -17, 179)[2] == 110, "a box across the 180th meridian uses the area");
        check(ShundoPacing.liveBox("world", 500, 84, 10)[2] == -180, "a box past the pole uses the area");
        check(ShundoPacing.LIVE_INTERVALS.length == ShundoPacing.LIVE_INTERVAL_LABELS.length, "live interval labels match options");
        for (int s : new int[]{30, 60, 180, 300, 600})
            check(ShundoPacing.liveInterval(String.valueOf(s)) == s, "known live interval kept: " + s);
        check(ShundoPacing.liveInterval("45") == ShundoPacing.LIVE_DEFAULT_S, "unknown live interval defaults to 5 minutes");
        check(ShundoPacing.liveInterval("") == ShundoPacing.LIVE_DEFAULT_S, "empty live interval defaults to 5 minutes");
        check(ShundoPacing.liveInterval(null) == ShundoPacing.LIVE_DEFAULT_S, "null live interval defaults to 5 minutes");
        check(ShundoPacing.liveDelay(300, 15_000, 0.5) == 300_000, "neutral jitter preserves configured 5 minute delay");
        check(ShundoPacing.liveDelay(30, 15_000, 0.5) == 30_000, "explicit 30 second choice is honored");
        check(ShundoPacing.liveDelay(60, 15_000, 0.5) == 60_000, "explicit 1 minute choice is honored");
        check(ShundoPacing.liveDelay(180, 15_000, 0.5) == 180_000, "explicit 3 minute choice is honored");
        check(ShundoPacing.liveDelay(600, 15_000, 0.5) == 600_000, "explicit 10 minute choice is honored");
        check(ShundoPacing.liveDelay(30, 15_000, 0.0) == 24_000, "low jitter reduces delay by 20% above floor");
        check(ShundoPacing.liveDelay(30, 15_000, 1.0) == 36_000, "high jitter increases delay by 20%");
        check(ShundoPacing.liveDelay(30, 15_000, -5.0) == 24_000, "out-of-range low jitter is clamped");
        check(ShundoPacing.liveDelay(30, 15_000, 5.0) == 36_000, "out-of-range high jitter is clamped");
        check(ShundoPacing.liveDelay(30, 45_000, 0.5) == 45_000, "server refresh floor is respected");
        check(ShundoPacing.liveDelay(30, 45_000, 0) == 45_000, "negative jitter cannot undercut the server refresh floor");
        check(ShundoPacing.liveDelay(30, -10_000, 0.5) == 30_000, "negative server refresh is ignored");
        check(ShundoPacing.liveDelay(30, 15_000, Double.NaN) == 30_000, "non-finite jitter falls back to neutral");
        check(ShundoPacing.rescheduleLive(0, 600, 0.5) == 0, "unpolled session stays ready immediately");
        check(ShundoPacing.rescheduleLive(100_000, 600, 0.5) == 700_000, "lengthening interval waits from last poll without immediate fetch");
        check(ShundoPacing.rescheduleLive(100_000, 60, 0.5) == 160_000, "shortening interval becomes due once elapsed from last poll");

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
