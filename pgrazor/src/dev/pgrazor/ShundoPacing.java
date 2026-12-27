package dev.pgrazor;

import java.util.Properties;

/** Shiny Sniper's timing, coverage and stop decisions, kept free of Android for offline tests. */
final class ShundoPacing {
    private ShundoPacing() {}

    static final long SETTLE_MS = 2_000;
    static final int[] RANKS = {1, 2, 3, 4, 5, 10};

    static int rankCap(String raw) {
        for (int cap : RANKS) if (String.valueOf(cap).equals(raw)) return cap;
        return 1;
    }

    enum Hunt {
        STANDARD("standard", "Standard (Min IV)", false, false, false),
        SHUNDO("shundo", "Shundo only (shiny 15/15/15)", true, false, false),
        GREAT("great", "Shiny Great League", false, true, false),
        ULTRA("ultra", "Shiny Ultra League", false, false, true),
        BOTH("both", "Shiny Great or Ultra", false, true, true),
        GREAT_PLUS("great-plus", "Shundo or shiny Great", true, true, false),
        ULTRA_PLUS("ultra-plus", "Shundo or shiny Ultra", true, false, true),
        BOTH_PLUS("both-plus", "Shundo or shiny Great or Ultra", true, true, true);

        final String key, label;
        final boolean perfect, great, ultra;

        Hunt(String key, String label, boolean perfect, boolean great, boolean ultra) {
            this.key = key; this.label = label;
            this.perfect = perfect; this.great = great; this.ultra = ultra;
        }

        static Hunt select(boolean perfect, boolean great, boolean ultra) {
            for (Hunt h : values())
                if (h.perfect == perfect && h.great == great && h.ultra == ultra) return h;
            throw new AssertionError("Missing hunt combination");
        }

        static Hunt read(String key) {
            for (Hunt mode : values()) if (mode.key.equals(key)) return mode;
            return STANDARD;
        }

        boolean pvp() { return great || ultra; }
        boolean leagueOnly() { return pvp() && !perfect; }
        int floor(int saved) { return this == STANDARD ? saved : this == SHUNDO ? 100 : 0; }

        boolean acceptsLead(int rankedSpread, boolean known, double iv, int saved) {
            if (this == STANDARD) return saved <= 0 || (known && iv >= saved);
            return (pvp() && rankedSpread >= 0) || (perfect && known && iv == 100);
        }

        // PoGoCoordinates accepts one search per request. Finish each batch's goals before advancing.
        int searches() { return pvp() ? (perfect ? 1 : 0) + (great ? 1 : 0) + (ultra ? 1 : 0) : 1; }

        Hunt searchAt(int turn) {
            if (!pvp()) return this;
            int index = Math.floorMod(turn, searches());
            if (perfect && index == 0) return SHUNDO;
            return great && index == (perfect ? 1 : 0) ? GREAT : ULTRA;
        }

        // One four-bit field per IV. A missing component must never compare equal to a real zero.
        static int spread(double a, double d, double s) {
            if (a != (int) a || d != (int) d || s != (int) s
                    || a < 0 || d < 0 || s < 0 || a > 15 || d > 15 || s > 15) return -1;
            return ((int) a << 8) | ((int) d << 4) | (int) s;
        }

        int rankedSpread(int cap, int gl, int ul, int a, int d, int s) {
            boolean ranked = (great && gl >= 1 && gl <= cap) || (ultra && ul >= 1 && ul <= cap);
            return ranked ? spread(a, d, s) : -1;
        }

        boolean matches(int expected, double species, boolean shiny, double a, double d, double s, int rankedSpread) {
            if (perfect && isShundo(expected, species, shiny, a, d, s)) return true;
            return pvp() && expected > 0 && species == expected && shiny && rankedSpread >= 0
                    && rankedSpread == spread(a, d, s);
        }
    }

    static boolean isShundo(int expected, double species, boolean shiny, double attack, double defense, double stamina) {
        return expected > 0 && species == expected && shiny && attack == 15 && defense == 15 && stamina == 15;
    }

    enum Retry {
        NONE, REJECTED_SHINIES, ALL;

