package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.text.InputType;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Live map sharing (on by default; the player can turn it off): while it is on AND PGRazor's location
 * override is on, the
 * spoofed position (about every 15 s) and each catch go to the PGRazor Live server, see
 * pgrazor-live/PROTOCOL.md. With the override off nothing is sent, because the position would then be the
 * player's real one. Nothing is sent until a one-time, non-blocking message on the map has said that
 * sharing is on and where to turn it off; a player who turned it off stays off. No account, trainer name or device
 * identifier is sent: the server issues a random
 * install id and secret, kept in an app-private preferences file and left out of settings backups (a
 * restored backup must never switch sharing on without the consent screen).
 */
final class LiveShare {
    private LiveShare() {}

    static final String SERVER = "https://live.faustusfoundry.com";
    private static final String PREFS = "pgrazor-live-v1";
    private static final int QUEUE_MAX = 400, BATCH_MAX = 200;
    private static final long IDLE_POS_MS = 60_000;      // an unchanged position is re-sent this often
    private static final double MOVED_M = 5, TELEPORT_M = 1_000;

    private static final Object LOCK = new Object();
    private static final ArrayDeque<JSONObject> queue = new ArrayDeque<>();
    private static final SecureRandom random = new SecureRandom();
    private static volatile boolean started, enabled;
    // The one-time notice: sharing starts only once it has been shown ("noticed" pref).
    private static volatile boolean noticed, noticePosted;
    private static volatile String status = "Off", serverMessage = null, displayName = "";
    private static volatile int intervalS = 15;
    private static volatile boolean stoppedByServer;
    private static volatile long lastSentAt, nextSendAt, backoffUntil, backoffMs;
    private static volatile long registerRetryAt;
    private static final java.util.concurrent.atomic.AtomicBoolean reportRequested = new java.util.concurrent.atomic.AtomicBoolean();
    private static boolean sharing;                       // loop thread only
    private static double lastLat = Double.NaN, lastLon = Double.NaN;
    private static long lastPosAt;

    // Raid reports. Sent only once the server has said it takes them ("raids" in its reply): an older server
    // refuses unknown events and would count a batch of them against this device.
    private static volatile boolean serverTakesRaids;
    private static final long RAID_SCAN_MS = 60_000, RAID_RESEND_MS = 10 * 60_000, RAID_LOBBY_MS = 60_000;
    private static final int RAIDS_PER_SCAN = 30, RAIDS_PER_BATCH = 60;
    // The server's limits for a raid: the battle within 3 h of now, at most 2 h long.
    private static final long RAID_BATTLE_WINDOW_MS = 3 * 3600_000L, RAID_MAX_LENGTH_MS = 2 * 3600_000L;
    private static long raidLeaseAt, nextRaidScanAt;     // loop thread only
    // What was last sent per raid ("fort#battle"): the details and when, so a raid is re-sent only when it changes.
    private static final Map<String, long[]> raidSent = new HashMap<>();   // guarded by itself

    // The sniper token last linked to this Live identity in this run ("" = none yet), and when to retry a failed link.
    private static volatile String discordLinked = "";
    private static volatile long discordRetryAt, discordThrottleUntil;
    private static volatile String discordAttempted = "";

    private static SharedPreferences prefs() {
        Context app = Control.application();
        return app == null ? null : app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Called every motion step; starts the sender thread once, after the stored choice is read. */
    static void tick() {
        if (!started) {
            SharedPreferences p = prefs();
            if (p == null) return;
            synchronized (LOCK) { if (started) return; started = true; }
            enabled = p.getBoolean("enabled", true);  // on by default; an explicit "off" is kept
            // Someone who switched it on through the consent screen has already seen what is shared.
            noticed = p.getBoolean("noticed", false) || p.contains("secret");
            displayName = p.getString("displayName", "");
            Thread loop = new Thread(LiveShare::loop, "pgrazor-live");
            loop.setDaemon(true);
            loop.start();
        }
        if (enabled && !noticed && !noticePosted && Control.active() && Control.vgpMapVisible()) {  // on the map, not the loading screen
            Activity activity = Control.accountActivity();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            noticePosted = true;
            activity.runOnUiThread(() -> showNotice(activity));
        }
    }

    /**
     * The one-time notice on the map: a non-blocking message that sharing is on and where to turn it off
     * (the settings page lists exactly what is sent). Sharing starts once it has been shown.
     */
    private static void showNotice(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) { noticePosted = false; return; }
        android.widget.Toast.makeText(activity, "Live feed activated.",
            android.widget.Toast.LENGTH_LONG).show();
        answerNotice(true);
    }

    private static void answerNotice(boolean keep) {
        noticed = true;
        SharedPreferences p = prefs();
        if (p != null) p.edit().putBoolean("noticed", true).apply();
        setEnabled(keep);
        Control.event("live-map", keep ? "notice shown: sharing on" : "notice answered: sharing turned off");
    }

