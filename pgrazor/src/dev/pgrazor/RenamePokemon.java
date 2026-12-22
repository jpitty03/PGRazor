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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Rename Pokémon: reads the storage once, shows the new names, then renames one Pokémon at a time through the
 * game. The names before are kept per account, so they can be put back. Settings live only for the session.
 */
public final class RenamePokemon {
    private RenamePokemon() {}
    private static final String FILE = "pgrazor-renamed-pokemon.json";
    private static final Object LOCK = new Object();
    private static final long RANKS_TIMEOUT_MS = 60000;
    private static final int RANKS_AT_ONCE = 40;  // rename_policy.h kMaxRanks

    enum Phase { IDLE, READING, RANKING, READY, RUNNING }
    enum Scope {
        TAG("Tagged Pokémon"), DAY("Caught in the last 24 hours"), WEEK("Caught in the last 7 days"), ALL("All Pokémon");
        final String label;
        Scope(String label) { this.label = label; }
        long since(long now) { return this == DAY ? now - 86400000L : this == WEEK ? now - 7 * 86400000L : 0; }
    }

    private static final java.util.concurrent.atomic.AtomicLong NEXT_TOKEN = new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
    /** A new number for a command on slot 32, also for {@link CleanupPokemon} and {@link TrainerProgress}. */
    static long token() { return NEXT_TOKEN.incrementAndGet(); }
    private static final String OTHER_BUSY = "Storage clean-up is working. Wait for it, or stop it first.";
    private static Phase phase = Phase.IDLE;
    private static String status = "";
    private static String template = RenamePlan.TEMPLATES[0], tagName = "";
    private static Scope scope = Scope.TAG;
    private static boolean keepOwn = true;
    private static List<PokemonDump.Entry> chosen = Collections.emptyList();
    private static List<RenamePlan.Item> plan = Collections.emptyList();
    private static final Map<String, int[]> ranks = new HashMap<>();
    private static long ranksToken, ranksAt; private static int ranksPart;
    private static RenameRun run;
    private static boolean undoing;
    private static File file;
    private static RenameLog log;

