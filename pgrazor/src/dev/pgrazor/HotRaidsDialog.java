package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Feeds > Hot raids: raids with the most players, from the PGRazor Live server, which combines the public
 * hot raids feed with raids PGRazor users report while sharing on the live map. Needs the Shundo Sniper
 * Discord sign-in (the same members-only access). Tap a raid to teleport there.
 */
final class HotRaidsDialog {
    private HotRaidsDialog() {}

    static final double NEAR_KM = 50;
    private static final long REFRESH_MS = 60_000;
    private static boolean near;   // "Near me" (within NEAR_KM) instead of worldwide; main thread

    static final class Raid {
        final double lat, lon, distanceKm;
        final int dex, level, players, reports;
        final String name, kind, sources;
        final long startsAt, endsAt;
        Raid(JSONObject o) {
            lat = o.optDouble("lat", Double.NaN); lon = o.optDouble("lon", Double.NaN);
            distanceKm = o.optDouble("distance_km", Double.NaN);
            dex = o.optInt("dex", 0); level = o.optInt("level", 0);
            players = o.isNull("players") ? 0 : o.optInt("players", 0); reports = o.optInt("reports", 0);
            String species = o.optString("species", "");
            name = !species.isEmpty() && !"null".equals(species) ? species : dex > 0 ? ShundoSniper.speciesName(dex, "#" + dex) : "Egg";
            kind = o.optString("kind", "raid");
            JSONArray s = o.optJSONArray("sources");
            boolean hot = false, ours = false;
            for (int i = 0; s != null && i < s.length(); i++) { String v = s.optString(i); hot |= "raisel".equals(v); ours |= "pgrazor".equals(v); }
            sources = ours && hot ? "Hot raids + PGRazor" : ours ? "PGRazor" : "Hot raids";
            startsAt = millis(o.optLong("starts_at", 0)); endsAt = millis(o.optLong("ends_at", 0));
        }
        boolean valid(long now) { return CooldownState.valid(lat, lon) && endsAt > now; }
    }

    // The server's times are epoch seconds or milliseconds; both become milliseconds.
    static long millis(long t) { return t > 0 && t < 100_000_000_000L ? t * 1000 : t; }

    /** The raid tier from the game's RaidLevel number (as the server sends it); Max Battles are star counts. */
    static String tier(String kind, int level) {
        if ("max".equals(kind)) return level > 0 ? level + "★ Max" : "Max";
        switch (level) {
            case 1: case 2: case 3: case 4: case 5: return level + "★";
            case 6: return "Mega";
            case 7: return "Mega Legendary";
            case 8: return "Ultra Beast";
            case 9: return "Elite";
            case 10: return "Primal";
            case 11: case 12: case 13: case 14: case 15: return "Shadow " + (level - 10) + "★";
            default: return "Raid";
        }
    }

    static String when(Raid r, long now) {
        if (r.startsAt > now) return "starts in " + minutes(r.startsAt - now);
        return "ends in " + minutes(r.endsAt - now);
    }
    private static String minutes(long ms) { long m = Math.max(1, (ms + 59_999) / 60_000); return m + " min"; }