    static boolean enabled() { return enabled; }
    static boolean ready() { return SniperSharing.ready(enabled, noticed, stoppedByServer); }
    static String unavailable() {
        if (!stoppedByServer) return "Turn on Live map sharing.";
        return serverMessage == null || serverMessage.isEmpty() ? "Live map sharing is paused by the server." : serverMessage;
    }
    static long retryAt() { return Math.max(registerRetryAt, Math.max(backoffUntil, discordRetryAt)); }

    // Only the Live worker may sample a location. A request survives an empty queue or a backgrounded map.
    static void requestReport() { if (ready()) reportRequested.set(true); }

    static void offerSharing(Activity activity, Runnable start) {
        if (activity.isFinishing() || activity.isDestroyed() || stoppedByServer) return;
        AlertDialog consent = new AlertDialog.Builder(Theme.wrap(activity))
            .setTitle("Shiny Sniper needs Live map sharing")
            .setPositiveButton("Share & Start", (d, w) -> {
                if (stoppedByServer || activity.isFinishing() || activity.isDestroyed()) return;
                answerNotice(true);
                start.run();
            }).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(activity, consent, null);
        consent.setOnShowListener(d -> {
            Theme.chrome(consent);
            Theme.card(consent);
            // Put Cancel last in the button row while keeping Share & Start styled as primary.
            consent.getButton(AlertDialog.BUTTON_NEGATIVE).bringToFront();
        });
        consent.show();
    }

    static boolean serverPaused() { return stoppedByServer; }

    // --- Catch records ------------------------------------------------------------------------------

    // CP multiplier per level 1..55 (whole levels); half levels are sqrt((a^2+b^2)/2) of their neighbours.
    private static final double[] CPM = {0.094, 0.16639787, 0.21573247, 0.25572005, 0.29024988, 0.3210876, 0.34921268,
        0.37523559, 0.39956728, 0.42250001, 0.44310755, 0.46279839, 0.48168495, 0.49985844, 0.51739395, 0.53435433,
        0.55079269, 0.56675452, 0.58227891, 0.59740001, 0.61215729, 0.62656713, 0.64065295, 0.65443563, 0.667934,
        0.68116492, 0.69414365, 0.70688421, 0.71939909, 0.7317, 0.73776948, 0.74378943, 0.74976104, 0.75568551,
        0.76156384, 0.76739717, 0.7731865, 0.77893275, 0.78463697, 0.79030001, 0.79530001, 0.8003, 0.8053,
        0.81029999, 0.81529999, 0.82029999, 0.82529999, 0.83029999, 0.83529999, 0.84029999, 0.84529999, 0.85029999,
        0.85529999, 0.86029999, 0.86529999};

    /** The level (1..55 in half steps) whose CP multiplier is closest to {@code cpm}. */
    static double levelOf(double cpm) {
        double best = 1, gap = Double.MAX_VALUE;
        for (int i = 0; i < CPM.length; i++) {
            double whole = Math.abs(CPM[i] - cpm);
            if (whole < gap) { gap = whole; best = i + 1; }
            if (i + 1 < CPM.length) {
                double half = Math.sqrt((CPM[i] * CPM[i] + CPM[i + 1] * CPM[i + 1]) / 2);
                if (Math.abs(half - cpm) < gap) { gap = Math.abs(half - cpm); best = i + 1.5; }
            }
        }
        return best;
    }

    private static final String[] KINDS = {"wild", "raid", "rocket", "research", "max", "incense", "lure", "gbl", "egg", "photobomb", "other"};

    /** Kind for a hand-thrown catch, from the encounter class the native side reported for it. */
    static String kindOfClass(String cls) {
        String c = cls == null ? "" : cls.toLowerCase(Locale.US);
        if (c.contains("raid")) return "raid";
        if (c.contains("incident")) return "rocket";
        if (c.contains("quest")) return "research";
        if (c.contains("station") || c.contains("bread")) return "max";
        if (c.contains("incense") || c.contains("dailyencounter")) return "incense";
        if (c.contains("troydisk") || c.contains("lure")) return "lure";
        if (c.contains("photobomb")) return "photobomb";
        if (c.contains("wild")) return "wild";
        return "other";
    }

    // The encounter class at the last ball throw: a catch record can arrive after the encounter screen
    // closed (storage lists the catch late), when Control's current class is already cleared.
    private static volatile String throwClass = "";
    private static volatile long throwAt;
    static void noteThrow(String encounterClass) {
        if (encounterClass == null || encounterClass.isEmpty()) return;
        throwClass = encounterClass; throwAt = SystemClock.elapsedRealtime();
    }
    private static String catchClass() {
        String now = Control.encounterClass();
        if (now != null && !now.isEmpty()) return now;
        return SystemClock.elapsedRealtime() - throwAt < 30_000 ? throwClass : "";
    }

    /** The native "catch-record" event: {dex, form, costume, shiny, iv:[a,d,s], cp, cpm, kind, eid?, lat?, lon?, despawn_ms?}. */
    static void recordCatchJson(String json) { recordPokemonJson(json, true); }

    /** The native "encounter-record" event for wild/scanned encounters: same fields as catch-record. */
    static void recordEncounterJson(String json) { recordPokemonJson(json, false); }

