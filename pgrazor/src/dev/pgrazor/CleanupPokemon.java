package dev.pgrazor;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Storage clean-up: finds spare Pokémon and puts a tag on them in the game. It never transfers: the player looks
 * at the tag in storage and decides. The tagged ones are kept per account, so the tag can be taken off again.
 * It shares transport slot 32 and the PvP rank answers with {@link RenamePokemon}, so only one of them works at a time.
 */
public final class CleanupPokemon {
    private CleanupPokemon() {}
    /** One word, so that "#PGRcleanup" finds it in the storage search. */
    static final String TAG = "PGRcleanup";
    static final String OTHER_BUSY = "Rename Pokémon is working. Wait for it, or stop it first.";
    private static final String FILE = "pgrazor-cleanup-tags.json";
    private static final Object LOCK = new Object();
    private static final long RANKS_TIMEOUT_MS = 60000;

    enum Phase { IDLE, READING, RANKING, READY, RUNNING }

    private static volatile Phase phase = Phase.IDLE;
    private static String status = "";
    private static int keep = 2, maxIv = 80, pvp = 50;
    private static CleanupPlan.Result result;
    private static List<CleanupPlan.Group> groups = Collections.emptyList();
    private static final Set<CleanupPlan.Group> off = new HashSet<>();
    private static final Map<String, int[]> ranks = new HashMap<>();
    private static long ranksToken, ranksAt; private static int ranksPart;
    private static CleanupRun run;
    private static File file;
    /** Pokémon that got the tag, or may have got it when a run ended without an answer. */
    private static Set<String> tagged;

