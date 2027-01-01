package dev.pgrazor;

import android.app.Activity;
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
 * Shiny Sniper access: the sniper is for members of the PGRazor Discord server.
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
    private static String token(Context context) {
        String t = token;
        if (t == null) { t = prefs(context).getString(KEY, ""); token = t == null ? "" : t; t = token; }
        return t;
    }
    private static void store(Context context, String value) {
        token = value == null ? "" : value;
        LiveShare.clearPending();
        Modules.identityChanged();
        SharedPreferences.Editor e = prefs(context).edit();
        if (token.isEmpty()) e.remove(KEY); else e.putString(KEY, token);
        e.apply();
    }

    static boolean signedIn(Context context) { return context != null && !token(context).isEmpty(); }
    /** The feed token ("" when signed out), for LiveShare's Discord name link. */
    static String feedToken(Context context) { return context == null ? "" : token(context); }
    static boolean linking() { return linking; }

    /** One line for the sniper dialog. */
    static String status(Context context) {
        if (linking) return note.isEmpty() ? "Discord: waiting for sign-in in your browser…" : note;
        if (signedIn(context)) return "Discord: signed in as a PGRazor Discord member";
        return note.isEmpty() ? "Discord: not signed in. Shiny Sniper is for PGRazor Discord members." : note;
    }

    /** Opens Discord's sign-in in the browser and waits for the server to confirm the membership. */
    static void signIn(Activity activity) {
        if (activity == null || linking) return;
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

    /** Forgets this device's token here and on the server. */
    static void signOut(Context context) {
        if (context == null) return;
        String old = token(context);
        linkRun++; linking = false; note = "";
        store(context, "");
        if (old.isEmpty()) return;
        Thread t = new Thread(() -> { try { request(SERVER + "/v1/sniper/me", "DELETE", null, old); } catch (Exception ignored) { } }, "pgrazor-sniper-sign-out");
        t.setDaemon(true); t.start();
    }

    /** The sniper feed. Off the main thread. A refused token is forgotten and reported as {@link Denied}. */
    static String readFeed(Context context) throws IOException {
        String t = context == null ? "" : token(context);
        if (t.isEmpty()) throw new Denied(false);
        try { return request(SERVER + "/v1/sniper/feed", "GET", null, t); }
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
    static String readEncounters(Context context, String body) throws IOException { return call(context, "/v1/sniper/encounters", body); }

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
