package dev.pgrazor;

public final class ShundoPacingTest {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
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

    private static void rankedHunts() {
        ShundoPacing.Hunt great = ShundoPacing.Hunt.GREAT, ultra = ShundoPacing.Hunt.ULTRA;
        check(ShundoPacing.Hunt.read(null) == ShundoPacing.Hunt.STANDARD, "older profiles use Min IV");
        for (ShundoPacing.Hunt mode : ShundoPacing.Hunt.values())
            check(ShundoPacing.Hunt.read(mode.key) == mode, "saved mode " + mode.key);
        check(ShundoPacing.rankCap(null) == 1 && ShundoPacing.rankCap("6") == 1, "unsupported rank falls back to 1");
        for (int cap : ShundoPacing.RANKS) {
            check(ShundoPacing.rankCap(String.valueOf(cap)) == cap, "rank round trip");
            check(great.rankedSpread(cap, cap, -1, 0, 15, 15) >= 0, "inclusive Great rank");
            check(great.rankedSpread(cap, cap + 1, 1, 0, 15, 15) < 0, "Ultra cannot qualify Great");
            check(ultra.rankedSpread(cap, 1, cap + 1, 0, 15, 15) < 0, "Great cannot qualify Ultra");
            check(ultra.rankedSpread(cap, -1, cap, 0, 15, 15) >= 0, "inclusive Ultra rank");
        }
        check(great.rankedSpread(10, 0, -1, 15, 15, 15) < 0, "unranked hundo");
        check(great.rankedSpread(10, 1, -1, -1, 15, 15) < 0, "incomplete IVs");
        check(ultra.rankedSpread(10, -1, 1, 0, 16, 15) < 0, "invalid IVs");
        int spread = great.rankedSpread(3, 2, -1, 0, 15, 14);
        check(great.matches(25, 25, true, 0, 15, 14, spread), "matching shiny and full spread");
        check(!great.matches(25, 25, true, 0, 14, 15, spread), "equal IV percentage is insufficient");
        check(!great.matches(25, 25, true, 0.5, 15, 14, spread), "fractional attack");
        check(!great.matches(25, 26, true, 0, 15, 14, spread), "different species");
        check(!great.matches(25, 25, false, 0, 15, 14, spread), "not shiny");
        check(!great.matches(25, 25, true, 0, 15, 14, -1), "missing feed evidence");
        check(!great.matches(25, 25, true, Double.NaN, 15, 14, -1), "missing on both sides");
        check(ultra.floor(100) == 0 && great.floor(90) == 0, "no percentage floor in league hunts");
        check(ShundoPacing.Hunt.SHUNDO.floor(80) == 100 && ShundoPacing.Hunt.STANDARD.floor(80) == 80, "other floors");
    }

    private static void combinedHunts() {
        ShundoPacing.Hunt all = ShundoPacing.Hunt.read("both-plus");
        ShundoPacing.Hunt leagues = ShundoPacing.Hunt.read("both");
        for (ShundoPacing.Hunt hunt : ShundoPacing.Hunt.values()) {
            check(ShundoPacing.Hunt.select(hunt.perfect, hunt.great, hunt.ultra) == hunt, "restore choices for " + hunt);
        }
        check(ShundoPacing.Hunt.select(false, false, false) == ShundoPacing.Hunt.STANDARD, "clearing goals restores Min IV");
        check(all.searches() == 3 && all.searchAt(0) == ShundoPacing.Hunt.SHUNDO
                && all.searchAt(1) == ShundoPacing.Hunt.GREAT && all.searchAt(2) == ShundoPacing.Hunt.ULTRA
                && all.searchAt(3) == ShundoPacing.Hunt.SHUNDO, "one complete rotation per species batch");
        check(leagues.searches() == 2 && leagues.searchAt(0) == ShundoPacing.Hunt.GREAT
                && leagues.searchAt(1) == ShundoPacing.Hunt.ULTRA, "no unranked request in league-only mode");
        check(all.acceptsLead(-1, true, 100, 0) && !all.acceptsLead(-1, true, 98, 0)
                && !all.acceptsLead(-1, false, 100, 0), "unranked reports must be known perfect leads");
        check(!leagues.acceptsLead(-1, true, 100, 0) && all.acceptsLead(235, true, 55.6, 100),
                "ranking evidence is independent of the Standard minimum");
        check(all.matches(25, 25, true, 15, 15, 15, -1), "unranked perfect shiny qualifies for Shundo");
        check(!leagues.matches(25, 25, true, 15, 15, 15, -1), "league-only still needs rank evidence");
        check(!all.matches(25, 25, false, 15, 15, 15, -1), "no non-shiny fallback");
        check(!all.matches(25, 26, true, 15, 15, 15, -1), "no cross-species fallback");
        int gl = all.rankedSpread(3, 2, 8, 0, 14, 11);
        int ul = all.rankedSpread(3, 8, 3, 0, 14, 11);
        check(gl == 235 && ul == 235, "either selected league can supply the exact spread");
        check(all.rankedSpread(3, 4, 4, 0, 14, 11) < 0, "cap applies to both leagues");
        check(all.rankedSpread(3, 1, 1, 0, 14, -1) < 0, "incomplete spread");
        check(all.matches(25, 25, true, 0, 14, 11, gl), "matching Great");
        check(leagues.matches(25, 25, true, 0, 14, 11, ul), "matching Ultra");
        check(!all.matches(25, 25, true, 0, 14, 12, gl), "one different stat rejects a non-perfect shiny");
        check(all.matches(25, 25, true, 15, 15, 15, gl), "conflicting rank cannot veto an independent Shundo");
        check(ShundoPacing.Hunt.read("great-plus").rankedSpread(3, 4, 1, 0, 14, 11) < 0, "Ultra disabled");
        check(ShundoPacing.Hunt.read("ultra-plus").rankedSpread(3, 1, 4, 0, 14, 11) < 0, "Great disabled");
    }