    /** Polled by the transport daemon (slot 32): one rename, rank or clean-up tag command, else empty. */
    public static String renameConfig() {
        String own = command();
        if (own.isEmpty()) own = CleanupPokemon.config();
        return own.isEmpty() ? TrainerProgress.config() : own;
    }
    private static String command() {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            if (phase == Phase.RANKING) {
                if (now - ranksAt < RANKS_TIMEOUT_MS) return ranksCommand();
                idle("The game did not send the PvP ranks. Keep it open on the map and try again.");
            }
            if (phase != Phase.RUNNING) return "";
            String command = run.command(now);
            if (!run.active()) ended();
            return command;
        }
    }
    /** Also true while a stopped run waits for its last answer. */
    public static boolean running() { synchronized (LOCK) { return phase == Phase.RUNNING; } }

    /** Account change or restart: nothing of the old account may be renamed. */
    public static void reset() {
        CleanupPokemon.reset();
        synchronized (LOCK) { idle(""); run = null; file = null; log = null; ranks.clear(); tagName = ""; }
    }

    public static void publish(String detail) {
        CleanupPokemon.publish(detail);
        try {
            JSONObject event = new JSONObject(detail);
            long token = event.getLong("token"); int number = event.getInt("number"); String result = event.getString("result");
            synchronized (LOCK) {
                if ("ranks".equals(result)) { ranks(token, number, event.getJSONObject("ranks")); return; }
                if (phase == Phase.RANKING && token == ranksToken) { idle(event.optString("message")); return; }
                if (phase != Phase.RUNNING) return;
                RenamePlan.Item gone = undoing && "skipped".equals(result) && token == run.token && number < run.items.size() ? run.items.get(number) : null;
                run.answer(token, number, result, event.optString("message"), System.currentTimeMillis());
                if (gone != null) { log.forget(gone.id); save(); }
                if (!run.active()) ended();
            }
        } catch (JSONException ignored) { }
    }

    static Phase phase() { synchronized (LOCK) { return phase; } }
    static String status() { synchronized (LOCK) { return phase == Phase.RUNNING ? run.summary() : status; } }
    static List<RenamePlan.Item> plan() { synchronized (LOCK) { return plan; } }
    static String template() { synchronized (LOCK) { return template; } }
    static Scope scope() { synchronized (LOCK) { return scope; } }
    static String tag() { synchronized (LOCK) { return tagName; } }
    static boolean keepOwn() { synchronized (LOCK) { return keepOwn; } }
    static boolean busy() { synchronized (LOCK) { return phase == Phase.READING || phase == Phase.RANKING || phase == Phase.RUNNING; } }
    /** A changed choice makes the old preview wrong. */
    static void choose(String newTemplate, Scope newScope, String newTag, boolean keep) {
        synchronized (LOCK) {
            if (busy() || newTemplate.equals(template) && newScope == scope && newTag.equals(tagName) && keep == keepOwn) return;
            template = newTemplate; scope = newScope; tagName = newTag; keepOwn = keep; idle("");
        }
    }
    static int undoCount(Context context) { synchronized (LOCK) { return log(context).size(); } }

    static void preview(Context context) {
        String wrong = RenamePlan.problem(template());
        final String tag; final Scope where; final boolean keep; boolean other = CleanupPokemon.busy();
        synchronized (LOCK) {
            if (busy()) return;
            if (other) { idle(OTHER_BUSY); return; }
            if (wrong == null && scope == Scope.TAG && tagName.isEmpty()) wrong = "Enter a tag name, or choose other Pokémon.";
            if (wrong != null) { idle(wrong); return; }
            log(context); tag = tagName; where = scope; keep = keepOwn;
            idle("Reading your storage. Keep the game open on the map or in storage."); phase = Phase.READING;
        }
        String refused = PokemonDumpSettings.read(context, new PokemonDumpSettings.Reader() {
            public void read(List<PokemonDump.Entry> bag, JSONArray tags) { choosePokemon(bag, tags, tag, where, keep); }
            public void failed(String why) { synchronized (LOCK) { if (phase == Phase.READING) idle(why); } }
        });
        if (refused != null) synchronized (LOCK) { idle(refused); }
    }
    private static void choosePokemon(List<PokemonDump.Entry> bag, JSONArray tags, String tag, Scope where, boolean keep) {
        synchronized (LOCK) {
            if (phase != Phase.READING || log == null) return;
            String id = null;
            if (where == Scope.TAG) {
                if (tags == null) { idle("The game did not send your tags. Open Pokémon storage once, then try again."); return; }
                for (int i = 0; i < tags.length() && id == null; i++) {
                    JSONObject t = tags.optJSONObject(i);
                    if (t != null && plain(t.optString("name")).equals(plain(tag))) id = t.optString("id");
                }
                if (id == null) { idle("There is no tag “" + tag + "”. Create it in Pokémon storage first."); return; }
            }
            chosen = RenamePlan.scope(bag, id, where.since(System.currentTimeMillis()), keep, log.names());
            ranks.clear();
            if (RenamePlan.needsRanks(template) && !chosen.isEmpty()) {
                phase = Phase.RANKING; ranksToken = token(); ranksPart = 0; ranksAt = System.currentTimeMillis();
                status = "Reading PvP ranks: 0 of " + chosen.size();
            } else ready();
        }
    }
    private static String plain(String tag) { String t = tag.trim(); return (t.startsWith("#") ? t.substring(1).trim() : t).toLowerCase(java.util.Locale.ROOT); }

    private static String ranksCommand() {
        StringBuilder out = new StringBuilder("R|" + ranksToken + "|" + ranksPart + "|");
        int from = ranksPart * RANKS_AT_ONCE;
        for (int i = from; i < Math.min(chosen.size(), from + RANKS_AT_ONCE); i++) out.append(i > from ? "," : "").append(RenamePlan.id(chosen.get(i)));
        return out.toString();
    }
    private static void ranks(long token, int number, JSONObject rows) {
        if (phase != Phase.RANKING || token != ranksToken || number != ranksPart) return;
        for (java.util.Iterator<String> i = rows.keys(); i.hasNext();) {
            String id = i.next(); JSONArray r = rows.optJSONArray(id);
            if (r != null) ranks.put(id, new int[]{r.optInt(0), r.optInt(1)});
        }
        ranksPart++; ranksAt = System.currentTimeMillis();
        int read = ranksPart * RANKS_AT_ONCE;
        if (read >= chosen.size()) ready(); else status = "Reading PvP ranks: " + read + " of " + chosen.size();
    }
    private static void ready() {
        plan = RenamePlan.items(template, chosen, ranks);
        int left = chosen.size() - plan.size();
        phase = plan.isEmpty() ? Phase.IDLE : Phase.READY;
        status = chosen.isEmpty() ? "No Pokémon match this choice."
            : (plan.isEmpty() ? "Nothing to rename." : plan.size() + (plan.size() == 1 ? " new name." : " new names."))
            + (left > 0 ? " " + left + " stay as they are (same name, or a part is unknown)." : "");
        chosen = Collections.emptyList();
    }

    static void start(Context context) {
        if (CleanupPokemon.busy()) return;
        synchronized (LOCK) { if (phase == Phase.READY) begin(context, plan, false); }
    }
    static void undo(Context context) {
        if (CleanupPokemon.busy()) { synchronized (LOCK) { status = OTHER_BUSY; } return; }
        synchronized (LOCK) { if (!busy() && log(context).size() > 0) begin(context, log.undo(), true); }
    }
    private static void begin(Context context, List<RenamePlan.Item> items, boolean back) {
        log(context);
        run = new RenameRun(token(), items, item -> { log.add(item); save(); });
        undoing = back; phase = Phase.RUNNING; plan = Collections.emptyList();
    }
    static void stop() {
        synchronized (LOCK) {
            if (phase != Phase.RUNNING) { if (busy()) idle("Stopped."); return; }
            run.stop();
            if (!run.active()) idle(run.summary());
        }
    }
    private static void ended() {
        RenamePlan.Item unsure = run.unsure();
        if (unsure != null && !undoing) { log.maybe(unsure); save(); }
        idle(run.summary());
    }
    private static void idle(String text) {
        phase = Phase.IDLE; status = text; chosen = Collections.emptyList(); plan = Collections.emptyList();
    }

    private static RenameLog log(Context context) {
        if (log != null) return log;
        file = AccountProfiles.ownFile(context.getApplicationContext(), FILE);
        try { log = RenameLog.read(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8)); }
        catch (IOException | JSONException none) { log = new RenameLog(); }
        return log;
    }
    private static void save() {
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream out = null;
        try {
            out = atomic.startWrite(); out.write(log.text().getBytes(StandardCharsets.UTF_8)); atomic.finishWrite(out);
        } catch (IOException | JSONException e) {
            if (out != null) atomic.failWrite(out);
            Control.event("rename-log", "not saved: " + e.getMessage());
        }
    }
}