    /** Polled by the transport daemon (slot 32) when there is no rename command. */
    static String config() {
        if (phase != Phase.RANKING && phase != Phase.RUNNING) return "";
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            if (phase == Phase.RANKING) {
                if (now - ranksAt < RANKS_TIMEOUT_MS) return ranksCommand();
                idle("The game did not send the PvP ranks. Keep it open on the map and try again.");
            }
            if (phase != Phase.RUNNING) return "";
            String command = run.command(now, TAG);
            if (!run.active()) idle(run.summary());
            return command;
        }
    }
    static void reset() {
        synchronized (LOCK) { idle(""); run = null; file = null; tagged = null; ranks.clear(); }
    }
    static void publish(String detail) {
        try {
            JSONObject event = new JSONObject(detail);
            long token = event.getLong("token"); int number = event.getInt("number"); String answer = event.getString("result");
            synchronized (LOCK) {
                if (phase == Phase.RANKING && token == ranksToken) {
                    if ("ranks".equals(answer)) ranks(number, event.getJSONObject("ranks")); else idle(event.optString("message"));
                } else if (phase == Phase.RUNNING && !"ranks".equals(answer)) {
                    run.answer(token, number, answer, event.optInt("changed"), event.optString("message"), System.currentTimeMillis());
                    if (!run.active()) idle(run.summary());
                }
            }
        } catch (JSONException ignored) { }
    }

    static Phase phase() { return phase; }
    static boolean running() { return phase == Phase.RUNNING; }
    static boolean busy() { Phase p = phase; return p == Phase.READING || p == Phase.RANKING || p == Phase.RUNNING; }
    static String status() { synchronized (LOCK) { return phase == Phase.RUNNING ? run.summary() : status; } }
    static int keep() { return keep; }
    static int maxIv() { return maxIv; }
    static int pvp() { return pvp; }
    static List<CleanupPlan.Group> groups() { synchronized (LOCK) { return groups; } }
    static String keptLine() { synchronized (LOCK) { return result == null ? "" : result.keptLine(); } }
    static int taggedCount(Context context) { synchronized (LOCK) { return tagged(context).size(); } }

    /** A changed choice makes the old list wrong. */
    static void choose(int newKeep, int newMaxIv, int newPvp) {
        synchronized (LOCK) {
            if (busy() || newKeep == keep && newMaxIv == maxIv && newPvp == pvp) return;
            keep = newKeep; maxIv = newMaxIv; pvp = newPvp; idle("");
        }
    }
    static boolean chosen(CleanupPlan.Group g) { synchronized (LOCK) { return !off.contains(g); } }
    static void choose(CleanupPlan.Group g, boolean on) { synchronized (LOCK) { if (phase == Phase.READY) { if (on) off.remove(g); else off.add(g); } } }
    static List<String> chosenIds() {
        synchronized (LOCK) {
            List<String> ids = new ArrayList<>();
            for (CleanupPlan.Group g : groups) if (!off.contains(g)) for (PokemonDump.Entry e : g.spare) ids.add(RenamePlan.id(e));
            return ids;
        }
    }

    static void find(Context context) {
        boolean other = RenamePokemon.busy();
        synchronized (LOCK) {
            if (busy()) return;
            idle(other ? OTHER_BUSY : "Reading your storage. Keep the game open on the map or in storage.");
            if (other) return;
            tagged(context); phase = Phase.READING;
        }
        String refused = PokemonDumpSettings.read(context, new PokemonDumpSettings.Reader() {
            public void read(List<PokemonDump.Entry> bag, JSONArray tags) { choosePokemon(bag); }
            public void failed(String why) { synchronized (LOCK) { if (phase == Phase.READING) idle(why); } }
        });
        if (refused != null) synchronized (LOCK) { idle(refused); }
    }
    private static void choosePokemon(List<PokemonDump.Entry> bag) {
        synchronized (LOCK) {
            if (phase != Phase.READING) return;
            result = CleanupPlan.spare(bag, keep, maxIv); ranks.clear();
            if (pvp > 0 && !result.spare.isEmpty()) {
                phase = Phase.RANKING; ranksToken = RenamePokemon.token(); ranksPart = 0; ranksAt = System.currentTimeMillis();
                status = "Reading PvP ranks: 0 of " + result.spare.size();
            } else ready();
        }
    }
    private static String ranksCommand() {
        StringBuilder out = new StringBuilder("R|" + ranksToken + "|" + ranksPart + "|");
        int from = ranksPart * CleanupRun.AT_ONCE;
        for (int i = from; i < Math.min(result.spare.size(), from + CleanupRun.AT_ONCE); i++) out.append(i > from ? "," : "").append(RenamePlan.id(result.spare.get(i)));
        return out.toString();
    }
    private static void ranks(int number, JSONObject rows) {
        if (number != ranksPart) return;
        for (java.util.Iterator<String> i = rows.keys(); i.hasNext();) {
            String id = i.next(); JSONArray r = rows.optJSONArray(id);
            if (r != null) ranks.put(id, new int[]{r.optInt(0), r.optInt(1)});
        }
        ranksPart++; ranksAt = System.currentTimeMillis();
        int read = ranksPart * CleanupRun.AT_ONCE;
        if (read >= result.spare.size()) ready(); else status = "Reading PvP ranks: " + read + " of " + result.spare.size();
    }
    private static void ready() {
        CleanupPlan.keepRanks(result, ranks, pvp);
        groups = CleanupPlan.groups(result.spare); int n = result.spare.size();
        phase = n == 0 ? Phase.IDLE : Phase.READY;
        status = n == 0 ? "No spare Pokémon with these choices." : n + (n == 1 ? " spare Pokémon" : " spare Pokémon of " + groups.size() + (groups.size() == 1 ? " kind" : " kinds")) + ". Turn off what you want to leave alone.";
    }

    static void start(Context context) { List<String> ids = chosenIds(); if (phase == Phase.READY && !ids.isEmpty()) begin(context, ids, true); }
    static void undo(Context context) {
        List<String> ids; synchronized (LOCK) { ids = new ArrayList<>(tagged(context)); }
        if (!busy() && !ids.isEmpty()) begin(context, ids, false);
    }
    private static void begin(Context context, List<String> ids, boolean add) {
        boolean other = RenamePokemon.busy();
        synchronized (LOCK) {
            if (busy()) return;
            if (other) { status = OTHER_BUSY; return; }
            Set<String> log = tagged(context);
            idle("");
            run = new CleanupRun(RenamePokemon.token(), ids, add, new CleanupRun.Listener() {
                public void sending(List<String> now) { if (add) { log.addAll(now); save(log); } }
                public void done(List<String> now) { if (!add) { log.removeAll(now); save(log); } }
            });
            phase = Phase.RUNNING;
        }
    }
    static void stop() {
        synchronized (LOCK) {
            if (phase != Phase.RUNNING) { if (busy()) idle("Stopped."); return; }
            run.stop();
            if (!run.active()) idle(run.summary());
        }
    }
    private static void idle(String text) {
        phase = Phase.IDLE; status = text; groups = Collections.emptyList(); off.clear(); result = null;
    }

    private static Set<String> tagged(Context context) {
        if (tagged != null) return tagged;
        file = AccountProfiles.ownFile(context.getApplicationContext(), FILE);
        tagged = new LinkedHashSet<>();
        try {
            JSONArray ids = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8)).getJSONArray("tagged");
            for (int i = 0; i < ids.length(); i++) tagged.add(ids.getString(i));
        } catch (IOException | JSONException none) { /* nothing tagged yet */ }
        return tagged;
    }
    private static void save(Set<String> ids) {
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream out = null;
        try {
            out = atomic.startWrite(); out.write(new JSONObject().put("version", 1).put("tagged", new JSONArray(ids)).toString().getBytes(StandardCharsets.UTF_8)); atomic.finishWrite(out);
        } catch (IOException | JSONException e) {
            if (out != null) atomic.failWrite(out);
            Control.event("cleanup-log", "not saved: " + e.getMessage());
        }
    }
}
