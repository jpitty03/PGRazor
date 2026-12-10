package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONObject;

/**
 * Trade: trades every Pokémon with a tag (default #trade) between two of the user's saved accounts on this
 * device. Only one account is signed in at a time, so each turn native (trade.cpp, slot-12 {@code T1|…})
 * moves the trade as far as this account can (open or join, offer the next tagged Pokémon, confirm) and
 * reports "Wait"; this class then switches to the other account (a game restart) and carries on there.
 * If the two accounts are not friends yet, it reads both friend codes, sends a request from one and accepts it
 * on the other first.
 *
 * <p>The run is kept in device-wide preferences (not per account), so it survives the restarts.
 */
public final class Trade {
    private Trade() {}

    static final int STEP = 1, CANCEL = 2, CODE = 3, ADD = 4, ACCEPT = 5;
    private static final Object LOCK = new Object();
    private static final String PREFS = "pgrazor-trade-v1";
    private static final long ACK_TIMEOUT_MS = 150_000, RUN_LIMIT_MS = 12L * 3600 * 1000;
    private static final int STUCK_VISITS = 3, MAX_ERRORS = 4;
    private static final Handler main = new Handler(Looper.getMainLooper());

    // Saved run (device-wide).
    private static boolean loaded, running, stopping, ending, switching;
    // Read without the lock by other automations (which may hold their own locks): no lock-order cycle.
    private static volatile boolean busyFlag, stopFlag;
    private static String a = "", b = "", tag = "trade", requestFrom = "", lastPartner = "";
    private static int traded, errors, noProgress, friendStage, acceptTries;
    /** Reads of a still-"Finished" trade on the account that just traded, before giving up and switching. */
    private static int closingTries;
    private static final int CLOSING_TRIES = 8;
    private static long startedWall;
    private static String phase = "idle", message = "", lastSig = "";

    // The command native is working on (0 = none); not saved.
    private static long nextToken = Math.max(1, System.currentTimeMillis());
    private static long cmdToken, cmdSince, nextAt, switchAt, endedAt;
    private static final long OVERLAY_HOLD_MS = 30_000;
    private static int cmdOp;
    private static String cmdA = "", cmdB = "";

