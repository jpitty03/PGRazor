package dev.pgrazor;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Friends automation: add friends from a pasted list of friend codes or from the PGRazor friend code pool,
 * accept incoming friend requests, and share this account's own code with the pool.
 *
 * <p>Native (friends.cpp) runs one action per slot-12 command ({@code F1|token|enabled|op|arg}) through the
 * game's own friend service; this class keeps the queue and waits a few seconds between requests. The pool
 * lives on the PGRazor Live server ({@link FriendPool}) behind the Shiny Sniper Discord sign-in, and taking
 * codes from it requires sharing your own. Everything here is device-local: the share choice is consent tied to
 * the Discord sign-in, so it is not part of the settings backup.
 */
public final class Friends {
    private Friends() {}

    static final int MY_CODE = 1, ADD = 2, ACCEPT = 3, LIST = 4, REMOVE = 5;
    private static final Object LOCK = new Object();
    private static final String PREFS = "pgrazor-friends-v1";
    private static final int MAX_CODES = 200, POOL_BATCH = 25, ACCEPT_MAX = 50;
    private static final long SHARE_EVERY_MS = 3L * 24 * 3600 * 1000, SHARE_RETRY_MS = 10L * 60 * 1000,
        // Requests are looked for every 5 minutes; a check that fails or gets no answer is retried after 1 (it
        // used to wait 30 minutes either way, so requests seemed to be accepted only after a toggle).
        ACCEPT_EVERY_MS = 5L * 60 * 1000, ACCEPT_RETRY_MS = 60_000, ACK_TIMEOUT_MS = 90_000, RUN_LIMIT_MS = 60L * 60 * 1000;
    private static final String IDLE_MESSAGE = "";
    private static final Pattern CODE = Pattern.compile("(?<!\\d)(\\d{4})[ \\t-]?(\\d{4})[ \\t-]?(\\d{4})(?!\\d)");
    private static final Random random = new Random();

    // Saved on this device.
    private static boolean loaded, share, autoAccept;
    private static int pruneInactive = 30, pruneBelow = 2;           // days inactive (0 off, 8, 30); level below (0 off, 2..4 hearts)
    static final int[] INACTIVE_CHOICES = {0, 8, 30}, BELOW_CHOICES = {0, 2, 3, 4};
    static final String[] LEVELS = {"New", "Good", "Great", "Ultra", "Best", "Forever"};
    private static final Set<String> shared = new LinkedHashSet<>();  // own codes this device put in the pool
    private static long sharedAtWall;                                 // when a code was last confirmed shared
    private static String current = "";                               // the signed-in game account's code, this session

    // A run (pasted codes or a pool batch).
    private static final ArrayDeque<String> queue = new ArrayDeque<>();
    private static boolean running, stopping, fromPool, needCode, fetching, refetched;
    private static long deadline, nextAt, sent, skipped, failed, accepted, removed;
    private enum Mode { ADDING, SCANNING, REMOVING }
    private static Mode mode = Mode.ADDING;
    private static boolean scanIssued;
    private static final List<Row> rows = new ArrayList<>();         // the last scan, for Prune
    private static final java.util.Map<String, String> removeNames = new java.util.HashMap<>();
    private static int errorsInRow;
    private static String phase = "idle", message = IDLE_MESSAGE, shareNote = "";

    // The command native is working on (0 = none).
    private static long nextToken = Math.max(1, System.currentTimeMillis());
    private static long cmdToken, cmdSince;
    private static int cmdOp;
    private static String cmdArg = "";
    private static boolean cmdEnabled, cmdForRun;
    private static long shareTryAt, acceptAt;

    // --- Settings ---------------------------------------------------------------------------------------

