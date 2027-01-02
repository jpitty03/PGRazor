package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * Shared Discord membership for Shiny Sniper, Hot raids, Friends and optional modules.
 *
 * <p>The app holds no Discord secret. It asks the PGRazor Live server for a sign-in link, opens it in the
 * browser (Discord's own page), and polls with a secret only this install knows until the server has
 * checked the Discord membership and hands back a feed token. The token is kept in app-private preferences
 * (never in a settings backup), is sent only to the PGRazor Live server, and reads the sniper feed. Signing in
 * means agreeing to be shown under your Discord name on the Live map: {@link LiveShare} sends the token with its
 * Live identity, and the server shows that trainer as the Discord name. The same sign-in opens the friend code
 * pool ({@link FriendPool}).
 */
final class SniperAccess {
    private SniperAccess() {}
    static final String SERVER = "https://live.faustusfoundry.com";
    static final String INVITE = "https://discord.gg/9QqfkDSQX3";
    static final String NEEDS_SIGN_IN = "Sign in with Discord first. Shiny Sniper is for PGRazor Discord members.";
    private static final String PREFS = "pgrazor-sniper-access-v1", KEY = "token";
    private static final String MODULES = "modules", RULES = "pvp-rules";
    private static volatile int identity;
    private static final String USER_AGENT = "PGRazor-ShundoSniper";
    private static final FeedCooldown CATALOG = new FeedCooldown();
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile String token;      // null = not read yet, "" = signed out
    private static volatile String note = "";
    private static volatile boolean linking;
    private static volatile int linkRun;

    /** The feed token was refused: sign in again (401) or join the Discord server (403). */
    static final class Denied extends IOException {
        final boolean notMember;
        Denied(boolean notMember) { super(notMember ? "not a member of the PGRazor Discord" : "sign in again"); this.notMember = notMember; }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    private static synchronized String token(Context context) {
        String t = token;
        if (t == null) { t = prefs(context).getString(KEY, ""); token = t == null ? "" : t; t = token; }
        return t;
    }
    private static void store(Context context, String value) {
        synchronized (SniperAccess.class) {
            token = value == null ? "" : value;
            identity++;
            encounters.retire();
            encounters = new FeedReads();
            SharedPreferences.Editor e = prefs(context).edit().remove(MODULES).remove(RULES);
            if (token.isEmpty()) e.remove(KEY); else e.putString(KEY, token);
            e.apply();
        }
        LiveShare.clearPending();
        Modules.identityChanged();
    }

    // Keep choices in the same private preferences as Discord sign-in, outside Settings Backup.
    static int identity() { return identity; }
    static synchronized int moduleChoices(Context context) {
        return signedIn(context) ? prefs(context).getInt(MODULES, 0) : 0;
    }
    static String savedRules(Context context) { return prefs(context).getString(RULES, ""); }
    static synchronized void saveModules(Context context, int owner, int mask, String rules) {
        if (owner != identity || !signedIn(context)) return;
        SharedPreferences.Editor e = prefs(context).edit();
        if (mask == 0) e.remove(MODULES); else e.putInt(MODULES, mask);
        if ((mask & ModuleCatalog.Id.PVP.bit) == 0) e.remove(RULES);
        else if (rules != null) e.putString(RULES, rules);
        e.apply();
    }

    static boolean signedIn(Context context) { return context != null && !token(context).isEmpty(); }
    /** The feed token ("" when signed out), for LiveShare's Discord name link. */
    static String feedToken(Context context) { return context == null ? "" : token(context); }
    static boolean linking() { return linking; }

    static DiscordState discordState(Context context) {
        return DiscordState.from(signedIn(context), linking, note);
    }

    static String discordHint(DiscordState state) {
        switch (state) {
            case SIGNED_IN: return "Signed in";
            case WAITING: return "Finish signing in through your browser.";
            case RETRY: return note;
            default: return "Use the account that joined the PGRazor Discord server.";
        }
    }

    /** One line for the sniper dialog. */
    static String status(Context context) {
        if (linking) return note.isEmpty() ? "Discord: waiting for sign-in in your browser…" : note;
        if (signedIn(context)) return "Discord: signed in as a PGRazor Discord member";
        return note.isEmpty() ? "Discord: not signed in. Shiny Sniper is for PGRazor Discord members." : note;
    }

    /** Opens Discord's sign-in in the browser and waits for the server to confirm the membership. */
    static void signIn(Activity activity) {
        if (activity == null || linking || signedIn(activity)) return;
        Context app = activity.getApplicationContext();
        linking = true; note = ""; int run = ++linkRun;
        Thread t = new Thread(() -> {
            try {
                JSONObject link = new JSONObject(request(SERVER + "/v1/sniper/link", "POST", "", null));
                String url = link.getString("url"), poll = link.getString("poll");
                if (!url.startsWith(SERVER + "/")) throw new IOException("unexpected sign-in address");
                long until = System.currentTimeMillis() + Math.max(60, Math.min(900, link.optInt("expires_in", 600))) * 1000L;
                long every = Math.max(2, Math.min(15, link.optInt("interval_s", 3))) * 1000L;
                main.post(() -> {
                    try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
                    catch (Exception e) { note = "Discord: no browser to open the sign-in"; linkRun++; linking = false; }
                });
                String body = new JSONObject().put("poll", poll).toString();
                while (run == linkRun && System.currentTimeMillis() < until) {
                    Thread.sleep(every);
                    JSONObject answer;
                    try { answer = new JSONObject(request(SERVER + "/v1/sniper/link/poll", "POST", body, null)); }
                    catch (Status s) { if (s.code == 404) break; continue; }
                    catch (IOException e) { continue; }  // offline for a moment, or the game is in the background
                    String status = answer.optString("status");
                    if ("pending".equals(status)) continue;
                    if ("ok".equals(status) && answer.optString("token").length() >= 16) {
                        if (run != linkRun) return;
                        store(app, answer.getString("token")); note = "";
                        LiveShare.requestReport();
                        Control.event("shundo-sniper", "discord sign-in ok");
                        toast(app, "Signed in to Discord.");
                    } else {
                        boolean outsider = "not-member".equals(answer.optString("reason"));
                        note = outsider ? "Discord: join the PGRazor Discord server, then sign in again" : "Discord: sign-in was not completed";
                        Control.event("shundo-sniper", "discord sign-in denied: " + answer.optString("reason"));
                    }
                    return;
                }
                if (run == linkRun) note = "Discord: sign-in timed out. Try again.";
            } catch (Status s) {
                note = s.code == 404 ? "Discord sign-in is not available yet" : s.code == 429 ? "Discord: too many attempts, try again in a few minutes"
                    : "Discord: sign-in failed (HTTP " + s.code + ")";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                note = "Discord: sign-in failed (no connection?)";
            } finally {
                if (run == linkRun) linking = false;
            }
        }, "pgrazor-sniper-sign-in");
        t.setDaemon(true); t.start();
    }

    static void confirmSignOut(Activity activity) {
        int account = identity();
        if (!signedIn(activity)) return;
        String effect = "This signs you out of Discord features on this device.";
        if (Modules.available()) effect += " Your module selections will be cleared.";
        if (ShundoSniper.runningOrPending()) effect += " Shiny Sniper will stop.";
        AlertDialog dialog = Theme.builder(Theme.wrap(activity)).setTitle("Sign out of Discord?")
            .setMessage(effect).setNegativeButton("Cancel", null)
            .setPositiveButton("Sign out", (d, i) -> {
                if (account != identity() || !signedIn(activity)) return;
                if (ShundoSniper.runningOrPending()) ShundoSniper.setEnabled(activity, false);
                signOut(activity);
            }).create();
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> {
            Theme.applyPanelMinimumWidth(dialog);
            Theme.destructiveChrome(dialog);
        });
        dialog.show();
    }

    /** Forgets this device's token here and on the server. */
    private static void signOut(Context context) {
        if (context == null) return;
        String old = token(context);
        linkRun++; linking = false; note = "";
        store(context, "");
        if (old.isEmpty()) return;
        Thread t = new Thread(() -> { try { request(SERVER + "/v1/sniper/me", "DELETE", null, old); } catch (Exception ignored) { } }, "pgrazor-sniper-sign-out");
        t.setDaemon(true); t.start();
    }

    /** The sniper feed. Off the main thread. A refused token is forgotten and reported as {@link Denied}. */
    static JSONObject readFeed(Context context) throws IOException, org.json.JSONException {
        String t = context == null ? "" : token(context);
        if (t.isEmpty()) throw new Denied(false);
        try {
            JSONObject reply = new JSONObject(request(SERVER + "/v1/sniper/feed", "GET", null, t));
            FEED.defer(FeedCooldown.now(), FeedReads.Reply.refreshSeconds(reply) * 1000L);
            return reply;
        }
        catch (Status s) {
            if ((s.code == 401 || s.code == 403) && t.equals(token(context))) {
                store(context, "");
                note = s.code == 403 ? "Discord: you are no longer in the PGRazor Discord server" : "Discord: sign in again";
                throw new Denied(s.code == 403);
            }
            throw s;
        }
    }

    /** Recent wild encounters Live map sharers reported (POST /v1/sniper/encounters), for the Shiny Sniper. Off the main thread. */
    static FeedReads.Reply readEncounters(Context context, String body) throws IOException {
        FeedReads reads = encounters;
        if (!signedIn(context)) throw new Denied(false);
        try {
            FeedReads.Reply reply = reads.read(body, 30, FeedCooldown::now, () -> {
                if (reads != encounters) throw new IOException("Account changed");
                JSONObject json = new JSONObject(call(context, "/v1/sniper/encounters", body));
                if (json.optInt("v") != 1 || json.optJSONArray("rows") == null)
                    throw new IOException("Invalid shared sightings");
                return json;
            });
            if (reads != encounters) throw new IOException("Account changed");
            return reply;
        } catch (FeedReads.Deferred wait) {
            throw new Status(429, false, wait.waitMs);
        } catch (IOException error) {
            throw error;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Feed request interrupted", interrupted);
        } catch (Exception error) {
            throw new IOException("Shared sightings unavailable", error);
        }
    }

    private static volatile FeedReads encounters = new FeedReads();

    static long encounterWaitMs() { return encounters.remaining(FeedCooldown.now()); }

    /**
     * A POST to the PGRazor Live server with this device's token (the friend code pool, {@link FriendPool}).
     * Off the main thread. A refused token is forgotten and reported as {@link Denied}, as for the feed.
     */
    static String call(Context context, String path, String body) throws IOException {
        String t = context == null ? "" : token(context);
        if (t.isEmpty()) throw new Denied(false);
        try { return request(SERVER + path, "POST", body, t); }
        catch (Status s) {
            if ((s.code == 401 || s.code == 403) && t.equals(token(context))) {
                store(context, "");
                note = s.code == 403 ? "Discord: you are no longer in the PGRazor Discord server" : "Discord: sign in again";
                throw new Denied(s.code == 403);
            }
            throw s;
        }
    }

    private static void toast(Context app, String text) { main.post(() -> Toast.makeText(app, text, Toast.LENGTH_SHORT).show()); }

    static final class Status extends IOException {
        final int code;
        final boolean shareFirst;
        final long retryMs;
        Status(int code, boolean shareFirst, long retryMs) {
            super("HTTP " + code);
            this.code = code;
            this.shareFirst = shareFirst;
            this.retryMs = retryMs;
        }
    }

    // Friends has its own 409 share-first. Never apply Sniper policy to that route.
    private static boolean shareFirst(HttpURLConnection http, String url, int code) {
        if (code != 409 || !url.startsWith(SERVER) || !SniperSharing.sniperRoute(url.substring(SERVER.length()))) return false;
        try (InputStream stream = http.getErrorStream()) {
            if (stream == null) return false;
            byte[] buf = new byte[1025];
            int n, used = 0;
            while (used < buf.length && (n = stream.read(buf, used, buf.length - used)) > 0) used += n;
            return used < buf.length && "share-first".equals(new JSONObject(
                    new String(buf, 0, used, StandardCharsets.UTF_8)).optString("detail"));
        } catch (Exception ignored) { return false; }
    }

    // These routes have separate quotas. Nearby and Sniper share the encounters quota.
    private static final FeedCooldown FEED = new FeedCooldown(), ENCOUNTERS = new FeedCooldown(), RAIDS = new FeedCooldown();
    private static String request(String url, String method, String body, String bearer) throws IOException {
        boolean module = url.equals(SERVER + "/v1/modules") || url.equals(SERVER + "/v1/modules/pvp");
        int maxBytes = module ? 8192 : MAX_BYTES;
        FeedCooldown limit = module ? CATALOG
            : url.equals(SERVER + "/v1/sniper/feed") ? FEED
            : url.equals(SERVER + "/v1/sniper/encounters") ? ENCOUNTERS
            : url.equals(SERVER + "/v1/raids") ? RAIDS : null;
        long wait = limit == null ? 0 : limit.remaining(FeedCooldown.now());
        if (wait > 0) throw new Status(429, false, wait);
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        http.setConnectTimeout(15_000); http.setReadTimeout(20_000);
        http.setInstanceFollowRedirects(false);
        http.setRequestMethod(method);
        http.setRequestProperty("Accept", "application/json");
        http.setRequestProperty("User-Agent", USER_AGENT);
        if (bearer != null) http.setRequestProperty("Authorization", "Bearer " + bearer);
        try {
            if (body != null) {
                http.setDoOutput(true);
                http.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = http.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int code = http.getResponseCode();
            if (code != 200) {
                long retry = FeedCooldown.retryAfter(http.getHeaderField("Retry-After"));
                if (limit != null && (code == 429 || code == 503)) {
                    retry = Math.max(30_000L, retry);
                    limit.defer(FeedCooldown.now(), retry);
                }
                throw new Status(code, shareFirst(http, url, code), retry);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = http.getInputStream()) {
                byte[] buffer = new byte[16384]; int n;
                while ((n = in.read(buffer)) != -1) { if (bytes.size() + n > maxBytes) throw new IOException("answer too large"); bytes.write(buffer, 0, n); }
            }
            return bytes.toString("UTF-8");
        } finally { http.disconnect(); }
    }
}
