package dev.pgrazor;

import java.util.Locale;

/**
 * Rolling 24-hour PokéStop spin counter for the signed-in account, mirroring {@link EncounterCounter}.
 * Reads {@link SessionStatsHistory#STOPS} from {@link SessionStats}.
 */
public final class SpinCounter {
    public static final int DEFAULT_CAP = 1200;

    private SpinCounter() {}

    /** PokéStops spun in the last 24 hours for the signed-in account, or -1 before the first reading. */
    public static int total() {
        SessionStatsHistory.Change change = SessionStats.change(SessionStatsHistory.DAY_MS);
        if (change == null) return -1;
        double stops = change.get(SessionStatsHistory.STOPS);
        return stops >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) Math.max(0, Math.round(stops));
    }

    /** Display limit: configured 24h spin limit when enabled, else the 1,200 reference cap. */
    public static int limit() {
        SpinCooldownPreferences prefs = SpinCooldownController.preferences();
        return prefs.enabled ? prefs.limit : DEFAULT_CAP;
    }

    private static String count() {
        int total = total();
        return total < 0 ? "–" : String.format(Locale.US, "%,d", total);
    }

    private static String formattedLimit() {
        return String.format(Locale.US, "%,d", limit());
    }

    /** "PokéStops: 1,150 / 1,200" (plus cooldown remaining if active), or empty while the counter is off. */
    static String label() {
        if (!Control.spinCounter()) return "";
        return "PokéStops: "+count()+" / "+formattedLimit();
    }
    static String details(){
        String base = "PokéStops: " + count() + " / " + formattedLimit();
        int free=limit()-total();
        if(total()<0)return base;
        if(free>0)return base+" · "+free+" available";
        SessionStatsHistory.SpinRefreshEstimate e=SessionStats.stopsRefreshEstimate(limit()-1);
        if(e==null||e.refreshAt<=0)return base+" · checking";
        long sec=Math.max(0,(e.refreshAt-System.currentTimeMillis()+999)/1000);
        return base+String.format(Locale.US,"\nNext slot ~%02d:%02d:%02d · %s",sec/3600,sec/60%60,sec%60,SpinCooldownController.formatTime(e.refreshAt));
    }

    /**
     * Settings home title combining enabled 24-hour counters while keeping units grouped with
     * non-breaking spaces so narrow screens wrap cleanly at the dot separator.
     */
    static String headerTitle() {
        boolean enc = Control.encounterCounter();
        boolean stops = Control.spinCounter();
        if (!enc && !stops) return "PGRazor";
        if (enc && !stops) return EncounterCounter.title();
        String stopPart = count() + "/" + formattedLimit() + "\u00A0stops";
        if (!enc) return "PGRazor · " + stopPart + "\u00A0/\u00A024\u00A0h";
        int encTotal = EncounterCounter.total();
        String encCount = encTotal < 0 ? "–" : String.format(Locale.US, "%,d", encTotal);
        return "PGRazor · " + encCount + "\u00A0enc · " + stopPart;
    }
}
