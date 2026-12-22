package dev.pgrazor;

import org.json.JSONException;
import org.json.JSONObject;

/** Reads the medals and the Pokédex once per request (transport slot 32, "P|token"). It only reads what the game already has. */
final class TrainerProgress {
    private TrainerProgress() {}
    private static final Object LOCK = new Object();
    private static final long TIMEOUT_MS = 30_000;
    private static long token, askedAt;
    private static String problem = "";
    private static MedalPlan plan;

    /** Polled by the transport daemon when nothing else uses slot 32. */
    static String config() {
        synchronized (LOCK) {
            if (token != 0 && System.currentTimeMillis() - askedAt >= TIMEOUT_MS) { token = 0; problem = "The game did not answer. Keep it open on the map and try again."; }
            return token == 0 ? "" : "P|" + token;
        }
    }
    static void read() { synchronized (LOCK) { if (token == 0) { token = RenamePokemon.token(); askedAt = System.currentTimeMillis(); problem = ""; } } }
    static void reset() { synchronized (LOCK) { token = 0; problem = ""; plan = null; } }
    static void publish(String detail) {
        try {
            JSONObject o = new JSONObject(detail);
            synchronized (LOCK) {
                if (token == 0 || o.getLong("token") != token) return;
                token = 0;
                if (o.has("error")) problem = "Could not read it: " + o.getString("error");
                else plan = MedalPlan.of(o);
            }
        } catch (JSONException e) { synchronized (LOCK) { token = 0; problem = "The game sent an answer that PGRazor cannot read."; } }
    }
    static boolean reading() { synchronized (LOCK) { return token != 0; } }
    static String problem() { synchronized (LOCK) { return problem; } }
    /** The last answer; null before the first one and after an account change. */
    static MedalPlan plan() { synchronized (LOCK) { return plan; } }
}