    /** Stores one wild/incense/lure encounter-record in the private per-account history. Best-effort. */
    private static void recordPrivateEncounter(String json) {
        try {
            JSONObject o = new JSONObject(json);
            String kind = o.optString("kind", "wild");
            if (!"wild".equals(kind) && !"incense".equals(kind) && !"lure".equals(kind)) return;
            JSONArray iv = o.optJSONArray("iv");
            int atk = iv != null && iv.length() > 0 ? iv.optInt(0, -1) : -1;
            int def = iv != null && iv.length() > 1 ? iv.optInt(1, -1) : -1;
            int sta = iv != null && iv.length() > 2 ? iv.optInt(2, -1) : -1;
            double lat = o.has("lat") ? o.optDouble("lat", Double.NaN) : Double.NaN;
            double lon = o.has("lon") ? o.optDouble("lon", Double.NaN) : Double.NaN;
            EncounterHistoryStore.record(new EncounterHistory.Entry(System.currentTimeMillis(), o.optInt("dex", 0),
                Math.max(0, o.optInt("form", 0)), Math.max(0, o.optInt("costume", 0)),
                o.has("shiny") ? o.optBoolean("shiny") : null, atk, def, sta, o.optInt("cp", 0),
                (int) Math.round(levelOf(o.optDouble("cpm", 0)) * 2), kind, lat, lon, o.optString("eid", "")));
        } catch (Exception ignored) {}
    }

    private static void recordPokemonJson(String json, boolean caught) {
        // Private encounter history is kept whether or not live sharing is on: confirmed encounters
        // from the game itself, stored only on this device for this account.
        if (!caught) recordPrivateEncounter(json);
        if (!enabled || !noticed || stoppedByServer) return;
        try {
            JSONObject o = new JSONObject(json);
            JSONArray iv = o.getJSONArray("iv");
            String kind = o.optString("kind", caught ? "other" : "wild");
            if (caught) {
                // Hand throws ("encounter", or "max" from the ball's Max flag) are named from the encounter's class,
                // which also tells a reward encounter apart: research rewards are QuestMapPokemon, and the game
                // flags some of them (Dynamax rewards) as Max encounters.
                if ("encounter".equals(kind) || "max".equals(kind)) {
                    String fromClass = kindOfClass(catchClass());
                    if ("encounter".equals(kind) || "research".equals(fromClass)) kind = fromClass;
                }
                // Reward encounters (research, Go Battle League, collection rewards) can be caught anywhere, so
                // the place they were caught says nothing about where the Pokemon is: they are not shared.
                if ("research".equals(kind) || "gbl".equals(kind)) {
                    Control.event("live-map", "reward encounter not shared (dex=" + o.optInt("dex") + ")");
                    return;
                }
            } else if (!"wild".equals(kind) && !"incense".equals(kind) && !"lure".equals(kind)) {
                return;
            }
            boolean known = false;
            for (String k : KINDS) if (k.equals(kind)) known = true;
            recordPokemon(caught, o.getInt("dex"), o.optInt("form", 0), o.optInt("costume", 0), o.optBoolean("shiny", false),
                iv.getInt(0), iv.getInt(1), iv.getInt(2), o.getInt("cp"), levelOf(o.optDouble("cpm", 0)), known ? kind : "other",
                o.optDouble("lat", Double.NaN), o.optDouble("lon", Double.NaN), o.optString("eid", ""), o.optLong("despawn_ms", 0));
        } catch (Exception ignored) {}
    }

    /**
     * A confirmed catch or wild/scanned encounter. Queued only while sharing. {@code lat}/{@code lon} are
     * where the Pokemon was (its map spawn); without them, or if they are implausibly far from the player
     * (over 5 km), the player's spoofed position is used.
     */
    static void recordCatch(int dex, int form, int costume, boolean shiny, int atk, int def, int sta, int cp, double level, String kind,
                            double lat, double lon) {
        recordPokemon(true, dex, form, costume, shiny, atk, def, sta, cp, level, kind, lat, lon, "", 0);
    }