        static Retry afterChange(Hunt before, Hunt after, boolean catchAll) {
            if (before == after || before == Hunt.STANDARD) return NONE;
            return after == Hunt.STANDARD && catchAll ? ALL : REJECTED_SHINIES;
        }

        boolean includes(boolean rejectedShiny) {
            return this == ALL || (this == REJECTED_SHINIES && rejectedShiny);
        }
    }

    static final class Gap {
        static final int[] SECONDS = {0, 10, 30, 60, 90};
        static final int DEFAULT_SECONDS = 10;
        final int ms;
        final boolean custom;

        private Gap(int ms, boolean custom) {
            this.ms = ms;
            this.custom = custom;
        }

        static Gap preset(int seconds) {
            for (int value : SECONDS) if (value == seconds) return new Gap(value * 1000, false);
            throw new IllegalArgumentException("Unknown teleport preset");
        }

        static Gap parse(String raw) {
            if (raw == null || !raw.matches("[0-9]{1,5}")) return null;
            int value = Integer.parseInt(raw);
            return value <= 90_000 ? new Gap(value, true) : null;
        }

        static Gap read(Properties input) {
            Gap override = parse(input.getProperty("shundoGapMs"));
            if (override != null) return override;
            String legacy = input.getProperty("shundoGap", String.valueOf(DEFAULT_SECONDS));
            for (int seconds : SECONDS) if (String.valueOf(seconds).equals(legacy)) return preset(seconds);
            return preset(0);
        }

        void write(Properties output) {
            // A client unaware of the override should never pick a shorter interval.
            for (int seconds : SECONDS) if (seconds * 1000 >= ms) {
                output.setProperty("shundoGap", String.valueOf(seconds));
                break;
            }
            if (custom) output.setProperty("shundoGapMs", String.valueOf(ms));
            else output.remove("shundoGapMs");
        }

        long afterMiss(boolean verifiedHunt, boolean direct, boolean walking) {
            return verifiedHunt && direct && !walking && (custom || ms == 0) ? 0 : SETTLE_MS;
        }

        // All inputs are monotonic elapsed milliseconds, including the start and settle deadlines.
        long readyAt(long lastTeleport, long start, long settled, boolean walking) {
            long earliest = Math.max(start, settled);
            return walking || lastTeleport < 0 ? earliest : Math.max(earliest, lastTeleport + ms);
        }
    }

    // The feed lists about 3500-4000 spawns. A spawn that carries an encounter id is checked directly,
    // one every 4 s (measured 2026-12-18: 273 checks in 20 minutes, about 820 an hour); one without an id
    // waits for the map to load first, about 90 an hour. Either way a full queue outlasts 5 minutes
    // (about 75 direct checks). A short queue (a species filter, a quiet feed) or a failed read looks
    // again after 1 minute.
    static final long FEED_MS = 300_000, FEED_SOON_MS = 60_000;
    static final int FEED_LOW_QUEUE = 20;

    // LivePokeMap flags tourist accounts that pull wide viewports continuously at a fixed cadence,
    // so default to 5 minutes and add +/-20% jitter.
    static final int[] LIVE_INTERVALS = {30, 60, 180, 300, 600};
    static final String[] LIVE_INTERVAL_LABELS = {"30 seconds", "1 minute", "3 minutes", "5 minutes", "10 minutes"};
    static final int LIVE_DEFAULT_S = 300;
    static final double LIVE_JITTER_FRACTION = 0.2;
    static final long LIVE_FLOOR_MS = 15_000;

    // Measured: a healthy 44-minute run never had more than 2 empty stops in a row.
    static final int EMPTY_STOPS_LIMIT = 4;
    // A search that ran this few times had the map hidden (a menu was open), so it says nothing about the map.
    static final int EMPTY_MIN_SCANS = 30;

    /** A location adapter alone is not enough: native searches also need a verified account and items. */
    static String waitReason(boolean locationReady, boolean locationKnown, boolean active,
                             boolean accountAllowed, boolean gameplayReady) {
        if (!locationReady || !locationKnown) return "Waiting for the game map";
        if (!active) return "Paused: return to the game and enable location";
        if (!accountAllowed) return "Waiting for game account; open Switch account for details";
        if (!gameplayReady) return "Waiting for game readiness";
        return "";
    }

