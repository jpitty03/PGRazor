package dev.pgrazor;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.util.Map;
import org.json.JSONTokener;

/**
 * Uses the same first-party browser session as the map. WebView owns sign-in and cookies.
 * Only the Hundo Monitor JSON is read. No bridge, headers, or login pages enter the parser.
 * Requests are coalesced on the main thread. Sniper never waits on the browser.
 */
final class IPlateauFeed {
    private IPlateauFeed() {}
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String PREFS = "pgrazor-iplateau";
    private static Request active;
    private static final IPlateauSession SESSION = new IPlateauSession();

    static IPlateauData.Spawn pin(String id) { return SESSION.pin(id, System.currentTimeMillis()); }
    static boolean connected() { return SESSION.connected(); }
    static String message() { return SESSION.message(); }
    static IPlateauData latest() { return SESSION.latest(SystemClock.elapsedRealtime()); }

    // A local hint allows revalidation after restarting. Never grant access from the hint alone.
    static void recheck(Context context) {
        if (context.getSharedPreferences(PREFS, 0).getBoolean("linked", false)) refresh(context);
    }

    static void refresh(Context context) {
        long generation = SESSION.generation();
        if (!SESSION.due(SystemClock.elapsedRealtime())) return;
        Context app = context.getApplicationContext();
        MAIN.post(() -> {
            if (active != null || !SESSION.begin(generation, SystemClock.elapsedRealtime())) return;
            active = new Request(app);
            active.start();
        });
    }

    static void disconnect(Context context, String reason) {
        if (active != null) active.close();
        SESSION.disconnect(reason);
        context.getSharedPreferences(PREFS, 0).edit().remove("linked").apply();
        ShundoSniper.plateauDisconnected();
    }

    static void configure(WebSettings settings) {
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setJavaScriptEnabled(true);
    }

    private static final class Request extends WebViewClient {
        final Context app;
        final Runnable timeout = () -> fail(0, 0);
        WebView browser;
        boolean reading;
        Request(Context app) { this.app = app; }

        void start() {
            MAIN.postDelayed(timeout, 20000);
            try {
                browser = new WebView(app);
                configure(browser.getSettings());
                browser.getSettings().setCacheMode(WebSettings.LOAD_NO_CACHE);
                browser.setWebViewClient(this);
                browser.loadUrl(IPlateauData.HUNDOS);
            } catch (RuntimeException unavailable) { fail(0, 0); }
        }

        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if (!r.isForMainFrame() || IPlateauData.HUNDOS.equals(r.getUrl().toString())) return false;
            MAIN.post(() -> fail(401, 0));
            return true;
        }

        @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail detail) {
            fail(0, 0);
            return true;
        }

        @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (r.isForMainFrame()) fail(0, 0);
        }

        @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse response) {
            if (!r.isForMainFrame()) return;
            long retry = 0;
            Map<String,String> headers = response.getResponseHeaders();
            if (headers != null) for (Map.Entry<String,String> h : headers.entrySet()) {
                if ("Retry-After".equalsIgnoreCase(h.getKey())) {
                    try { retry = 1000L * Integer.parseInt(h.getValue().trim()); }
                    catch (NumberFormatException ignored) {}
                }
            }
            fail(response.getStatusCode(), retry);
        }

        @Override public void onPageFinished(WebView v, String url) {
            if (active != this || reading) return;
            if (!IPlateauData.HUNDOS.equals(url) || !url.equals(v.getUrl())) { fail(401, 0); return; }
            reading = true;
            // Keep the payload as text through WebView, including all 20 digits of an encounter ID.
            v.evaluateJavascript("(function(){ if(location.href !== '" + IPlateauData.HUNDOS + "') return null;"
                    + "var body=document.querySelector('pre') || document.body;"
                    + "return body && body.textContent.length <= " + IPlateauData.MAX_CHARS
                    + " ? body.textContent : null; })()", value -> {
                if (active != this) return;
                new Thread(() -> {
                    try {
                        Object text = new JSONTokener(value).nextValue();
                        IPlateauData data = new IPlateauData((String) text, System.currentTimeMillis());
                        MAIN.post(() -> accept(data));
                    } catch (Exception invalid) { MAIN.post(() -> fail(0, 0)); }
                }, "pgrazor-iplateau").start();
            });
        }

        void accept(IPlateauData data) {
            if (active != this) return;
            close();
            if (!connected()) app.getSharedPreferences(PREFS, 0).edit().putBoolean("linked", true).apply();
            SESSION.accept(data, SystemClock.elapsedRealtime());
        }

        void fail(int code, long retry) {
            if (active != this) return;
            if (code == 401 || code == 403) {
                disconnect(app, code == 401 ? IPlateauSession.SIGN_IN : "Check your iPlateau map access");
                return;
            }
            close();
            SESSION.retryLater(code, retry, SystemClock.elapsedRealtime());
        }

        void close() {
            active = null;
            MAIN.removeCallbacks(timeout);
            if (browser != null) {
                WebView old = browser;
                browser = null;
                MAIN.post(() -> { old.stopLoading(); old.destroy(); });
            }
        }
    }
}
