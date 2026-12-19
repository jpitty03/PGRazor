package dev.pgrazor;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.json.JSONObject;

/**
 * PGRazor's own page for the game's PTC web sign-in. The game's {@code WebAuthRunner.startFlow} opens
 * the Pokémon Trainer Club page in a browser tab and waits for the redirect; when the current profile
 * has an imported PTC login ({@link PtcLogins}), the page is shown here instead, in a WebView that
 * types the username and password, and the redirect is handed back to the runner exactly as the
 * browser's intent would be. A captcha or any other step the page asks for is left to the user.
 * Nothing typed or received here is logged.
 */
final class PtcWebAuth implements GameBridgeDispatch.WebAuthHandler {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile String status = "";  // for the import runner: "", "open", "done", "cancelled"
    private static volatile long doneAt;          // elapsedRealtime of the last redirect handed to the game
    private Dialog dialog;                        // main thread
    private static final String PTC_SITE = "pokemon.com";
    /** The login is typed at most this many times per page shown; a refused one is not sent over and over. */
    private static final int MAX_FILLS = 2;

    static void install() { GameBridgeDispatch.configureWebAuth(new PtcWebAuth()); }
    static String status() { return status; }
    /** The sign-in page handed its result to the game within the last {@code ms}. */
    static boolean justFinished(long ms) { long at = doneAt; return at != 0 && android.os.SystemClock.elapsedRealtime() - at < ms; }

    @Override public boolean start(Object runner, int callbackId, String url, String redirectScheme, Activity activity) {
        if (url == null || redirectScheme == null || redirectScheme.isEmpty()) return false;
        // Only the Pokémon Trainer Club sign-in; any other web sign-in the game starts is left to it.
        if (!PTC_SITE.equals(site(url))) return false;
        final String[] login = PtcLogins.cached(AccountProfiles.currentId());
        if (login == null) return false;
        main.post(() -> show(runner, callbackId, url, redirectScheme, activity, login));
        return true;
    }