    static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (!SniperAccess.signedIn(activity)) {
            AlertDialog ask = new AlertDialog.Builder(MapTheme.wrap(activity)).setTitle("Hot raids")
                .setMessage("Sign in to Shundo Sniper with Discord first.")
                .setNegativeButton("Cancel", null).setPositiveButton("Sign in", (d, w) -> SniperAccess.signIn(activity)).create();
            DialogLifecycle.bind(activity, ask, null);
            ask.setOnShowListener(d -> MapTheme.styleButtons(ask));
            ask.show();
            return;
        }
        Context ui = MapTheme.wrap(activity);
        Handler main = new Handler(Looper.getMainLooper());
        LinearLayout root = new LinearLayout(ui); root.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(ui, 12); root.setPadding(pad, pad, pad, pad);
        TextView status = new TextView(ui); status.setTextSize(12); status.setText("Loading…"); root.addView(status);
        ScrollView scroll = new ScrollView(ui); LinearLayout rows = new LinearLayout(ui); rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Hot raids").setView(root)
            .setNegativeButton("Close", null).setNeutralButton(near ? "Worldwide" : "Near me", null).setPositiveButton("Refresh", null).create();
        // again: Refresh or the Near me toggle was tapped during a load; it runs once that load is done.
        boolean[] closed = {false}, loading = {false}, again = {false};
        Runnable[] load = new Runnable[1];
        load[0] = () -> {
            main.removeCallbacks(load[0]);
            if (closed[0]) return;
            if (loading[0]) { again[0] = true; return; }
            loading[0] = true; status.setText("Loading…");
            double lat = Control.engine.latitude, lon = Control.engine.longitude;
            boolean nearNow = near;
            Thread t = new Thread(() -> {
                List<Raid> raids = new ArrayList<>(); String error = null;
                try {
                    JSONObject body = new JSONObject().put("limit", 150);
                    if (CooldownState.valid(lat, lon)) { body.put("lat", lat).put("lon", lon); if (nearNow) body.put("radius_km", NEAR_KM); }
                    JSONArray list = new JSONObject(SniperAccess.call(activity.getApplicationContext(), "/v1/raids", body.toString())).optJSONArray("raids");
                    long now = System.currentTimeMillis();
                    for (int i = 0; list != null && i < list.length(); i++) {
                        JSONObject o = list.optJSONObject(i);
                        if (o == null) continue;
                        Raid r = new Raid(o);
                        if (r.valid(now)) raids.add(r);
                    }
                } catch (SniperAccess.Denied d) { error = d.notMember ? "Discord: you are no longer in the PGRazor Discord server." : "Discord: sign in again under Shundo Sniper."; }
                catch (SniperAccess.Status s) { error = s.code == 404 ? "Hot raids aren't available yet." : s.code == 429 ? "Too many refreshes; try again in a minute." : "Server error " + s.code + "."; }
                catch (Exception e) { error = "No connection."; }
                String failure = error;
                main.post(() -> {
                    loading[0] = false;
                    if (closed[0]) return;
                    if (again[0] || nearNow != near) { again[0] = false; load[0].run(); return; }   // stale: load the current choice
                    if (failure != null) status.setText(failure);
                    else fill(activity, ui, dialog, rows, status, raids, nearNow);
                    main.postDelayed(load[0], REFRESH_MS);
                });
            }, "pgrazor-hot-raids");
            t.setDaemon(true); t.start();
        };
        DialogLifecycle.bind(activity, dialog, () -> { closed[0] = true; main.removeCallbacks(load[0]); });
        dialog.setOnShowListener(d -> {
            MapTheme.fullScreen(dialog); MapTheme.style(root); MapTheme.styleButtons(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> load[0].run());
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                near = !near; ((TextView) v).setText(near ? "Worldwide" : "Near me"); load[0].run();
            });
            load[0].run();
        });
        dialog.show();
    }

    private static void fill(Activity activity, Context ui, AlertDialog dialog, LinearLayout rows, TextView status, List<Raid> raids, boolean nearNow) {
        rows.removeAllViews();
        long now = System.currentTimeMillis();
        status.setText(raids.isEmpty() ? (nearNow ? "No raids within " + (int) NEAR_KM + " km." : "No raids right now.")
            : raids.size() + (raids.size() == 1 ? " raid" : " raids") + (nearNow ? " within " + (int) NEAR_KM + " km" : "") + ". Tap to teleport.");
        int pad = MapTheme.dp(ui, 10);
        for (Raid r : raids) {
            TextView row = new TextView(ui); row.setTextSize(15); row.setPadding(pad, pad, pad, pad);
            row.setClickable(true); row.setFocusable(true);
            StringBuilder line = new StringBuilder(r.name).append(" · ").append(tier(r.kind, r.level));
            if (r.players > 0) line.append(" · ").append(r.players).append(r.players == 1 ? " player" : " players");
            StringBuilder second = new StringBuilder(when(r, now));
            if (Double.isFinite(r.distanceKm)) second.append(String.format(Locale.US, " · %.0f km", r.distanceKm));
            second.append(" · ").append(r.sources);
            row.setText(line + "\n" + second);
            row.setOnClickListener(v -> {
                if (!r.valid(System.currentTimeMillis())) { Toast.makeText(activity, "That raid has ended.", Toast.LENGTH_SHORT).show(); return; }
                TeleportDialog.confirm(activity, r.lat, r.lon, (lat, lon) -> {
                    if (!Control.canEnable()) { Toast.makeText(activity, "Location adapter is not ready.", Toast.LENGTH_SHORT).show(); return false; }
                    Control.teleport(lat, lon); dialog.dismiss(); return true;
                });
            });
            rows.addView(row);
        }
        MapTheme.style(rows);
    }
}
