package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.net.URI;

/** Keep map filters, membership checks and sign-in on iPlateau's own mobile pages. */
final class IPlateauDialog {
    private static final String MAP = IPlateauData.SITE + "/";
    private static final String LIST = IPlateauData.SITE + "/list";
    private final Activity activity;
    private final Context ui;
    private final AlertDialog dialog;
    private final WebView web;
    private final TextView status;
    private final Button account;
    private boolean closed, paused, loading, failed, oldBrowser;
    private AlertDialog pinMap;
    private int pinRequest;

    static void show(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        try { new IPlateauDialog(activity).dialog.show(); }
        catch (RuntimeException unavailable) {
            Toast.makeText(activity, "Could not open iPlateau. Check Android System WebView.", Toast.LENGTH_LONG).show();
        }
    }

    private IPlateauDialog(Activity activity) {
        this.activity = activity;
        ui = Theme.wrap(activity);
        LinearLayout root = new LinearLayout(ui);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = new LinearLayout(ui);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Theme.dp(ui, 10);
        header.setPadding(pad, 0, pad, 0);
        root.addView(header);
        TextView title = FeedUi.text(ui, "iPlateau", 19, Theme.ink());
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        account = button(header, "Sign in", false);
        Button done = button(header, "Done", false);
        LinearLayout tabs = new LinearLayout(ui);
        tabs.setPadding(pad, 0, pad, 0);
        root.addView(tabs);
        Button map = button(tabs, "World map", true);
        Button list = button(tabs, "Hundo Monitor", true);
        status = FeedUi.text(ui, "", 13, Theme.muted());
        status.setPadding(pad, pad / 2, pad, pad);
        root.addView(status);
        web = new WebView(ui);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        IPlateauFeed.configure(web.getSettings());
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setGeolocationEnabled(false);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new Browser());
        dialog = new AlertDialog.Builder(ui).setView(root).create();
        done.setOnClickListener(v -> dialog.dismiss());
        map.setOnClickListener(v -> web.loadUrl(MAP));
        list.setOnClickListener(v -> web.loadUrl(LIST));
        account.setOnClickListener(v -> {
            if (IPlateauFeed.connected()) {
                IPlateauFeed.disconnect(activity, IPlateauSession.SIGN_IN);
                web.loadUrl(IPlateauData.SITE + "/auth/logout");
            } else web.loadUrl(LIST + "/login");
        });
        dialog.setOnKeyListener((d, key, event) -> {
            if (key != KeyEvent.KEYCODE_BACK || !web.canGoBack()) return false;
            if (event.getAction() == KeyEvent.ACTION_UP) web.goBack();
            return true;
        });
        DialogLifecycle.bind(activity, dialog, () -> {
            closed = true;
            status.removeCallbacks(tick);
            if (pinMap != null) pinMap.dismiss();
            web.stopLoading();
            root.removeView(web);
            web.destroy();
        }, () -> true, () -> { paused = true; pinRequest++; web.onPause(); }, () -> { paused = false; web.onResume(); });
        dialog.setOnShowListener(d -> {
            Theme.fullScreen(dialog);
            dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            // On older Android versions the floating window can reset its own padding after layout.
            if (android.os.Build.VERSION.SDK_INT < 30) {
                dialog.getWindow().getDecorView().setOnApplyWindowInsetsListener((v, insets) -> {
                    root.setPadding(insets.getSystemWindowInsetLeft(),
                            Math.max(insets.getStableInsetTop(), insets.getSystemWindowInsetTop()),
                            insets.getSystemWindowInsetRight(),
                            Math.max(insets.getStableInsetBottom(), insets.getSystemWindowInsetBottom()));
                    return insets;
                });
            }
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            Theme.chrome(dialog);
            web.loadUrl(MAP);
            tick.run();
        });
    }

    private Button button(LinearLayout parent, String label, boolean equal) {
        Button b = new Button(ui);
        b.setAllCaps(false); b.setText(label); b.setTextSize(14);
        Theme.setButtonBackground(b);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(equal ? 0 : -2, Theme.dp(ui, 46), equal ? 1 : 0);
        p.leftMargin = Theme.dp(ui, 4);
        parent.addView(b, p);
        return b;
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            if (closed) return;
            boolean linked = IPlateauFeed.connected();
            String action = linked ? "Sign out" : "Sign in";
            if (!action.contentEquals(account.getText())) account.setText(action);
            String line = failed ? "Couldn’t load iPlateau. Tap a view above to retry."
                : oldBrowser ? "Update Android System WebView to sign in with Discord."
                : loading ? "Loading iPlateau…"
                : linked && LIST.equals(web.getUrl()) ? "View on map opens PGRazor’s World map. Use Directions to walk, teleport or save a Favorite."
                : linked ? "Tap Directions or a map pin’s navigation button to walk, teleport or save a Favorite."
                : IPlateauSession.SIGN_IN.equals(IPlateauFeed.message()) ? "Use Discord to sign in to iPlateau."
                : IPlateauFeed.message();
            if (!line.contentEquals(status.getText())) status.setText(line);
            status.postDelayed(this, 1000);
        }
    };

    private final class Browser extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (!request.isForMainFrame()) return false;
            if (closed || paused) return true;
            try {
                URI u = URI.create(request.getUrl().toString());
                if (!IPlateauData.secure(u)) return true;
                if (IPlateauData.site(u)) {
                    String from = view.getUrl();
                    String id = IPlateauData.monitorPin(from == null ? null : URI.create(from), u);
                    if (id != null) {
                        showMonitorPin(id, u);
                        return true;
                    }
                    if ("/auth/logout".equals(u.getPath())) IPlateauFeed.disconnect(activity, "Signed out of iPlateau");
                    return false;
                }
                String host = u.getHost();
                if (discord(host)) return false;
                double[] point = IPlateauData.destination(u);
                if (point != null && view.getUrl() != null && IPlateauData.site(URI.create(view.getUrl()))) {
                    places(point[0], point[1]);
                    return true;
                }
            } catch (IllegalArgumentException ignored) {}
            toast("Open external links in your browser.");
            return true;
        }

        @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
            pinRequest++;
            loading = true;
            failed = oldBrowser = false;
        }

        @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
            if (!closed) {
                toast("iPlateau closed. Reopen Feeds to try again.");
                dialog.dismiss();
            }
            return true;
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame()) failed = true;
        }

        @Override public void onPageFinished(WebView view, String url) {
            loading = false;
            if (closed || failed || url == null) return;
            URI page;
            try { page = URI.create(url); } catch (IllegalArgumentException ignored) { return; }
            if (!IPlateauData.site(page)) {
                if (discord(page.getHost())) {
                    android.content.pm.PackageInfo engine = WebView.getCurrentWebViewPackage();
                    // Discord's scripts use optional chaining, unavailable before Chromium 80.
                    if (engine != null && engine.versionName != null) {
                        try { oldBrowser = Integer.parseInt(engine.versionName.split("[.]")[0]) < 80; }
                        catch (NumberFormatException ignored) {}
                    }
                }
                return;
            }
            String path = page.getPath();
            if ("/".equals(path) || "/list".equals(path) || path.startsWith("/id/pokemon/")) {
                IPlateauFeed.refresh(activity);
            } else if ("/login".equals(path)) {
                IPlateauFeed.disconnect(activity, IPlateauSession.SIGN_IN);
                view.clearHistory();
            }
        }
    }

    private static boolean discord(String host) {
        return "discord.com".equals(host) || "discordapp.com".equals(host) || (host != null && host.endsWith(".discord.com"));
    }

    private void showMonitorPin(String id, URI link) {
        int request = ++pinRequest;
        IPlateauData.Spawn spawn = IPlateauFeed.pin(id);
        if (spawn != null) {
            openPin(spawn.lat, spawn.lon);
            return;
        }
        // The page can show new sightings before our next refresh. Use only
        // the Directions link paired with this exact pin on the monitor.
        String script = "(function(){if(location.origin!=='" + IPlateauData.SITE + "' || "
                + "(location.pathname!=='/list' && location.pathname!=='/list/')) return null;"
                + "var path=" + org.json.JSONObject.quote(link.getRawPath()) + ";"
                + "var a=Array.from(document.links).find(function(x){return x.origin===location.origin && x.pathname===path;});"
                + "for(var p=a && a.parentElement;p && p!==document.body;p=p.parentElement){"
                + "if(p.querySelectorAll('a[href*=\"/id/pokemon/\"]').length!==1) return null;"
                + "var d=p.querySelectorAll('a[href^=\"https://www.google.com/maps/dir/\"]');"
                + "if(d.length) return d.length===1 ? d[0].href : null;"
                + "}return null;})()";
        web.evaluateJavascript(script, value -> {
            if (closed || paused || request != pinRequest) return;
            double[] point = null;
            try {
                Object url = value == null ? null : new org.json.JSONTokener(value).nextValue();
                if (url instanceof String) point = IPlateauData.destination(URI.create((String) url));
            } catch (org.json.JSONException | IllegalArgumentException ignored) {}
            if (point == null) toast("That location is unavailable. Try refreshing Hundo Monitor.");
            else openPin(point[0], point[1]);
        });
    }

    private void openPin(double lat, double lon) {
        if (closed || paused || activity.isFinishing() || activity.isDestroyed()
                || (pinMap != null && pinMap.isShowing())) return;
        try {
            pinMap = WorldMapDialog.show(activity, lat, lon,
                    (a, b) -> move(a, b, true), (a, b) -> move(a, b, false));
        } catch (RuntimeException unavailable) {
            toast("Couldn’t open the map for that Pokémon.");
        }
    }

    private void places(double lat, double lon) {
        AlertDialog child = ChoiceList.attach(new AlertDialog.Builder(ui)
            .setTitle(CoordinateClipboard.text(lat, lon)).setNegativeButton("Cancel", null).create(),
            new String[]{"Walk here", "Teleport", "Add to Favorites"}, i -> {
                if (closed || paused) return;
                if (i == 2) QuickLocationDialogs.saveFavorite(activity, lat, lon);
                else if (i == 1) TeleportDialog.confirm(activity, lat, lon, (a, b) -> move(a, b, true));
                else move(lat, lon, false);
            });
        DialogLifecycle.bind(activity, child, null);
        child.setOnShowListener(d -> Theme.chrome(child));
        child.show();
    }

    private boolean move(double lat, double lon, boolean teleport) {
        if (closed || paused || activity.isFinishing() || activity.isDestroyed()) return false;
        if (!Control.desiredEnabled()) { toast(Control.NEEDS_SPOOFING); return false; }
        if (!Control.canEnable()) { toast("Location adapter is not ready."); return false; }
        if (teleport) Control.teleport(lat, lon); else Control.walkTo(lat, lon);
        dialog.dismiss();
        return true;
    }

    private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