    /** How long after the last feed read the next one is due. */
    static long feedDelay(int queued, boolean lastReadFailed) {
        return lastReadFailed || queued < FEED_LOW_QUEUE ? FEED_SOON_MS : FEED_MS;
    }

    /** Valid LivePokeMap refresh interval in seconds, else {@link #LIVE_DEFAULT_S}. */
    static int liveInterval(String raw) {
        for (int s : LIVE_INTERVALS) if (String.valueOf(s).equals(raw)) return s;
        return LIVE_DEFAULT_S;
    }

    /**
     * Milliseconds until the next LivePokeMap poll, honoring the user setting, server cadence floor,
     * and +/-20% jitter.
     */
    static long liveDelay(int intervalSeconds, long serverRefreshMs, double jitterUnit) {
        int chosen = liveInterval(String.valueOf(intervalSeconds));
        long base = Math.max(chosen * 1000L, Math.max(0L, serverRefreshMs));
        double clamped = Double.isFinite(jitterUnit) ? Math.max(0.0, Math.min(1.0, jitterUnit)) : 0.5;
        double scale = 1.0 + (clamped * 2.0 - 1.0) * LIVE_JITTER_FRACTION;
        return Math.max(Math.max(LIVE_FLOOR_MS, serverRefreshMs), Math.round(base * scale));
    }

    /**
     * Next LivePokeMap poll deadline after changing the interval, counted from {@code lastLiveMs}
     * so lengthening the interval does not fire an immediate extra poll while shortening runs as soon as due.
     */
    static long rescheduleLive(long lastLiveMs, int intervalSeconds, double jitterUnit) {
        return lastLiveMs <= 0 ? 0L : lastLiveMs + liveDelay(intervalSeconds, 0L, jitterUnit);
    }

    // The part of the map a 100% IV LivePokeMap read asks for. A smaller box is a smaller answer for the
    // service to build and send. Boxes are {min lat, max lat, min lon, max lon}; they overlap at the edges
    // so no land is left out. Several regions can be picked: one read asks for the box around all of
    // them (never more requests than a whole-world read) and spawns outside the picked regions are dropped.
    static final String LIVE_WORLD = "world";
    static final String[] LIVE_AREAS = {"na", "sa", "eu", "af", "as", "oc"};
    static final String[] LIVE_AREA_LABELS = {"North America", "South America", "Europe", "Africa", "Asia", "Oceania"};
    private static final double[] WORLD_BOX = {-85, 85, -180, 180};
    private static final double[][] LIVE_AREA_BOXES = {
        {7, 72, -168, -52}, {-56, 13, -82, -34}, {35, 71, -25, 45},
        {-35, 38, -18, 52}, {-11, 77, 45, 150}, {-50, 0, 110, 180}};
    static final double KM_PER_DEGREE = 111.0;
    static final int LIVE_LOCAL_KM = 5;

    static boolean regionsEnabled(boolean useLive, int minIv, int maxKm) {
        return useLive && minIv >= 100 && maxKm == 0;
    }

    // Local searches follow the player even when the travel limit is anchored at the start.
    static String liveCoverage(int minIv, int maxKm, String savedArea) {
        if (minIv < 100) return "up to " + LIVE_LOCAL_KM + " km around you";
        return maxKm > 0 ? maxKm + " km from start" : liveAreaLabel(savedArea);
    }

    static String feedCoverage(int maxKm) {
        return maxKm > 0 ? maxKm + " km from start" : "worldwide reports";
    }

    static double pogoRadius(int maxKm, boolean selectedSpecies) {
        if (maxKm > 0) return Math.min(maxKm, 1000);
        return selectedSpecies ? Double.POSITIVE_INFINITY : 1000;
    }

    static String pogoCoverage(int maxKm, boolean selectedSpecies, boolean searchable) {
        if (selectedSpecies && !searchable) return "species unavailable";
        double km = pogoRadius(maxKm, selectedSpecies);
        if (Double.isInfinite(km)) return "worldwide";
        return (int) km + (maxKm > 0 ? " km from start" : " km around you");
    }