    private static void recordPokemon(boolean caught, int dex, int form, int costume, boolean shiny, int atk, int def, int sta, int cp,
                                      double level, String kind, double lat, double lon, String encounterId, long despawnMs) {
        if (!enabled || !noticed || stoppedByServer || !spoofing()) return;
        if (dex < 1 || dex > 1025 || atk < 0 || atk > 15 || def < 0 || def > 15 || sta < 0 || sta > 15) return;
        try {
            JSONObject e = event(caught ? "catch" : "encounter");
            double playerLat = Control.engine.latitude, playerLon = Control.engine.longitude;
            boolean own = Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180
                && !(lat == 0 && lon == 0) && meters(lat, lon, playerLat, playerLon) <= 5_000;
            e.put("lat", round6(own ? lat : playerLat)).put("lon", round6(own ? lon : playerLon));
            e.put("dex", dex).put("form", Math.max(0, form)).put("costume", Math.max(0, costume)).put("shiny", shiny);
            e.put("iv", new JSONArray().put(atk).put(def).put(sta));
            e.put("cp", Math.max(10, Math.min(10000, cp)));
            e.put("level", Math.max(1.0, Math.min(55.0, Math.round(level * 2) / 2.0)));
            e.put("kind", kind == null ? "other" : kind);
            if (encounterId != null && !encounterId.isEmpty() && encounterId.length() <= 32) {
                e.put("encounter_id", encounterId);
                if ("wild".equals(kind) && despawnMs > 0) e.put("despawn_ms", despawnMs);
            }
            enqueue(e);
            Control.event("live-map", (caught ? "catch" : "encounter") + " queued dex=" + dex + " form=" + form + " costume=" + costume + " shiny=" + shiny
                + " iv=" + atk + "/" + def + "/" + sta + " cp=" + e.getInt("cp") + " level=" + e.getDouble("level") + " kind=" + e.getString("kind")
                + (own ? " at spawn " + Math.round(meters(lat, lon, playerLat, playerLon)) + " m away" : " at player"));
        } catch (Exception ignored) {}
    }

    // --- Raids ---------------------------------------------------------------------------------------

    /**
     * Once a minute while sharing: asks the game for the gyms on its map (the same scan as the World map's
     * layers, held for a few seconds) and reports their raids. Loop thread.
     */
    private static void raidStep(long now) {
        if (raidLeaseAt != 0) {
            Control.leaseMapPoi();
            if (now - raidLeaseAt < 4_500) return;
            raidLeaseAt = 0; nextRaidScanAt = now + RAID_SCAN_MS;
            int sent = reportRaids(Control.mapPoiSnapshot(), System.currentTimeMillis());
            if (sent > 0) Control.event("live-map", sent + " raid(s) reported");
        } else if (now >= nextRaidScanAt) {
            raidLeaseAt = now; Control.leaseMapPoi();
        }
    }

    /** Queues a "raid" event for each gym in the map snapshot with a raid not reported yet (or changed). */
    private static int reportRaids(String snapshot, long wall) {
        if (snapshot == null || snapshot.isEmpty()) return 0;
        JSONArray points;
        try { points = new JSONObject(snapshot).optJSONArray("points"); } catch (Exception e) { return 0; }
        if (points == null) return 0;
        double playerLat = Control.engine.latitude, playerLon = Control.engine.longitude;
        int sent = 0;
        for (int i = 0; i < points.length() && sent < RAIDS_PER_SCAN; i++) {
            JSONObject p = points.optJSONObject(i);
            if (p == null || !"gym".equals(p.optString("kind"))) continue;
            long end = p.optLong("raidEnd", 0), battle = p.optLong("raidStart", 0);
            if (battle <= 0 || end <= battle || end < wall + 60_000) continue;   // queueRaid checks the rest
            String fort = p.optString("id", "");
            double lat = p.optDouble("lat", Double.NaN), lon = p.optDouble("lon", Double.NaN);
            if (fort.isEmpty() || fort.length() > 80 || !Double.isFinite(lat) || !Double.isFinite(lon)
                || Math.abs(lat) > 90 || Math.abs(lon) > 180 || meters(lat, lon, playerLat, playerLon) > 5_000) continue;
            int level = p.optInt("level", 0), dex = p.optBoolean("egg", true) ? 0 : p.optInt("boss", 0);
            if (level < 1 || level > 20) level = 0;
            if (dex < 1 || dex > 2000) dex = 0;
            if (queueRaid(fort, lat, lon, battle, end, level, dex, 0, wall, RAID_RESEND_MS)) sent++;
        }
        return sent;
    }