    private static SharedPreferences prefs() {
        Context app = Control.application();
        return app == null ? null : app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void load() {
        if (loaded) return;
        SharedPreferences p = prefs();
        if (p == null) return;
        running = p.getBoolean("running", false); stopping = p.getBoolean("stopping", false); ending = p.getBoolean("ending", false);
        a = p.getString("a", ""); b = p.getString("b", ""); tag = p.getString("tag", "trade");
        requestFrom = p.getString("requestFrom", ""); lastPartner = p.getString("lastPartner", "");
        traded = p.getInt("traded", 0); errors = p.getInt("errors", 0); noProgress = p.getInt("noProgress", 0);
        friendStage = p.getInt("friendStage", 0); acceptTries = p.getInt("acceptTries", 0);
        startedWall = p.getLong("startedWall", 0); phase = p.getString("phase", "idle"); message = p.getString("message", "");
        lastSig = p.getString("lastSig", "");
        loaded = true; busyFlag = running || stopping; stopFlag = stopping;
    }

    private static void save() {
        busyFlag = running || stopping; stopFlag = stopping;
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit().putBoolean("running", running).putBoolean("stopping", stopping).putBoolean("ending", ending)
            .putString("a", a).putString("b", b).putString("tag", tag).putString("requestFrom", requestFrom).putString("lastPartner", lastPartner)
            .putInt("traded", traded).putInt("errors", errors).putInt("noProgress", noProgress)
            .putInt("friendStage", friendStage).putInt("acceptTries", acceptTries)
            .putLong("startedWall", startedWall).putString("phase", phase).putString("message", message).putString("lastSig", lastSig)
            .commit();
    }

    private static String code(String profile) { SharedPreferences p = prefs(); return p == null ? "" : p.getString("code." + profile, ""); }
    private static void saveCode(String profile, String value) { SharedPreferences p = prefs(); if (p != null) p.edit().putString("code." + profile, value).commit(); }

    // --- Settings and status ---------------------------------------------------------------------------------

    public static String tag() { synchronized (LOCK) { load(); return tag; } }
    public static String lastPartner() { synchronized (LOCK) { load(); return lastPartner; } }
    public static boolean running() { return busyFlag; }
    static boolean stopPending() { return stopFlag; }

    public static String status() {
        synchronized (LOCK) {
            load();
            if (message.isEmpty() && traded == 0) return "";
            return (running ? "" : phase.equals("done") ? "Done: " : phase.equals("error") ? "Stopped: " : "") + message
                + (traded > 0 || running ? " · " + traded + " traded" : "");
        }
    }

    /** The on-map status pill: shown during a run and for a short while after it ends. */
    public static boolean overlayVisible() {
        return busyFlag || endedAt != 0 && SystemClock.elapsedRealtime() - endedAt < OVERLAY_HOLD_MS;
    }

    /** "trainer: what it is doing · N traded", or the result once the run has ended. */
    public static String overlayStatus() {
        synchronized (LOCK) {
            load();
            if (!running && !stopping) return status();
            String who = trainer(AccountProfiles.currentId());
            return (who.isEmpty() ? "" : who + ": ") + message + " · " + traded + " traded";
        }
    }

    /** The saved accounts other than the current one that have signed in at least once. */
    static java.util.List<AccountProfileStore.Profile> partners() {
        java.util.List<AccountProfileStore.Profile> out = new java.util.ArrayList<>();
        AccountProfileStore store = AccountProfiles.store();
        if (store == null) return out;
        String cur = AccountProfiles.currentId();
        for (AccountProfileStore.Profile p : store.list()) if (!p.id.equals(cur) && p.bound() && !p.trainer.isEmpty()) out.add(p);
        return out;
    }

    private static AccountProfileStore.Profile profile(String id) {
        AccountProfileStore store = AccountProfiles.store();
        return store == null ? null : store.get(id);
    }

    private static String trainer(String id) { AccountProfileStore.Profile p = profile(id); return p == null ? "" : p.trainer; }


    static boolean validTag(String value) {
        if (value == null) return false;
        String t = value.trim(); if (t.startsWith("#")) t = t.substring(1);
        if (t.isEmpty() || t.length() > 40) return false;
        for (int i = 0; i < t.length(); i++) { char c = t.charAt(i); if (c < 32 || c > 126 || c == '|') return false; }
        return true;
    }

    private static boolean otherAutomation() {
        return EzDailies.running() || AutoRaid.running() || AutoRocket.running() || AutoMax.running() || AutoGym.running() || StampRally.running()
            || OneShotAutomation.enabled() || GiftBatchSettings.running() || BatchEvolutionSettings.enabled() || Friends.running()
            || ShundoSniper.active() || GymAutomationSettings.running();
    }

    // --- Runs ----------------------------------------------------------------------------------------------

    public static void start(String partnerId, String tagName) {
        if (otherAutomation()) throw new IllegalStateException("Finish or stop the current Automation task first.");
        synchronized (LOCK) {
            load();
            if (running || stopping) throw new IllegalStateException("Trade is already running.");
            if (!Control.giftsAllowed() || !AccountProfiles.canSwitch()) throw new IllegalStateException("Game not ready.");
            if (!AccountProfiles.globalLocation()) throw new IllegalStateException("Turn on Sync location in Accounts first.");
            if (!validTag(tagName)) throw new IllegalArgumentException("Enter a tag name.");
            AccountProfileStore.Profile partner = profile(partnerId), me = profile(AccountProfiles.currentId());
            if (partner == null || !partner.bound() || partner.trainer.isEmpty()) throw new IllegalArgumentException("Sign in to that account once first.");
            if (me == null || me.trainer.isEmpty()) throw new IllegalStateException("Game not ready.");
            String t = tagName.trim(); if (t.startsWith("#")) t = t.substring(1);
            a = me.id; b = partner.id; tag = t; lastPartner = partner.id;
            running = true; stopping = ending = switching = false; traded = errors = noProgress = friendStage = acceptTries = 0;
            requestFrom = ""; lastSig = ""; startedWall = System.currentTimeMillis();
            phase = "running"; message = "Starting"; cmdToken = 0; nextAt = 0;
            save();
        }
    }

    public static void stop() {
        synchronized (LOCK) {
            load();
            if (!running) return;
            if (cmdToken == 0) endRun("stopped", "Stopped");
            else { stopping = true; message = "Stopping"; save(); }
        }
    }

    /** In-memory command state only: the saved run carries on after an account switch or restart. */
    public static void reset() { synchronized (LOCK) { cmdToken = 0; switching = false; } }

    private static void endRun(String endPhase, String text) {
        running = false; stopping = false; ending = false; switching = false; cmdToken = 0;
        phase = endPhase; message = text; endedAt = SystemClock.elapsedRealtime(); save();
        Control.event("trade-run", endPhase + ": " + text + " (" + traded + " traded)");
    }

    private static void fail(String text) { endRun("error", text); }

    // --- Transport ---------------------------------------------------------------------------------------

    /** Polled by the transport (slot 12) with the other one-shot automations. Null when idle. */
    public static String config() {
        synchronized (LOCK) {
            load();
            if (!loaded || !running) return null;
            long now = SystemClock.elapsedRealtime();
            if (cmdToken != 0) {
                if (now - cmdSince < ACK_TIMEOUT_MS) return command();
                cmdToken = 0;
                if (++errors >= MAX_ERRORS) { fail("No answer from the game"); return null; }
                save(); nextAt = now + 5000;
            }
            if (stopping) { endRun("stopped", "Stopped"); return null; }
            if (System.currentTimeMillis() - startedWall > RUN_LIMIT_MS) { endRun("done", "Time limit reached"); return null; }
            String cur = AccountProfiles.currentId();
            if (!cur.equals(a) && !cur.equals(b)) { fail("Signed in to another account"); return null; }
            String partner = cur.equals(a) ? b : a;
            if (switching) {
                // The game restarts to switch; until then nothing else is sent.
                if (now >= switchAt) switchTo(partner);
                return null;
            }
            if (!Control.giftsAllowed() || !AccountProfiles.canSwitch()) { return null; }
            if (now < nextAt) return null;
            String partnerName = trainer(partner);
            if (partnerName.isEmpty()) { fail("Sign in to the other account once first"); return null; }
            if (ending) return issue(CANCEL, partnerName, "");
            if (friendStage > 0) return friendCommand(cur, partner, partnerName);
            message = "Trading with " + partnerName;
            return issue(STEP, partnerName, tag);
        }
    }

    private static String friendCommand(String cur, String partner, String partnerName) {
        if (code(cur).isEmpty()) { message = "Reading friend code"; return issue(CODE, "", ""); }
        if (requestFrom.equals(partner)) { message = "Accepting " + partnerName; return issue(ACCEPT, partnerName, ""); }
        if (requestFrom.isEmpty() && !code(partner).isEmpty()) { message = "Adding " + partnerName; return issue(ADD, code(partner), ""); }
        beginSwitch(partner, "Switching to " + partnerName);
        return null;
    }

    private static String issue(int op, String argA, String argB) {
        cmdToken = nextToken = nextToken == Long.MAX_VALUE ? 1 : nextToken + 1;
        cmdOp = op; cmdA = argA; cmdB = argB; cmdSince = SystemClock.elapsedRealtime();
        return command();
    }

    private static String command() { return "T1|" + cmdToken + "|1|" + cmdOp + "|" + cmdA + "|" + cmdB; }

    private static void beginSwitch(String partner, String text) {
        switching = true; switchAt = 0; message = text; save();
        Control.event("trade-run", text + " (" + traded + " traded)");
        switchTo(partner);
    }

    private static void switchTo(String partner) {
        switchAt = SystemClock.elapsedRealtime() + 10_000;  // retried until the game restarts
        main.post(() -> {
            Activity activity = Control.accountActivity();
            if (activity != null && AccountProfiles.canSwitch()) AccountProfiles.switchTo(activity, partner);
        });
    }

    /** A "trade" event from native. */
    public static void publish(String json) {
        if (json == null) return;
        try {
            JSONObject e = new JSONObject(json);
            synchronized (LOCK) {
                load();
                if (cmdToken == 0 || !Long.toString(cmdToken).equals(e.optString("token"))) return;
                String ePhase = e.optString("phase"), result = e.optString("result"), text = e.optString("message");
                if ("running".equals(ePhase)) {
                    // Progress inside one step: shown on the status pill only.
                    if (running && !stopping && cmdOp == STEP) message = progress(text, message);
                    return;
                }
                int op = cmdOp; cmdToken = 0;
                if (!running) return;
                if (stopping) { endRun("stopped", "Stopped"); return; }
                String cur = AccountProfiles.currentId(), partner = cur.equals(a) ? b : a, partnerName = trainer(partner);
                long now = SystemClock.elapsedRealtime();
                if ("error".equals(ePhase) || "stopped".equals(ePhase)) {
                    if (++errors >= MAX_ERRORS) fail(text.isEmpty() ? "Trade stopped" : text);
                    else { nextAt = now + 5000; save(); }
                    return;
                }
                errors = 0;
                switch (op) {
                    case STEP: step(e, result, text, cur, partner, partnerName, now); break;
                    case CANCEL: endRun("done", ending ? message : "Cancelled"); break;
                    case CODE:
                        if ("Success".equals(result) && Friends.validCode(e.optString("code"))) { saveCode(cur, e.optString("code")); save(); }
                        else fail("Couldn't read the friend code");
                        break;
                    case ADD:
                        if ("FriendshipFormed".equals(result)) { friendStage = 0; requestFrom = ""; save(); }
                        else if ("Success".equals(result) || result.contains("Already")) { requestFrom = cur; beginSwitch(partner, "Switching to " + partnerName + " to accept"); }
                        else fail("Friend request not sent: " + result);
                        break;
                    case ACCEPT:
                        if ("Success".equals(result) || result.contains("Already")) { friendStage = 0; requestFrom = ""; acceptTries = 0; save(); }
                        else if ("NoRequest".equals(result) && ++acceptTries < 3) { nextAt = now + 10_000; save(); }
                        else fail("Friend request not accepted: " + result);
                        break;
                    default: break;
                }
            }
        } catch (Exception ignored) {}
    }

    /** " · 2 skipped (already traded, not full HP)" from native's "Reason:count,…", or "" when none. */
    static String skipped(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        int total = 0; StringBuilder why = new StringBuilder();
        for (String part : raw.split(",")) {
            int colon = part.indexOf(':'); if (colon <= 0) continue;
            try { total += Integer.parseInt(part.substring(colon + 1)); } catch (NumberFormatException bad) { continue; }
            String reason;
            switch (part.substring(0, colon)) {
                case "AlreadyTraded": reason = "already traded"; break;
                case "GymDeployed": reason = "in a gym"; break;
                case "Buddy": reason = "buddy"; break;
                case "StaminaNotFull": reason = "not full HP"; break;
                case "Favorite": reason = "favorite"; break;
                case "MythicalPokemon": reason = "mythical"; break;
                case "FriendshipLevelLow": reason = "friendship too low"; break;
                case "FriendCannotAfford": case "PlayerCannotAfford": reason = "Stardust"; break;
                case "FriendReachedDailyLimit": case "PlayerReachedDailyLimit": reason = "daily limit"; break;
                case "Refused": reason = "refused"; break;
                default: reason = "not tradable"; break;
            }
            if (why.indexOf(reason) < 0) why.append(why.length() == 0 ? "" : ", ").append(reason);
        }
        return total == 0 ? "" : " · " + total + " skipped (" + why + ")";
    }

    private static String progress(String text, String fallback) {
        switch (text) {
            case "Trade read": return "Checking the trade";
            case "Trade opened": return "Trade open";
            case "Pokemon offered": return "Pokémon offered";
            case "Pokemon refused; trying the next": return "Pokémon refused; next";
            default: return fallback;
        }
    }

    private static void step(JSONObject e, String result, String text, String cur, String partner, String partnerName, long now) {
        switch (result) {
            case "Wait": {
                String sig = cur + "|" + e.optString("state") + "|" + e.optString("mine") + "|" + e.optString("theirs") + "|"
                    + e.optBoolean("meConfirmed") + "|" + e.optBoolean("theyConfirmed");
                noProgress = sig.equals(lastSig) ? noProgress + 1 : 0;
                lastSig = sig;
                if (noProgress >= STUCK_VISITS) { fail("The trade didn't move (" + e.optString("state") + ")"); return; }
                beginSwitch(partner, text + " · switching to " + partnerName);
                return;
            }
            case "Finished":
                // The last trade lingers on the account that completed it. Opening the next one here saves a
                // switch, so read again a few times first; then let the other account open it.
                if (++closingTries <= CLOSING_TRIES) { message = "Closing the last trade"; nextAt = now + 2000; return; }
                closingTries = 0;
                beginSwitch(partner, "Switching to " + partnerName);
                return;
            case "Traded":
                closingTries = 0; traded++; noProgress = errors = 0; lastSig = ""; message = "Traded"; nextAt = now + 1500; save();
                Control.event("trade-run", "traded " + e.optString("tradedMine") + " for " + e.optString("tradedTheirs") + " (" + traded + " traded)");
                return;
            case "None":
                ending = true; message = trainer(cur) + " has no #" + tag + " Pokémon left" + skipped(e.optString("skipped")); save();
                return;
            case "NotFriends":
                friendStage = 1; save();
                return;
            case "NoStardust": fail("Not enough Stardust"); return;
            case "ErrorFriendOutOfRange": fail("Too far apart; turn on Sync location"); return;
            case "ErrorPlayerReachedDailyLimit": case "ErrorFriendReachedDailyLimit": case "ErrorDailyLimitReached":
                fail("Daily trade limit reached"); return;
            case "ErrorTradingCooldown": nextAt = now + 60_000; message = "Trade cooldown; waiting"; save(); return;
            case "ErrorTradingExpired": case "ErrorTradingFinished": case "ErrorInvalidState":
                if (++errors >= MAX_ERRORS) fail("Trade kept expiring"); else { nextAt = now + 3000; save(); }
                return;
            // An empty answer (often right after an account switch) or no answer: every step starts by reading
            // the trade again, so trying the same step again a little later is safe.
            case "Unset": case "Timeout":
                if (++errors >= MAX_ERRORS) fail("Server not answering"); else { nextAt = now + 5000; message = "No answer; retrying"; save(); }
                return;
            default: fail("Trade failed: " + (text.isEmpty() ? result : text));
        }
    }
}