    /** A saved region list in LIVE_AREAS order ("na,eu"); none, all or anything unknown is the whole world. */
    static String liveArea(String raw) {
        if (raw == null) return LIVE_WORLD;
        java.util.List<String> parts = java.util.Arrays.asList(raw.split(",", -1));
        StringBuilder b = new StringBuilder(); int n = 0;
        for (String a : LIVE_AREAS) if (parts.contains(a)) { if (n++ > 0) b.append(','); b.append(a); }
        for (String part : parts) if (!java.util.Arrays.asList(LIVE_AREAS).contains(part)) return LIVE_WORLD;
        return n == 0 || n == LIVE_AREAS.length ? LIVE_WORLD : b.toString();
    }

    /** Whether region {@code index} is one of the saved regions. */
    static boolean liveAreaPicked(String area, int index) {
        return java.util.Arrays.asList(liveArea(area).split(",")).contains(LIVE_AREAS[index]);
    }

    /** What the area button shows. */
    static String liveAreaLabel(String area) {
        String[] parts = liveArea(area).split(",");
        if (parts[0].equals(LIVE_WORLD)) return "Whole world";
        if (parts.length > 1) return parts.length + " regions";
        for (int i = 0; i < LIVE_AREAS.length; i++) if (LIVE_AREAS[i].equals(parts[0])) return LIVE_AREA_LABELS[i];
        return "Whole world";
    }

    /** Whether a spawn lies in one of the saved regions (always, for the whole world). */
    static boolean inLiveArea(String area, double lat, double lon) {
        String chosen = liveArea(area);
        if (chosen.equals(LIVE_WORLD)) return true;
        for (int i = 0; i < LIVE_AREAS.length; i++) {
            double[] b = LIVE_AREA_BOXES[i];
            if (liveAreaPicked(chosen, i) && lat >= b[0] && lat <= b[1] && lon >= b[2] && lon <= b[3]) return true;
        }
        return false;
    }

    /**
     * The box a 100% IV read asks for. A max distance with a known start wins: the box around the start
     * that holds the whole circle. Otherwise the box around the saved regions. A distance box that would
     * cross a pole or the 180th meridian falls back to the regions.
     */
    static double[] liveBox(String area, int maxKm, double startLat, double startLon) {
        if (maxKm > 0 && Double.isFinite(startLat) && Double.isFinite(startLon)
                && Math.abs(startLat) <= 90 && Math.abs(startLon) <= 180) {
            double dLat = maxKm / KM_PER_DEGREE;
            double edge = Math.min(90, Math.abs(startLat) + dLat);  // the box is narrowest in km at its far edge
            double cos = Math.cos(Math.toRadians(edge));
            double dLon = cos > 1e-6 ? maxKm / (KM_PER_DEGREE * cos) : Double.POSITIVE_INFINITY;
            if (startLat - dLat >= -85 && startLat + dLat <= 85 && startLon - dLon >= -180 && startLon + dLon <= 180)
                return new double[]{startLat - dLat, startLat + dLat, startLon - dLon, startLon + dLon};
        }
        String chosen = liveArea(area);
        if (chosen.equals(LIVE_WORLD)) return WORLD_BOX.clone();
        double[] box = null;
        for (int i = 0; i < LIVE_AREAS.length; i++) {
            if (!liveAreaPicked(chosen, i)) continue;
            double[] b = LIVE_AREA_BOXES[i];
            if (box == null) box = b.clone();
            else { box[0] = Math.min(box[0], b[0]); box[1] = Math.max(box[1], b[1]); box[2] = Math.min(box[2], b[2]); box[3] = Math.max(box[3], b[3]); }
        }
        return box == null ? WORLD_BOX.clone() : box;
    }

    /** Counts stops in a row where the map showed no wild Pokémon at all, the sign the map stopped loading. */
    static final class EmptyStops {
        private int inARow;

        /** Records a spawn that was not found; true once enough stops in a row have been empty. */
        boolean missed(int wildSeen, int scans) {
            if (wildSeen > 0) inARow = 0;
            else if (scans >= EMPTY_MIN_SCANS) inARow++;
            return inARow >= EMPTY_STOPS_LIMIT;
        }

        void reset() { inARow = 0; }
    }
}