    private static void shundoRetries() {
        ShundoPacing.Hunt standard = ShundoPacing.Hunt.STANDARD, shundo = ShundoPacing.Hunt.SHUNDO;
        ShundoPacing.Retry shinyOnly = ShundoPacing.Retry.afterChange(shundo, standard, false);
        check(shinyOnly.includes(true), "turning Shundo off reopens a rejected shiny");
        check(!shinyOnly.includes(false), "a shiny hunt skips previous non-shiny misses");
        ShundoPacing.Retry all = ShundoPacing.Retry.afterChange(shundo, standard, true);
        check(all.includes(true) && all.includes(false), "restoring non-shiny catches reopens both kinds of miss");
        for (boolean catchAll : new boolean[]{false, true}) {
            ShundoPacing.Retry stricter = ShundoPacing.Retry.afterChange(standard, shundo, catchAll);
            check(!stricter.includes(true) && !stricter.includes(false), "enabling Shundo keeps previous attempts");
            ShundoPacing.Retry league = ShundoPacing.Retry.afterChange(ShundoPacing.Hunt.GREAT, ShundoPacing.Hunt.ULTRA, catchAll);
            check(league.includes(true) && !league.includes(false), "changing league retries only rejected shinies");
        }
    }

    private static void shundoTiming() {
        check(ShundoPacing.isShundo(25, 25, true, 15, 15, 15), "verified shiny hundo");
        check(!ShundoPacing.isShundo(25, 25, false, 15, 15, 15), "non-shiny");
        check(!ShundoPacing.isShundo(25, 26, true, 15, 15, 15), "wrong species");
        check(!ShundoPacing.isShundo(0, 0, true, 15, 15, 15), "unknown species");
        check(!ShundoPacing.isShundo(25, 25, true, 15, 14, 15), "wrong IVs");
        check(!ShundoPacing.isShundo(25, 25, true, 15, 15, Double.NaN), "missing IV");
        check(!ShundoPacing.isShundo(25, 25, true, 15.5, 15, 15), "no rounding");

        for (String bad : new String[]{null, "", "-1", "750.5", " 1", "90001", "10000000000"})
            check(ShundoPacing.Gap.parse(bad) == null, "invalid millisecond value " + bad);
        java.util.Properties saved = new java.util.Properties();
        check(ShundoPacing.Gap.read(saved).ms == 10000, "default gap");
        for (String value : new String[]{"0", "1", "750", "12345", "90000"}) {
            ShundoPacing.Gap custom = ShundoPacing.Gap.parse(value);
            custom.write(saved);
            ShundoPacing.Gap restored = ShundoPacing.Gap.read(saved);
            check(restored.custom && restored.ms == Integer.parseInt(value), "round trip " + value);
            check(Integer.parseInt(saved.getProperty("shundoGap")) * 1000 >= restored.ms, "safe legacy gap");
            check(custom.afterMiss(true, true, false) == 0, "direct Shundo miss");
            check(custom.afterMiss(false, true, false) == 2000, "standard mode");
            check(custom.afterMiss(true, false, false) == 2000, "map encounter");
            check(custom.afterMiss(true, true, true) == 2000, "walked encounter");
        }
        ShundoPacing.Gap.preset(30).write(saved);
        check(!saved.containsKey("shundoGapMs") && ShundoPacing.Gap.read(saved).ms == 30000, "preset clears custom");
        check(ShundoPacing.Gap.preset(0).afterMiss(true, true, false) == 0, "right away");
        check(ShundoPacing.Gap.preset(10).afterMiss(true, true, false) == 2000, "legacy settle");
        ShundoPacing.Gap gap = ShundoPacing.Gap.parse("750");
        check(gap.readyAt(1000, 0, 1500, false) == 1750, "checking counts toward gap");
        check(gap.readyAt(1000, 0, 2800, false) == 2800, "longer check consumes gap");
        check(gap.readyAt(-1, 3000, 0, false) == 3000, "startup gate");
        check(gap.readyAt(1000, 0, 1500, true) == 1500, "walking ignores gap");
    }

    public static void main(String[] args) {
        rankedHunts();
        combinedHunts();
        shundoRetries();
        shundoTiming();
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
