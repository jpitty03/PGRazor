package dev.pgrazor;

import android.content.Context;
import android.os.Build;
import java.util.Locale;

/**
 * Encounter counter: how many Pokémon this account has encountered in the last 24 hours. It is the change in
 * the game's own Pokémon-seen total (the Seen figure in Session stats, see SessionStats), so every encounter
 * counts: wild, lure, incense, raid, research and Rocket, and play on other devices. When PGRazor has not been
 * running for the whole 24 hours, it counts from the oldest reading it has.
 */
public final class EncounterCounter {
    private EncounterCounter() {}
    private static boolean cleaned;

    /** Removes the counts the old wild-only counter kept in its own preferences file. */
    static void prepare(Context context) {
        if (context == null || cleaned) return;
        cleaned = true;
        if (Build.VERSION.SDK_INT < 24) return;
        try { context.getApplicationContext().deleteSharedPreferences("pgrazor-encounters"); }
        catch (RuntimeException ignored) {}
    }
    /** Encounters in the last 24 hours for the signed-in account, or -1 before the first reading. */
    public static int total() {
        SessionStatsHistory.Change change = SessionStats.change(SessionStatsHistory.DAY_MS);
        if (change == null) return -1;
        double seen = change.get(SessionStatsHistory.SEEN);
        return seen >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) Math.max(0, Math.round(seen));
    }
    private static String count() {
        int total = total();
        return total < 0 ? "–" : String.format(Locale.US, "%,d", total);
    }
    /** Formatted 24-hour encounter count or placeholder before the first reading. */
    static String shortValue() { return count(); }
    /** "1,240 encounters / 24 h", or empty while the counter is off. */
    static String label() {
        return Control.encounterCounter() ? count() + " encounters / 24 h" : "";
    }
    /** The settings title: "PGRazor · 1,240 / 24 h". */
    static String title() {
        // Non-breaking spaces keep the unit together when the title wraps at large font scales.
        return Control.encounterCounter() ? "PGRazor · " + count() + "\u00A0/\u00A024\u00A0h" : "PGRazor";
    }
}