    private static SharedPreferences prefs() {
        Context app = Control.application();
        return app == null ? null : app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void load() {
        if (loaded) return;
        SharedPreferences p = prefs();
        if (p == null) return;
        synchronized (LOCK) {
            if (loaded) return;
            loaded = true;
            share = p.getBoolean("share", false);
            autoAccept = p.getBoolean("autoAccept", false);
            pruneInactive = pick(INACTIVE_CHOICES, (int) p.getLong("pruneInactive", 30), 30);
            pruneBelow = pick(BELOW_CHOICES, (int) p.getLong("pruneBelow", 2), 2);
            sharedAtWall = p.getLong("sharedAt", 0);
            shared.clear();
            for (String c : p.getString("shared", "").split(",")) if (validCode(c)) shared.add(c);
        }
    }

    private static void save() {
        SharedPreferences p = prefs();
        if (p == null) return;
        boolean s, a; long at, inactive, below; String codes;
        synchronized (LOCK) { s = share; a = autoAccept; at = sharedAtWall; codes = String.join(",", shared); inactive = pruneInactive; below = pruneBelow; }
        p.edit().putBoolean("share", s).putBoolean("autoAccept", a).putLong("sharedAt", at).putString("shared", codes)
            .putLong("pruneInactive", inactive).putLong("pruneBelow", below).apply();
    }

    private static int pick(int[] choices, int value, int fallback) { for (int c : choices) if (c == value) return value; return fallback; }

    static boolean validCode(String code) { return code != null && code.length() == 12 && code.chars().allMatch(ch -> ch >= '0' && ch <= '9'); }

    /** Every 12-digit friend code in the text (with or without spaces or dashes), once each, in order. */
    static List<String> codesIn(String text) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (text != null) {
            Matcher m = CODE.matcher(text);
            while (m.find() && out.size() < MAX_CODES) out.add(m.group(1) + m.group(2) + m.group(3));
        }
        return new ArrayList<>(out);
    }

    static String pretty(String code) { return validCode(code) ? code.substring(0, 4) + " " + code.substring(4, 8) + " " + code.substring(8) : code; }

    public static boolean shareEnabled() { load(); synchronized (LOCK) { return share; } }
    public static boolean autoAcceptEnabled() { load(); synchronized (LOCK) { return autoAccept; } }
    static boolean codeShared() { load(); synchronized (LOCK) { return share && !shared.isEmpty(); } }

    /** Turns sharing on (needs the Discord sign-in) or off (removes this device's codes from the pool). */
    static void setShare(boolean on) {
        load();
        Context app = Control.application();
        if (on && !SniperAccess.signedIn(app)) throw new IllegalStateException("Sign in with Discord first.");
        List<String> remove = new ArrayList<>();
        synchronized (LOCK) {
            if (share == on) return;
            share = on;
            if (on) { shareTryAt = 0; shareNote = "Reading your code…"; }
            else { remove.addAll(shared); shared.clear(); sharedAtWall = 0; current = ""; shareNote = remove.isEmpty() ? "" : "Removing…"; }
        }
        save();
        if (!remove.isEmpty()) FriendPool.unshare(app, remove, ok -> { synchronized (LOCK) { shareNote = ok ? "Removed from the pool." : "Pool unreachable; your code expires in 30 days."; } });
    }

    static void setAutoAccept(boolean on) {
        load();
        synchronized (LOCK) { if (autoAccept == on) return; autoAccept = on; if (on) acceptAt = 0; }
        save();
    }

    // --- Prune ------------------------------------------------------------------------------------------

    /** One friend from a scan. level / last are the game's enum names ("" when unknown). */
    static final class Row {
        final String id, name, level, last; final long created; final boolean lucky, nick, detailed;
        Row(String id, String name, long created, String level, String last, boolean lucky, boolean nick, boolean detailed) {
            this.id = id; this.name = name; this.created = created; this.level = level; this.last = last;
            this.lucky = lucky; this.nick = nick; this.detailed = detailed;
        }
        /** Hearts: 0 new, 1 Good, 2 Great, 3 Ultra, 4 Best, 5 Forever; -1 unknown. */
        int hearts() { return level.matches("FriendshipLevel[0-5]") ? level.charAt(15) - '0' : -1; }
        /** The fewest days since they last played, from the game's range; -1 unknown. */
        int inactiveDays() {
            switch (last) {
                case "Today": return 0;
                case "Yesterday": return 1;
                case "Days2To7Ago": return 2;
                case "Days8To30Ago": return 8;
                case "MoreThan30DaysAgo": return 31;
                default: return -1;
            }
        }
        String label() {
            int h = hearts(), d = inactiveDays();
            return (name.isEmpty() ? id : name) + " · " + (h < 0 ? "?" : LEVELS[h]) + (d >= 8 ? " · " + (d > 30 ? "30+" : "8+") + " days" : "");
        }
    }

    /** Parses native's "id,name,created,level,last,lucky,nick,detailed;..." rows. */
    static List<Row> parseRows(String text) {
        List<Row> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        for (String item : text.split(";")) {
            String[] f = item.split(",", -1);
            if (f.length != 8 || f[0].isEmpty()) continue;
            long created; try { created = Long.parseLong(f[2]); } catch (NumberFormatException e) { created = 0; }
            out.add(new Row(f[0], f[1], created, f[3], f[4], f[5].equals("1"), f[6].equals("1"), f[7].equals("1")));
        }
        return out;
    }

