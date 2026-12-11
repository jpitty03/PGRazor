package dev.pgrazor;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Rational;
import android.widget.Toast;

/**
 * The game in Android's picture-in-picture window. The patched build declares the game's activity as
 * supporting it; PGRazor Root runs in the official game, whose manifest does not, so the entry reports
 * that instead. Android's own controls on the small window (tap it, then the expand button) bring the
 * game back to full screen; so does a double tap, because those controls proved unreliable with an
 * emulator's mouse: a double tap resizes the small window, which {@link #watch} takes as the request.
 */
final class PipMode {
    private PipMode() {}

    /** True while the game is shown in the small window. */
    static boolean active(Activity activity) {
        return Build.VERSION.SDK_INT >= 24 && activity != null && activity.isInPictureInPictureMode();
    }

    /** When the last request to shrink was accepted; the pause that follows it can arrive before Android reports the mode. */
    private static volatile long enteredAt;

    /** True when a pause of {@code activity} is the move into the small window, or happens inside it. */
    static boolean keeps(Activity activity) {
        long age = SystemClock.elapsedRealtime() - enteredAt;
        return active(activity) || (enteredAt != 0 && age >= 0 && age < 3000);
    }

    private static int baseWidth, baseHeight;
    private static long settledAt;

    /**
     * Called every Pad tick while the game is small: once the window has settled, a change of its size
     * (a double tap or a pinch) returns the game to full screen.
     */
    static void watch(Activity activity, boolean started) {
        long now = SystemClock.elapsedRealtime();
        if (started) { baseWidth = baseHeight = 0; settledAt = now + 1500; return; }
        if (now < settledAt) return;
        int w = activity.getWindow().getDecorView().getWidth(), h = activity.getWindow().getDecorView().getHeight();
        if (w <= 0 || h <= 0) return;
        if (baseWidth == 0) { baseWidth = w; baseHeight = h; return; }
        if (Math.abs(w - baseWidth) * 25 <= baseWidth && Math.abs(h - baseHeight) * 25 <= baseHeight) return;
        settledAt = now + 3000; baseWidth = baseHeight = 0;
        expand(activity);
    }

    /** Brings the game back to full screen, as tapping its launcher icon does. */
    static void expand(Activity activity) {
        try {
            Intent launch = activity.getPackageManager().getLaunchIntentForPackage(activity.getPackageName());
            if (launch == null) launch = new Intent(activity, activity.getClass());
            activity.startActivity(launch);
            Control.event("pip", "expand requested");
        } catch (RuntimeException failed) {
            Control.event("pip", "expand failed: " + failed.getClass().getSimpleName());
        }
    }

    /** Shrinks the game into the small window, or says why it cannot. */
    static void enter(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        String problem = null;
        if (Build.VERSION.SDK_INT < 26 || !activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            problem = "This device has no mini window";
        } else {
            try {
                int w = activity.getWindow().getDecorView().getWidth(), h = activity.getWindow().getDecorView().getHeight();
                PictureInPictureParams.Builder params = new PictureInPictureParams.Builder();
                // Android accepts ratios between 1:2.39 and 2.39:1.
                if (w > 0 && h > 0) {
                    double ratio = Math.max(1 / 2.39, Math.min(2.39, (double) w / h));
                    params.setAspectRatio(new Rational((int) Math.round(ratio * 1000), 1000));
                }
                enteredAt = SystemClock.elapsedRealtime();
                if (!activity.enterPictureInPictureMode(params.build())) { enteredAt = 0; problem = "Mini window is turned off for this app"; }
            } catch (IllegalStateException unsupported) {
                enteredAt = 0;
                problem = PgAssets.rooted() ? "Not available in PGRazor Root" : "Mini window is not available";
            } catch (RuntimeException failed) {
                enteredAt = 0;
                problem = "Mini window is not available";
            }
        }
        Control.event("pip", problem == null ? "entered" : "refused: " + problem);
        if (problem != null) Toast.makeText(activity, problem, Toast.LENGTH_SHORT).show();
    }
}