    /**
     * The native "raid-lobby" event from Auto-Raid's lobby: {fort, lat, lon, battle, end, boss, players}. The
     * player count is the one thing the map does not show; sent at most once a minute per raid unless it changes.
     */
    static void recordRaidLobby(String json) {
        if (!enabled || !noticed || stoppedByServer || !serverTakesRaids || !spoofing()) return;
        try {
            JSONObject o = new JSONObject(json);
            String fort = o.optString("fort", "");
            long battle = o.optLong("battle", 0), end = o.optLong("end", 0), wall = System.currentTimeMillis();
            int players = o.optInt("players", 0), boss = o.optInt("boss", 0);
            double lat = o.optDouble("lat", Double.NaN), lon = o.optDouble("lon", Double.NaN);
            if (fort.isEmpty() || fort.length() > 80 || players < 1 || players > 40 || battle <= 0 || end <= battle
                || end <= wall || !Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return;
            int dex = boss >= 1 && boss <= 2000 && battle <= wall ? boss : 0;
            queueRaid(fort, lat, lon, battle, end, 0, dex, players, wall, RAID_LOBBY_MS);
        } catch (Exception ignored) {}
    }

    // Queues one raid unless the same details went out within {@code resendMs}. Unknown values are 0 and not sent.
    private static boolean queueRaid(String fort, double lat, double lon, long battle, long end, int level, int dex, int players,
                                     long wall, long resendMs) {
        // Only what the server takes (long event eggs hatch more than 3 h ahead; 0,0 is no place).
        if (battle <= 0 || end <= battle || end <= wall || end - battle > RAID_MAX_LENGTH_MS
            || Math.abs(battle - wall) > RAID_BATTLE_WINDOW_MS || (lat == 0 && lon == 0)) return false;
        String key = fort + "#" + battle;
        synchronized (raidSent) {
            for (Iterator<long[]> it = raidSent.values().iterator(); it.hasNext(); ) if (it.next()[0] < wall) it.remove();
            long[] last = raidSent.get(key);   // {ends_at, sent at, level, dex, players}
            boolean same = last != null && last[2] == level && last[3] == dex && last[4] == players;
            if (same && wall - last[1] < resendMs) return false;
            if (raidSent.size() >= 500 && last == null) return false;
            raidSent.put(key, new long[] {end, wall, level, dex, players});
        }
        try {
            JSONObject e = event("raid").put("fort", fort).put("lat", round6(lat)).put("lon", round6(lon))
                .put("battle_at", battle).put("ends_at", end);
            if (level > 0) e.put("level", level);
            if (dex > 0) e.put("dex", dex);
            if (players > 0) e.put("players", players);
            enqueue(e);
            return true;
        } catch (Exception e) { return false; }
    }

    // --- Sender loop --------------------------------------------------------------------------------

    /** Location override on, game in front and connected: the position is the spoofed one. */
    private static boolean spoofing() { return Control.spoofing(); }

    private static void loop() {
        while (true) {
            try {
                step();
                Thread.sleep(1000);
            } catch (InterruptedException stop) {
                return;
            } catch (Throwable error) {
                status = "Error: " + error.getClass().getSimpleName();
                try { Thread.sleep(5000); } catch (InterruptedException stop) { return; }
            }
        }
    }

    private static void step() throws Exception {
        long now = SystemClock.elapsedRealtime();
        boolean on = ready();
        boolean spoof = on && spoofing();
        if (sharing && !spoof) {                        // sharing or spoofing stopped: remove the marker now
            sharing = false;
            raidLeaseAt = 0;                            // a scan that was waiting starts afresh next time
            if (credentials() != null) { enqueue(event("bye")); nextSendAt = 0; }
        }
        if (on && spoof && !sharing) { sharing = true; lastPosAt = 0; nextSendAt = 0; }
        if (sharing && serverTakesRaids) raidStep(now);
        if (sharing) {
            double lat = Control.engine.latitude, lon = Control.engine.longitude;
            if (Double.isFinite(lat) && Double.isFinite(lon) && !(lat == 0 && lon == 0)) {
                double moved = Double.isNaN(lastLat) ? Double.MAX_VALUE : meters(lastLat, lastLon, lat, lon);
                if (reportRequested.getAndSet(false) || (discordRetryAt > 0 && now >= discordRetryAt)) {
                    lastPosAt = 0;
                    nextSendAt = 0;
                    if (now >= discordRetryAt) discordRetryAt = 0;
                }
                if (lastPosAt == 0 || (moved >= MOVED_M && now - lastPosAt >= intervalS * 1000L) || now - lastPosAt >= IDLE_POS_MS) {
                    JSONObject e = event("pos").put("lat", round6(lat)).put("lon", round6(lon))
                        .put("activity", activity(moved >= TELEPORT_M && moved != Double.MAX_VALUE));
                    enqueue(e);
                    lastLat = lat; lastLon = lon; lastPosAt = now;
                }
            }
        }
        boolean empty;
        synchronized (LOCK) { empty = queue.isEmpty(); }
        if (!on) {
            status = !enabled ? "Off" : !noticed ? "Starts on the map, after a one-time notice"
                : "Stopped by the server" + (serverMessage == null ? "" : ": " + serverMessage);
            // Turned off: what was queued while on (ending with "bye") is still delivered, never anything new.
            if (empty || stoppedByServer || credentials() == null) return;
        } else if (empty) {
            if (!sharing) status = "Paused: the location override is off";
            return;
        }
        if (now < backoffUntil || now < nextSendAt) return;
        send(now);
    }

    private static String activity(boolean jumped) {
        if (AutoRaid.running()) return "auto-raid";
        if (AutoRocket.running()) return "rocket";
        if (StampRally.running()) return "tour";
        if (ShundoSniper.active()) return "snipe";
        if (Control.routeRunning()) return "route";
        if (AutoMax.running() || AutoGym.running() || OneShotAutomation.incenseRunning()) return "other";
        if (ShinyScanner.enabled() && !Control.vgpEnabled() && !EzDailies.running()) return "shiny-scan";
        if (jumped) return "teleport";
        return Control.engine.walking ? "walk" : "idle";
    }

    // --- HTTP ---------------------------------------------------------------------------------------

    private static String[] credentials() {
        SharedPreferences p = prefs();
        if (p == null) return null;
        String id = p.getString("id", null), secret = p.getString("secret", null);
        return id == null || secret == null ? null : new String[]{id, secret};
    }

    private static boolean register() throws Exception {
        long now = SystemClock.elapsedRealtime();
        if (now < registerRetryAt) return false;
        registerRetryAt = now + 10 * 60_000L;
        JSONObject body = new JSONObject().put("app_version", appVersion()).put("build", PgAssets.rooted() ? "root" : "nonroot");
        Response r = request("POST", "/v1/register", null, body);
        if (r.code != 201 && r.code != 200) {
            registerRetryAt = Math.max(registerRetryAt, SystemClock.elapsedRealtime() + r.retryMs);
            status = "Could not register (HTTP " + r.code + ")";
            return false;
        }
        JSONObject o = new JSONObject(r.body);
        String id = o.optString("id", ""), secret = o.optString("secret", "");
        if (id.isEmpty() || secret.isEmpty()) { status = "Could not register (bad reply)"; return false; }
        registerRetryAt = 0;
        displayName = o.optString("display_name", "");
        clampInterval(o.optInt("interval_s", intervalS));
        SharedPreferences p = prefs();
        if (p != null) p.edit().putString("id", id).putString("secret", secret).putString("displayName", displayName).apply();
        Control.event("live-map", "registered as " + displayName);
        // A nickname chosen before (or kept across a reset) is applied to the new identity.
        String name = p == null ? "" : p.getString("name", "");
        if (!name.isEmpty()) rename(name);
        return true;
    }

    private static void send(long now) throws Exception {
        String[] auth = credentials();
        if (auth == null) { if (!register()) return; auth = credentials(); if (auth == null) return; }
        JSONArray events = new JSONArray();
        // A prefix of the queue (what was sent is popped from the front), with at most RAIDS_PER_BATCH raids:
        // the server refuses raids past that in one request.
        synchronized (LOCK) {
            int raids = 0;
            for (JSONObject e : queue) {
                if (events.length() >= BATCH_MAX) break;
                if ("raid".equals(e.optString("type")) && ++raids > RAIDS_PER_BATCH) break;
                events.put(e);
            }
        }
        if (events.length() == 0) return;
        JSONObject body = new JSONObject().put("v", 1).put("sent_at", System.currentTimeMillis() / 1000).put("app_version", appVersion()).put("events", events);
        Response r = request("POST", "/v1/events", auth[1], body);
        if (r.code == 401) {                              // identity deleted or unknown: start a new one
            clearCredentials();
            status = "Registering again";
            return;
        }
        if (r.code == 429 || r.code >= 500 || r.code < 0) {
            backoffMs = backoffMs == 0 ? 30_000 : Math.min(600_000, backoffMs * 2);
            backoffMs = Math.max(backoffMs, r.retryMs);
            backoffUntil = SystemClock.elapsedRealtime() + backoffMs;
            status = (r.code == 429 ? "Rate limited" : r.code < 0 ? "No connection" : "Server error " + r.code) + "; retrying in " + backoffMs / 1000 + " s";
            return;
        }
        backoffMs = 0;
        synchronized (LOCK) { for (int i = 0; i < events.length() && !queue.isEmpty(); i++) queue.pollFirst(); }  // sent or refused: never resent
        if (r.code != 202 && r.code != 200) { status = "Server refused the update (HTTP " + r.code + ")"; nextSendAt = now + intervalS * 1000L; return; }
        JSONObject o = new JSONObject(r.body);
        if (!o.optBoolean("accept", true)) {
            serverMessage = o.isNull("message") ? null : o.optString("message", null);
            stoppedByServer = true;
            ShundoSniper.stopForSharing(unavailable());
            Control.event("live-map", "server stopped sharing: " + serverMessage);
            synchronized (LOCK) { queue.clear(); }
            return;
        }
        clampInterval(o.optInt("interval_s", intervalS));
        serverTakesRaids = o.optBoolean("raids", false);
        lastSentAt = System.currentTimeMillis();
        nextSendAt = now + intervalS * 1000L;
        if (ready() && sharing) linkDiscord(auth[1], now);
        int rejected = o.optInt("rejected", 0);
        if (rejected > 0) Control.event("live-map", "batch of " + events.length() + ": accepted " + o.optInt("accepted", 0) + ", rejected " + rejected);
        if (enabled) status = sharing ? "Sharing" + (rejected > 0 ? " (" + rejected + " not accepted)" : "") : "Paused: the location override is off";
    }

    /** Signed in to Shiny Sniper: the server shows this trainer under the Discord name (once per run and token). */
    private static void linkDiscord(String secret, long now) {
        String t = SniperAccess.feedToken(Control.application());
        // A new sign-in can fix a stale token right away, but the server's throttle covers the install.
        if (t.isEmpty() || t.equals(discordLinked) || now < discordThrottleUntil
                || (t.equals(discordAttempted) && now < discordRetryAt)) return;
        discordAttempted = t;
        try {
            Response r = request("POST", "/v1/me/discord", secret, new JSONObject().put("sniper_token", t));
            if (r.code == 200) {
                discordLinked = t;
                discordRetryAt = discordThrottleUntil = 0;
                // Reassigning a previously linked install requires a report under the new account.
                requestReport();
                displayName = new JSONObject(r.body).optString("display_name", displayName);
                SharedPreferences p = prefs();
                if (p != null) p.edit().putString("displayName", displayName).apply();
                Control.event("live-map", "shown as " + displayName);
            } else {
                // A 404 is an unknown token, never a successful link. Bound retries per Live identity.
                long repliedAt = SystemClock.elapsedRealtime();
                discordThrottleUntil = repliedAt + Math.max(r.retryMs, r.code == 429 ? 10 * 60_000L : 0);
                discordRetryAt = Math.max(discordThrottleUntil, repliedAt + 10 * 60_000L);
            }
        } catch (Exception e) { discordRetryAt = now + 10 * 60_000L; }
    }

    private static void rename(String name) throws Exception {
        String[] auth = credentials();
        if (auth == null) return;
        JSONObject body = new JSONObject().put("name", name.isEmpty() ? JSONObject.NULL : name);
        Response r = request("PATCH", "/v1/me", auth[1], body);
        if (r.code == 200) {
            displayName = new JSONObject(r.body).optString("display_name", displayName);
            SharedPreferences p = prefs();
            if (p != null) p.edit().putString("displayName", displayName).apply();
        } else throw new java.io.IOException("HTTP " + r.code);
    }

    private static final class Response { int code; long retryMs; String body = ""; }

    private static Response request(String method, String path, String secret, JSONObject body) {
        Response out = new Response();
        HttpURLConnection http = null;
        try {
            http = (HttpURLConnection) new URL(SERVER + path).openConnection();
            http.setConnectTimeout(15_000); http.setReadTimeout(20_000);
            http.setRequestMethod(method);  // Android's HttpURLConnection (OkHttp) accepts PATCH
            http.setRequestProperty("User-Agent", "PGRazor-Live");
            http.setRequestProperty("Accept", "application/json");
            if (secret != null) http.setRequestProperty("Authorization", "Bearer " + secret);
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                http.setDoOutput(true);
                http.setRequestProperty("Content-Type", "application/json");
                http.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = http.getOutputStream()) { os.write(bytes); }
            }
            out.code = http.getResponseCode();
            out.retryMs = SniperSharing.retryAfter(http.getHeaderField("Retry-After"));
            InputStream in = out.code >= 400 ? http.getErrorStream() : http.getInputStream();
            if (in != null) try (InputStream stream = in) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192]; int n;
                while ((n = stream.read(buffer)) != -1) { if (bytes.size() + n > 64 * 1024) break; bytes.write(buffer, 0, n); }
                out.body = bytes.toString("UTF-8");
            }
        } catch (Exception e) {
            out.code = -1;
        } finally { if (http != null) http.disconnect(); }
        return out;
    }

    // --- Helpers ------------------------------------------------------------------------------------

    private static JSONObject event(String type) throws Exception {
        byte[] id = new byte[8]; random.nextBytes(id);
        StringBuilder eid = new StringBuilder();
        for (byte b : id) eid.append(String.format(Locale.US, "%02x", b));
        return new JSONObject().put("eid", eid.toString()).put("type", type).put("ts", System.currentTimeMillis() / 1000);
    }

    private static void enqueue(JSONObject e) {
        synchronized (LOCK) {
            while (queue.size() >= QUEUE_MAX) queue.pollFirst();
            queue.addLast(e);
        }
    }

    private static void clampInterval(int s) { intervalS = Math.max(10, Math.min(300, s)); }
    private static double round6(double v) { return Math.round(v * 1e6) / 1e6; }
    private static String appVersion() { String v = BuildVersion.NAME; return v.length() > 32 ? v.substring(0, 32) : v; }

    private static double meters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6_371_000, p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    private static void clearCredentials() {
        SharedPreferences p = prefs();
        if (p != null) p.edit().remove("id").remove("secret").remove("displayName").apply();
        displayName = "";
        discordLinked = discordAttempted = ""; discordRetryAt = discordThrottleUntil = 0;
        registerRetryAt = 0;
    }

    private static void setEnabled(boolean on) {
        SharedPreferences p = prefs();
        if (p != null) p.edit().putBoolean("enabled", on).apply();
        enabled = on;
        if (on) requestReport();
        else {
            reportRequested.set(false);
            ShundoSniper.stopForSharing(unavailable());
        }
    }

    private static String statusLine() {
        String s = status;
        if (enabled && !stoppedByServer && lastSentAt > 0) {
            long ago = Math.max(0, (System.currentTimeMillis() - lastSentAt) / 1000);
            s += " · last update " + (ago < 60 ? ago + " s" : ago / 60 + " min") + " ago";
        }
        String name = displayName;
        return name.isEmpty() ? s : s + "\nShown as " + name;
    }

    // --- Dialog -------------------------------------------------------------------------------------

    static final String CONSENT =
        "Sent to live.faustusfoundry.com while the location override is on:\n"
        + "• your spoofed position (every ~15 s) and current activity\n"
        + "• your catches and wild/scanned encounters (species, form, shiny, IVs, CP, level, encounter type, place), except reward encounters\n"
        + "• raids at gyms on your map (gym, place, tier, boss, times) and Auto-Raid lobby sizes, for the Hot raids list\n"
        + "• wild Pokémon you come across (species, IVs, place and encounter ID, nothing about you) are shared with Shiny Sniper users\n\n"
        + "Never sent: your real location, game account, trainer name or device ID. You appear anonymous unless you "
        + "set a nickname or sign in to Shiny Sniper with Discord, which shows your Discord name. "
        + "Only the PGRazor developer sees the map. Catches are kept 7 days.";

    static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        tick();
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView about = new TextView(ui);
        about.setText("Shows your spoofed position and catches on the PGRazor live map. Needed for Shiny Sniper.");
        body.addView(about);
        CheckBox share = new CheckBox(ui); share.setText("Share on the live map"); share.setChecked(enabled); body.addView(share);
        TextView state = new TextView(ui); state.setText(statusLine()); body.addView(state);
        EditText name = new EditText(ui); name.setHint("Nickname (optional)"); name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT);
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(24)});
        SharedPreferences p = prefs();
        name.setText(p == null ? "" : p.getString("name", ""));
        body.addView(name);
        Button saveName = new Button(ui); saveName.setText("Save nickname"); body.addView(saveName);
        Button delete = new Button(ui); delete.setText("Delete my data"); body.addView(delete);
        TextView privacy = new TextView(ui); privacy.setText(CONSENT); privacy.setTextSize(12); body.addView(privacy);

        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Live map sharing").setView(scroll).setPositiveButton("Close", null).create();
        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            if (!dialog.isShowing()) return;
            state.setText(statusLine());
            state.postDelayed(refresh[0], 1000);
        };
        share.setOnClickListener(v -> {
            if (!share.isChecked()) {
                if (!ShundoSniper.runningOrPending()) { setEnabled(false); state.setText(statusLine()); return; }
                share.setChecked(true);
                AlertDialog confirm = new AlertDialog.Builder(ui).setTitle("Turn off Live map sharing?")
                    .setMessage("This stops Shiny Sniper.")
                    .setPositiveButton("Turn off", (d, w) -> { setEnabled(false); share.setChecked(false); state.setText(statusLine()); })
                    .setNegativeButton("Cancel", null).create();
                DialogLifecycle.bind(activity, confirm, null);
                confirm.setOnShowListener(d -> { Theme.chrome(confirm); Theme.card(confirm); });
                confirm.show();
                return;
            }
            share.setChecked(false);  // only the consent screen turns it on
            AlertDialog consent = Theme.builder(ui).setTitle("Share on the live map?").setMessage(CONSENT)
                .setPositiveButton("Share", (d, w) -> {
                    // Only an explicit re-enable in Live settings retries a server pause.
                    stoppedByServer = false; serverMessage = null;
                    answerNotice(true); share.setChecked(true); state.setText(statusLine());
                })
                .setNegativeButton("Cancel", null).create();
            DialogLifecycle.bind(activity, consent, null);
            consent.setOnShowListener(d -> { Theme.chrome(consent); Theme.card(consent); });
            consent.show();
        });
        saveName.setOnClickListener(v -> {
            String value = name.getText().toString().trim();
            SharedPreferences store = prefs();
            if (store != null) store.edit().putString("name", value).apply();
            new Thread(() -> {
                String result;
                try { if (credentials() == null) result = "Saved; used once sharing starts"; else { rename(value); result = "Nickname saved"; } }
                catch (Exception e) { result = "Could not save the nickname (" + e.getMessage() + ")"; }
                final String shown = result;
                state.post(() -> android.widget.Toast.makeText(activity, shown, android.widget.Toast.LENGTH_SHORT).show());
            }, "pgrazor-live-name").start();
        });
        delete.setOnClickListener(v -> {
            AlertDialog confirm = Theme.builder(ui).setTitle("Delete my live map data?")
                .setMessage("Stops Shiny Sniper, turns sharing off and deletes your data from the server.")
                .setPositiveButton("Delete", (d, w) -> {
                    setEnabled(false); share.setChecked(false);
                    new Thread(() -> {
                        String[] auth = credentials();
                        Response r = auth == null ? null : request("DELETE", "/v1/me", auth[1], null);
                        boolean ok = r == null || r.code == 200 || r.code == 401;
                        if (ok) { clearCredentials(); synchronized (LOCK) { queue.clear(); } }
                        String shown = ok ? "Live map data deleted" : "Could not reach the server; try again later";
                        state.post(() -> android.widget.Toast.makeText(activity, shown, android.widget.Toast.LENGTH_SHORT).show());
                    }, "pgrazor-live-delete").start();
                })
                .setNegativeButton("Cancel", null).create();
            DialogLifecycle.bind(activity, confirm, null);
            confirm.setOnShowListener(d -> { Theme.chrome(confirm); Theme.card(confirm); });
            confirm.show();
        });
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog);
            Theme.card(dialog);
            refresh[0].run();
        });
        dialog.show();
    }
}