    /**
     * True when a friend meets every rule that is on. Lucky and nicknamed friends, friends whose details could
     * not be read, and (for the level rule) friends of less than 30 days are never matched.
     */
    static boolean prunable(Row r, int inactiveDays, int below, long nowMs) {
        if (!r.detailed || r.lucky || r.nick || (inactiveDays <= 0 && below <= 0)) return false;
        if (inactiveDays > 0) { int d = r.inactiveDays(); if (d < 0 || d < inactiveDays) return false; }
        if (below > 0) {
            int h = r.hearts();
            if (h < 0 || h >= below || r.created <= 0 || nowMs - r.created < 30L * 24 * 3600 * 1000) return false;
        }
        return true;
    }

    static int pruneInactive() { load(); synchronized (LOCK) { return pruneInactive; } }
    static int pruneBelow() { load(); synchronized (LOCK) { return pruneBelow; } }
    static void setPrune(int inactive, int below) {
        load();
        synchronized (LOCK) { pruneInactive = pick(INACTIVE_CHOICES, inactive, pruneInactive); pruneBelow = pick(BELOW_CHOICES, below, pruneBelow); }
        save();
    }

    /** Friends from the last scan that the current rules match. */
    static List<Row> candidates() {
        load();
        List<Row> out = new ArrayList<>();
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            for (Row r : rows) if (prunable(r, pruneInactive, pruneBelow, now)) out.add(r);
        }
        return out;
    }

    static boolean scanned() { synchronized (LOCK) { return !rows.isEmpty() && !(running && mode == Mode.SCANNING); } }

    /** Reads the friend list with each friend's details. */
    static void startScan() {
        load();
        checkCanStart();
        synchronized (LOCK) {
            if (running || stopping) throw new IllegalStateException("Friends is already running.");
            begin(false);
            mode = Mode.SCANNING; scanIssued = false; rows.clear();
            message = "Reading friends";
        }
    }

    /** Removes these friends, one at a time. */
    static void startRemove(List<Row> chosen) {
        load();
        checkCanStart();
        synchronized (LOCK) {
            if (running || stopping) throw new IllegalStateException("Friends is already running.");
            if (chosen == null || chosen.isEmpty()) throw new IllegalArgumentException("Nothing selected.");
            begin(false);
            mode = Mode.REMOVING; removeNames.clear();
            for (Row r : chosen) { queue.add(r.id); removeNames.put(r.id, r.name.isEmpty() ? r.id : r.name); }
            message = "Removing " + chosen.size();
        }
    }

    // --- Runs ---------------------------------------------------------------------------------------------

    /** True while a run is going or a command is still being worked on. */
    public static boolean running() { synchronized (LOCK) { return running || stopping; } }
    static boolean stopPending() { synchronized (LOCK) { return stopping; } }

    private static boolean otherAutomation() {
        return EzDailies.running() || AutoRaid.running() || AutoRocket.running() || AutoMax.running() || AutoGym.running() || StampRally.running()
            || OneShotAutomation.enabled() || GiftBatchSettings.running() || BatchEvolutionSettings.enabled() || BatchShowcaseSettings.enabled() || Trade.running();
    }

    private static void checkCanStart() {
        if (!Control.giftsAllowed()) throw new IllegalStateException("Game not ready.");
        if (otherAutomation()) throw new IllegalStateException("Finish or stop the current Automation task first.");
    }

    /** Sends friend requests to every code in the pasted text. */
    static int startCodes(String text) {
        load();
        List<String> codes = codesIn(text);
        checkCanStart();
        synchronized (LOCK) {
            if (running || stopping) throw new IllegalStateException("Friends is already running.");
            codes.removeAll(shared);
            if (codes.isEmpty()) throw new IllegalArgumentException("No 12-digit codes found.");
            begin(false);
            mode = Mode.ADDING;
            queue.addAll(codes);
            message = "Adding " + codes.size();
            return codes.size();
        }
    }

    /** Takes a batch of codes from the PGRazor pool and sends friend requests to them. Needs your own code shared. */
    static void startPool() {
        load();
        Context app = Control.application();
        if (!SniperAccess.signedIn(app)) throw new IllegalStateException("Sign in with Discord first.");
        synchronized (LOCK) { if (!share) throw new IllegalStateException("Share your code first."); }
        checkCanStart();
        boolean fetchNow;
        synchronized (LOCK) {
            if (running || stopping) throw new IllegalStateException("Friends is already running.");
            begin(true);
            mode = Mode.ADDING;
            needCode = needShare();
            fetchNow = !needCode;
            message = needCode ? "Sharing your code" : "Getting codes";
        }
        if (fetchNow) fetchPool();
    }

    private static void begin(boolean pool) {
        queue.clear();
        running = true; stopping = false; fromPool = pool; needCode = false; fetching = false; refetched = false;
        sent = skipped = failed = accepted = removed = 0; errorsInRow = 0;
        phase = "running";
        deadline = SystemClock.elapsedRealtime() + RUN_LIMIT_MS; nextAt = 0;
    }

    private static void fetchPool() {
        Context app = Control.application();
        List<String> exclude;
        synchronized (LOCK) { fetching = true; exclude = new ArrayList<>(shared); }
        FriendPool.batch(app, POOL_BATCH, exclude, (codes, error) -> {
            synchronized (LOCK) {
                fetching = false;
                if (!running) return;
                if (error == FriendPool.SHARE_FIRST && !refetched) {
                    refetched = true; needCode = true; message = "Sharing your code"; return;
                }
                if (error != null) { endRun("error", error); return; }
                for (String c : codes) if (validCode(c) && !shared.contains(c)) queue.add(c);
                if (queue.isEmpty()) { endRun("done", "No new codes in the pool."); return; }
                message = "Adding " + queue.size();
            }
        });
    }

    static void stop() {
        synchronized (LOCK) {
            if (!running) return;
            running = false; queue.clear();
            if (cmdToken != 0 && cmdForRun) { stopping = true; cmdEnabled = false; phase = "stopping"; message = "Stopping…"; }
            else endRun("stopped", summary("Stopped"));
        }
    }

    /** True until this game account's own code is read and confirmed in the pool (again after 3 days). */
    private static boolean needShare() {
        return current.isEmpty() || !shared.contains(current) || System.currentTimeMillis() - sharedAtWall > SHARE_EVERY_MS;
    }

    /** Logout / account reset: forget the run and any command; the saved choices stay. */
    public static void reset() {
        synchronized (LOCK) {
            queue.clear(); running = stopping = fetching = needCode = false; cmdToken = 0; cmdForRun = false;
            phase = "idle"; message = IDLE_MESSAGE; sent = skipped = failed = accepted = removed = 0; rows.clear();
            shareTryAt = acceptAt = 0; current = ""; shareNote = "";
        }
    }

    private static void endRun(String endPhase, String text) {
        running = false; stopping = false; queue.clear(); fetching = false; needCode = false;
        phase = endPhase; message = text;
    }

    private static String summary(String head) {
        if (mode == Mode.REMOVING) return head + ": " + removed + " removed";
        if (mode == Mode.SCANNING) return head;
        return head + ": " + sent + " sent";
    }

    // --- Transport ---------------------------------------------------------------------------------------

    /** Polled by the transport (slot 12) after the other one-shot automations. Null when idle. */
    public static String config() {
        load();
        if (!loaded) return null;
        boolean ready = Control.giftsAllowed();
        boolean other = otherAutomation();
        boolean signedIn = SniperAccess.signedIn(Control.application());
        synchronized (LOCK) {
            long now = SystemClock.elapsedRealtime();
            if (cmdToken != 0) {
                if (now - cmdSince < ACK_TIMEOUT_MS) return command();
                lost();
            }
            if (stopping) { endRun("stopped", summary("Stopped")); return null; }
            if (running) {
                if (now >= deadline) { endRun("done", summary("Time limit reached")); return null; }
                if (!ready) { message = "Waiting for the game"; return null; }
                if (now < nextAt) return null;
                if (mode == Mode.SCANNING) {
                    if (scanIssued) { endRun("error", "No answer from the game"); return null; }
                    scanIssued = true;
                    return issue(LIST, "", true);
                }
                if (needCode) { needCode = false; return issue(MY_CODE, "", true); }
                if (fetching) return null;
                String next = queue.poll();
                if (next == null) { endRun("done", summary("Done") + skippedText()); return null; }
                return issue(mode == Mode.REMOVING ? REMOVE : ADD, next, true);
            }
            if (other || !ready) return null;
            if (share && signedIn && now >= shareTryAt && needShare()) {
                shareTryAt = now + SHARE_RETRY_MS;
                return issue(MY_CODE, "", false);
            }
            if (autoAccept && now >= acceptAt) {
                acceptAt = now + ACCEPT_EVERY_MS;
                return issue(ACCEPT, Integer.toString(ACCEPT_MAX), false);
            }
            return null;
        }
    }

    private static String skippedText() {
        return (skipped > 0 ? ", " + skipped + " skipped" : "") + (failed > 0 ? ", " + failed + " not sent" : "");
    }

    private static String issue(int op, String arg, boolean forRun) {
        cmdToken = nextToken = nextToken == Long.MAX_VALUE ? 1 : nextToken + 1;
        cmdOp = op; cmdArg = arg; cmdEnabled = true; cmdForRun = forRun; cmdSince = SystemClock.elapsedRealtime();
        return command();
    }

    private static String command() { return "F1|" + cmdToken + "|" + (cmdEnabled ? 1 : 0) + "|" + cmdOp + "|" + cmdArg; }

    // Native never answered (the game went to the background, or another automation took slot 12).
    private static void lost() {
        boolean forRun = cmdForRun; int op = cmdOp;
        cmdToken = 0; cmdForRun = false;
        if (op == ACCEPT && !forRun) acceptAt = SystemClock.elapsedRealtime() + ACCEPT_RETRY_MS;
        if (!forRun || !running) return;
        if (op == ADD) { failed++; nextAt = SystemClock.elapsedRealtime() + pause(); }
        if (++errorsInRow >= 3) endRun("error", "No answer from the game; stopped");
    }

    /** A "friends" event from native. */
    public static void publish(String json) {
        if (json == null) return;
        String code = null; boolean report = false;
        try {
            JSONObject e = new JSONObject(json);
            synchronized (LOCK) {
                if (cmdToken == 0 || !Long.toString(cmdToken).equals(e.optString("token"))) return;
                String ePhase = e.optString("phase"), result = e.optString("result"), text = e.optString("message");
                boolean forRun = cmdForRun && (running || stopping);
                if ("running".equals(ePhase)) {
                    if (cmdOp == ACCEPT && forRun) message = text;
                    if (cmdOp == LIST && forRun) { rows.addAll(parseRows(e.optString("rows"))); message = "Reading friends " + text; }
                    return;
                }
                if (!"done".equals(ePhase) && !"stopped".equals(ePhase) && !"error".equals(ePhase)) return;
                int op = cmdOp; String arg = cmdArg;
                cmdToken = 0; cmdForRun = false;
                if (op == MY_CODE) {
                    String own = e.optString("code");
                    if ("done".equals(ePhase) && "Success".equals(result) && validCode(own)) { code = own; current = own; }
                    else {
                        shareNote = "Couldn't read your code (" + (text.isEmpty() ? result : text) + ")";
                        if (forRun) endRun("error", shareNote);
                    }
                } else if (op == ACCEPT) {
                    accepted += Math.max(0, e.optLong("accepted", 0));
                    if (forRun) message = text;
                    else if (!"done".equals(ePhase)) acceptAt = SystemClock.elapsedRealtime() + ACCEPT_RETRY_MS;
                } else if (op == ADD && forRun) {
                    report = addResult(ePhase, result, text, arg);
                } else if (op == LIST && forRun) {
                    if ("done".equals(ePhase)) {
                        long now = System.currentTimeMillis(); int n = 0;
                        for (Row r : rows) if (prunable(r, pruneInactive, pruneBelow, now)) n++;
                        endRun("done", rows.size() + " friends, " + n + " to remove");
                    } else endRun(ePhase, "Scan stopped: " + text);
                } else if (op == REMOVE && forRun) {
                    removeResult(ePhase, result, text, arg);
                }
                if (stopping && !"running".equals(ePhase)) endRun("stopped", summary("Stopped") + skippedText());
            }
        } catch (Exception ignored) { return; }
        if (code != null) shareOwn(code);
        if (report) FriendPool.reportFull(Control.application(), lastFull);
    }

    private static String lastFull = "";

    // Result of one request. True when the pool should hear that this code's friend list is full.
    private static boolean addResult(String ePhase, String result, String text, String code) {
        long now = SystemClock.elapsedRealtime();
        nextAt = now + pause();
        if (!"done".equals(ePhase)) {
            failed++;
            if (++errorsInRow >= 3) endRun("error", "Stopped after 3 errors in a row: " + text);
            else message = "Error: " + text;
            return false;
        }
        errorsInRow = 0;
        String r = result.toLowerCase(Locale.US);
        if (result.equals("Success") || result.equals("FriendshipFormed")) {
            sent++; message = "Sent: " + pretty(code);
            return false;
        }
        if (result.equals("AlreadyFriends") || result.equals("AlreadySent") || result.equals("OwnCode") || result.equals("PlayerNotFound")
            || r.contains("already") || r.contains("exist") || r.contains("pending") || r.contains("notfound")) {
            skipped++; nextAt = now + 300; message = pretty(code) + ": " + readable(result);
            return false;
        }
        failed++;
        boolean theirs = r.contains("receiver") || r.contains("recipient") || r.contains("invitee") || r.contains("target") || r.contains("other");
        if (r.contains("limit") || r.contains("max") || r.contains("full")) {
            if (theirs) { message = pretty(code) + ": their list is full"; lastFull = code; return fromPool; }
            endRun("done", summary("Stopped: " + readable(result)) + skippedText());
            return false;
        }
        message = pretty(code) + ": " + readable(result);
        return false;
    }

    private static void removeResult(String ePhase, String result, String text, String id) {
        nextAt = SystemClock.elapsedRealtime() + 1500 + random.nextInt(2001);
        String who = removeNames.getOrDefault(id, id);
        if ("done".equals(ePhase) && "Success".equals(result)) {
            removed++; errorsInRow = 0; message = "Removed " + who;
            rows.removeIf(r -> r.id.equals(id));
            return;
        }
        failed++;
        if (++errorsInRow >= 3) endRun("error", "Stopped after 3 errors: " + text);
        else message = who + ": " + ("done".equals(ePhase) ? readable(result) : text);
    }

    private static String readable(String result) {
        switch (result) {
            case "AlreadyFriends": return "already friends";
            case "AlreadySent": return "request already sent";
            case "OwnCode": return "your own code";
            case "PlayerNotFound": return "no player with that code";
            default: return result.replaceFirst("^Error(?=[A-Z])", "").replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.US);
        }
    }

    // 1 to 2 seconds between requests (each one already waits for the server's answer).
    private static long pause() { return 1000 + random.nextInt(1001); }

    private static void shareOwn(String code) {
        Context app = Control.application();
        synchronized (LOCK) { if (!share) return; }
        FriendPool.share(app, code, ok -> {
            boolean fetch = false;
            synchronized (LOCK) {
                if (ok) {
                    shared.add(code); sharedAtWall = System.currentTimeMillis();
                    shareNote = "";
                } else {
                    shareNote = "Share failed; retrying later.";
                }
                if (running && fromPool) {
                    if (ok) fetch = true; else endRun("error", "Share failed.");
                }
            }
            save();
            if (fetch) fetchPool();
        });
    }

    // --- Dialog text --------------------------------------------------------------------------------------

    static String status() {
        synchronized (LOCK) {
            String label = phase.isEmpty() ? "" : phase.substring(0, 1).toUpperCase(Locale.US) + phase.substring(1);
            String line = message.isEmpty() ? "" : message.startsWith(label) ? message : label + ": " + message;
            if (mode == Mode.REMOVING && (running || removed + failed > 0))
                line += (line.isEmpty() ? "" : "\n") + "Removed " + removed + (failed > 0 ? "   Failed " + failed : "") + (queue.isEmpty() ? "" : "   Left " + queue.size());
            else if (mode == Mode.ADDING && (running || stopping || sent + skipped + failed > 0))
                line += (line.isEmpty() ? "" : "\n") + "Sent " + sent + "   Skipped " + skipped + "   Not sent " + failed + (queue.isEmpty() ? "" : "   Left " + queue.size());
            if (accepted > 0) line += (line.isEmpty() ? "" : "\n") + "Accepted " + accepted;
            return line;
        }
    }

    static String shareStatus() {
        load();
        synchronized (LOCK) {
            if (!shareNote.isEmpty()) return shareNote;
            if (!share) return "Not shared.";
            if (current.isEmpty() || !shared.contains(current)) return "Sharing when the game is ready.";
            int others = shared.size() - 1;
            return "Shared: " + pretty(current) + (others > 0 ? " (+" + others + ")" : "");
        }
    }

    /** For tests: the codes JSON array the pool answer carries. */
    static List<String> codesFrom(JSONArray array) {
        List<String> out = new ArrayList<>();
        if (array == null) return out;
        for (int i = 0; i < array.length() && out.size() < POOL_BATCH * 2; i++) { String c = array.optString(i); if (validCode(c)) out.add(c); }
        return out;
    }
}