    private void show(Object runner, int callbackId, String url, String scheme, Activity activity, String[] login) {
        if (dialog != null) { try { dialog.dismiss(); } catch (Exception ignored) {} dialog = null; }
        if (activity.isFinishing() || activity.isDestroyed()) { finish(runner, callbackId, scheme, null); return; }
        final boolean[] done = {false}, typed = {false}, retried = {false};
        final int[] fills = {0};
        final Dialog d = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        LinearLayout root = new LinearLayout(activity); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Theme.bg());
        LinearLayout bar = new LinearLayout(activity); bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity); title.setText("PTC sign-in"); title.setTextColor(Theme.ink()); title.setPadding(Theme.dp(activity, 12), 0, 0, 0);
        Button cancel = new Button(activity); cancel.setText("Cancel");
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f)); bar.addView(cancel);
        root.addView(bar);
        WebView web = new WebView(activity);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true); ws.setDomStorageEnabled(true); ws.setDatabaseEnabled(true);
        ws.setSupportMultipleWindows(false); ws.setSaveFormData(false);
        String agent = ws.getUserAgentString();
        if (agent != null) ws.setUserAgentString(agent.replace("; wv)", ")").replace(" Version/4.0", ""));
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true); cookies.setAcceptThirdPartyCookies(web, true);
        if (android.os.Build.VERSION.SDK_INT >= 26) web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        final Runnable close = () -> { try { d.dismiss(); } catch (Exception ignored) {} try { web.stopLoading(); web.destroy(); } catch (Exception ignored) {} };
        web.setWebViewClient(new WebViewClient() {
            private boolean redirect(Uri uri) {
                if (uri == null || !scheme.equalsIgnoreCase(uri.getScheme())) return false;
                if (!done[0] && !typed[0] && !retried[0]) {
                    // The page finished without asking for the login: it was still signed in as whoever
                    // used it last. Never hand that to the game; forget everything and ask again.
                    retried[0] = true; Control.event("ptc-web-auth", "signed in without the login; retrying clean");
                    cookies.removeAllCookies(ok -> main.post(() -> { if (!done[0]) try { web.loadUrl(url); } catch (Exception ignored) {} }));
                    return true;
                }
                if (!done[0] && !typed[0]) {
                    // Still no login given: whose sign-in this is cannot be known, so it is not used.
                    done[0] = true; status = "cancelled"; Control.event("ptc-web-auth", "sign-in not used: the login was never given");
                    close.run(); finish(runner, callbackId, scheme, null); return true;
                }
                if (!done[0]) { done[0] = true; status = "done"; doneAt = android.os.SystemClock.elapsedRealtime(); Control.event("ptc-web-auth", "redirect received"); close.run(); finish(runner, callbackId, scheme, uri); }
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (redirect(request.getUrl())) return true;
                String s = request.getUrl().getScheme();
                return !("http".equalsIgnoreCase(s) || "https".equalsIgnoreCase(s));
            }
            @Override public void onPageStarted(WebView view, String page, android.graphics.Bitmap icon) {
                super.onPageStarted(view, page, icon);
                try { if (redirect(Uri.parse(page))) view.stopLoading(); } catch (Exception ignored) {}
            }
            @Override public void onPageFinished(WebView view, String page) {
                super.onPageFinished(view, page);
                // Only the sign-in site itself is given the login, over https; never a page it links to.
                if (!done[0] && sameSite(url, page) && fills[0] < MAX_FILLS) fill(view, login, site(url), 0, typed, fills);
                if (!done[0] && typed[0] && sameSite(url, page)) allow(view, site(url), 0);
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));
        d.setContentView(root, new ViewGroup.LayoutParams(-1, -1));
        cancel.setOnClickListener(v -> d.cancel());
        d.setOnCancelListener(x -> { if (!done[0]) { done[0] = true; status = "cancelled"; Control.event("ptc-web-auth", "cancelled"); close.run(); finish(runner, callbackId, scheme, null); } });
        dialog = d; status = "open"; Control.event("ptc-web-auth", "page opened");
        // Typing by hand counts as the login being given too.
        web.setOnKeyListener((v, code, event) -> { if (event.isPrintingKey()) typed[0] = true; return false; });
        d.show(); Theme.style(root);
        // Another account's cookies would sign that account in again: start with none. (This also signs the
        // feeds' own web page out; its saved token is kept elsewhere.)
        cookies.removeAllCookies(ok -> main.post(() -> { if (!done[0]) try { web.loadUrl(url); } catch (Exception ignored) {} }));
    }

    /**
     * Types the login into the page's form and submits it, once the form exists. The page builds its
     * form with scripts after loading, so this looks again a few times. Values are set through the
     * element's own setter and announced with input events, which is what such pages listen for.
     */
    private static void fill(WebView view, String[] login, String site, int attempt, boolean[] typed, int[] fills) {
        if (attempt > 20) return;
        String script = "(function(u,p,s){try{"
            // Checked in the page itself, every time: a retry may run after the page has moved on.
            + "var h=location.hostname.toLowerCase();if(location.protocol!=='https:'||!(h===s||h.slice(-s.length-1)==='.'+s))return 'elsewhere';"
            + "var pw=document.querySelector('input[type=password]');if(!pw)return 'wait';"
            + "if(window.__pgrFilled)return 'done';"
            + "var all=Array.prototype.slice.call(document.querySelectorAll('input'));"
            + "var un=null;for(var i=0;i<all.length;i++){var t=(all[i].type||'text').toLowerCase();if(all[i]===pw)break;if(t==='text'||t==='email')un=all[i];}"
            + "if(!un)return 'wait';"
            + "var set=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;"
            + "function put(e,v){e.focus();set.call(e,v);e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));}"
            + "put(un,u);put(pw,p);window.__pgrFilled=true;"
            + "var b=document.querySelector('button[type=submit],input[type=submit]')||document.getElementById('accept');"
            + "setTimeout(function(){if(b)b.click();else if(pw.form)pw.form.requestSubmit?pw.form.requestSubmit():pw.form.submit();},400);"
            + "return 'filled';}catch(e){return 'error';}})(" + JSONObject.quote(login[0]) + "," + JSONObject.quote(login[1]) + "," + JSONObject.quote(site) + ")";
        try {
            view.evaluateJavascript(script, result -> {
                if (result != null && result.contains("wait")) main.postDelayed(() -> { try { fill(view, login, site, attempt + 1, typed, fills); } catch (Exception ignored) {} }, 500);
                else if (result != null && result.contains("filled")) { typed[0] = true; fills[0]++; Control.event("ptc-web-auth", "login typed"); allow(view, site, 0); }
            });
        } catch (Exception ignored) {}
    }

    /**
     * An account that has never opened the game is asked, after its login, to let the game use it.
     * Importing the account is that choice, so the page's Allow is pressed. Looked for over 30 seconds.
     */
    private static void allow(WebView view, String site, int attempt) {
        if (attempt > 30) return;
        String script = "(function(s){try{"
            + "var h=location.hostname.toLowerCase();if(location.protocol!=='https:'||!(h===s||h.slice(-s.length-1)==='.'+s))return 'elsewhere';"
            + "var a=document.getElementById('accept');if(!document.getElementById('consent-form')||!a)return 'wait';"
            + "if(window.__pgrAllowed)return 'done';window.__pgrAllowed=true;a.click();return 'allowed';}catch(e){return 'error';}})(" + JSONObject.quote(site) + ")";
        try {
            view.evaluateJavascript(script, result -> {
                if (result != null && result.contains("wait")) main.postDelayed(() -> { try { allow(view, site, attempt + 1); } catch (Exception ignored) {} }, 1000);
                else if (result != null && result.contains("allowed")) Control.event("ptc-web-auth", "access allowed");
            });
        } catch (Exception ignored) {}
    }

    /** The site (registrable domain, e.g. pokemon.com) of an https address, or "". */
    private static String site(String address) {
        try {
            Uri uri = Uri.parse(address);
            String host = uri.getHost();
            if (host == null || !"https".equalsIgnoreCase(uri.getScheme())) return "";
            host = host.toLowerCase(java.util.Locale.ROOT);
            while (host.indexOf('.') != host.lastIndexOf('.')) host = host.substring(host.indexOf('.') + 1);
            return host.indexOf('.') > 0 ? host : "";
        } catch (Exception malformed) { return ""; }
    }
    private static boolean sameSite(String first, String page) { String a = site(first); return !a.isEmpty() && a.equals(site(page)); }

    /**
     * Reports the outcome to the game's runner the way its own flow does: the pending callback id and
     * redirect scheme are set, then {@code onIntentReceived} is given the redirect (or null to cancel).
     */
    private static void finish(Object runner, int callbackId, String scheme, Uri redirect) {
        try {
            Class<?> type = runner.getClass();
            Field id = type.getDeclaredField("pendingCallbackId"), pending = type.getDeclaredField("pendingRedirectUrlScheme");
            id.setAccessible(true); pending.setAccessible(true);
            id.set(runner, Integer.valueOf(callbackId)); pending.set(runner, scheme);
            Method received = type.getMethod("onIntentReceived", Intent.class);
            received.invoke(runner, redirect == null ? null : new Intent(Intent.ACTION_VIEW, redirect));
        } catch (Throwable failure) { Control.event("ptc-web-auth", "result not delivered: " + failure.getClass().getSimpleName()); }
    }
}
