package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.SystemClock;
import android.widget.Toast;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class NestDialog {
    private NestDialog() {}
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d HH:mm 'UTC'", Locale.US)
        .withZone(ZoneOffset.UTC);
    private static PoGoNest cache;
    private static long retryAt;

    private static synchronized PoGoNest read() {
        long now = System.currentTimeMillis()/1000;
        if (cache != null && !cache.active(now)) { cache = null; retryAt = 0; }
        if (SystemClock.elapsedRealtime() >= retryAt) {
            try {
                cache = PoGoNest.download();
                retryAt = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(15);
            } catch (java.io.IOException | RuntimeException unavailable) {
                retryAt = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(1);
            }
        }
        return cache;
    }

    static void show(Activity activity) {
        NearbyFeeds feeds = NearbyFeeds.get(activity);
        AlertDialog loading = Theme.builder(Theme.wrap(activity)).setTitle("Nests")
            .setMessage("Checking PoGO Nest…").setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(activity, loading, null);
        loading.show();
        new Thread(() -> {
            PoGoNest page = read();
            activity.runOnUiThread(() -> {
                if (!loading.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
                loading.dismiss();
                if (page == null || !page.active(System.currentTimeMillis()/1000)) {
                    note(activity,"PoGO Nest unavailable. Try again later.");
                    return;
                }
                if (page.reports.isEmpty()) { note(activity,"No current nest reports."); return; }
                display(activity, feeds, page);
            });
        }, "pgrazor-nests").start();
    }

    private static void display(Activity activity, NearbyFeeds feeds, PoGoNest page) {
        List<PoGoNest.Report> rows = new ArrayList<>(page.reports);
        double lat = Control.currentLatitude(), lon = Control.currentLongitude();
        boolean position = NearbyData.validPosition(lat,lon);
        if (position) rows.sort(java.util.Comparator.comparingDouble(r -> NearbyData.distanceMeters(lat,lon,r.lat,r.lon)));
        String[] labels = new String[rows.size()];
        for (int i=0; i<labels.length; i++) {
            PoGoNest.Report r = rows.get(i);
            String distance = position ? String.format(Locale.getDefault()," · %.1f km",
                NearbyData.distanceMeters(lat,lon,r.lat,r.lon)/1000) : "";
            labels[i] = feeds.speciesName(r.dex) + distance + "\n" + r.place + " · " + DATE.format(Instant.ofEpochSecond(r.at));
        }
        AlertDialog dialog = Theme.builder(Theme.wrap(activity)).setTitle("PoGO Nest · recent reports")
            .setNegativeButton("Close", null).create();
        ChoiceList.attach(dialog, labels, index -> {
            if (!page.active(System.currentTimeMillis()/1000)) { note(activity,"Reports expired. Reopen Nests."); return; }
            PoGoNest.Report r = rows.get(index);
            WorldMapDialog.show(activity,r.lat,r.lon,
                (x,y) -> move(activity,x,y,true), (x,y) -> move(activity,x,y,false));
        });
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> { Theme.applyPanelMinimumWidth(dialog); Theme.chrome(dialog); });
        dialog.show();
    }

    private static boolean move(Activity activity, double lat, double lon, boolean teleport) {
        if (!Control.canEnable()) { note(activity,"Location adapter is not ready."); return false; }
        if (teleport) Control.teleport(lat,lon); else Control.walkTo(lat,lon);
        return true;
    }

    private static void note(Activity activity, String text) {
        Toast.makeText(activity,text,Toast.LENGTH_SHORT).show();
    }
}
