package dev.pgrazor;

/** Shiny Sniper's timing, coverage and stop decisions, kept free of Android for offline tests. */
final class ShundoPacing {
    private ShundoPacing() {}

    /** Normalize signed and unsigned 64-bit feed IDs. Coordinate keys aren't encounter IDs. */
    static String encounterId(String id) {
        if (id == null) return null;
        String digits = id.startsWith("pokemon:") ? id.substring(8) : id.startsWith("shiny:") ? id.substring(6) : id;
        if (digits.isEmpty() || digits.length() > 20 || digits.startsWith("+")) return null;
        try {
            long value = digits.startsWith("-") ? Long.parseLong(digits) : Long.parseUnsignedLong(digits);
            return value == 0 ? null : Long.toUnsignedString(value);
        } catch (NumberFormatException e) { return null; }
    }

    enum Timer {
        UNKNOWN, PROVIDER, SPOT, ESTIMATED, REPORTED;

        static Timer fromFeed(String label, long expiry) {
            if (expiry <= 0) return UNKNOWN;
            if ("reported".equals(label)) return REPORTED;
            if ("estimated".equals(label)) return ESTIMATED;
            if ("spot".equals(label)) return SPOT;
            return PROVIDER;
        }

        // A game report can correct an estimate in either direction. Among reports
        // for the same encounter, keep the earliest deadline.
        boolean replaces(Timer current, long currentExpiry, long expiry) {
            return this == REPORTED && expiry > 0 && (current != REPORTED || expiry < currentExpiry);
        }
    }

    // The feed lists about 3500-4000 spawns. A spawn that carries an encounter id is checked directly,
    // one every 4 s (measured 2026-12-18: 273 checks in 20 minutes, about 820 an hour); one without an id
    // waits for the map to load first, about 90 an hour. Either way a full queue outlasts 5 minutes
    // (about 75 direct checks). A short queue (a species filter, a quiet feed) or a failed read looks
    // again after 1 minute.
    static final long FEED_MS = 300_000, FEED_SOON_MS = 60_000;
    static final int FEED_LOW_QUEUE = 20;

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

    static String feedCoverage(int maxKm) {
        return maxKm > 0 ? maxKm + " km from start" : "worldwide reports";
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
