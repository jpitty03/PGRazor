package dev.pgrazor;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * Monitors {@link Sensor#TYPE_PROXIMITY} when enabled and {@link Pad} is active, showing a
 * dedicated full-bleed black {@link Dialog} window (hiding status/navigation bars and minimizing
 * brightness) once the sensor stays covered for 5 seconds, while keeping the underlying game activity resumed.
 */
final class ProximityPocketMode implements SensorEventListener {
    /** Covered this long before the screen goes black, so a hand passing over it does not blank it. */
    private static final long COVER_DELAY_MS = 5000L;

    private final Activity activity;
    private final FrameLayout parent;
    private final SensorManager sensorManager;
    private final Sensor proximitySensor;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Dialog blackoutDialog;
    private boolean registered;
    private boolean coverPending;
    private boolean covered;
    private boolean closed;
    private final Runnable applyCover = () -> {
        coverPending = false;
        if (!closed && registered) setCovered(true);
    };
    private final ViewTreeObserver.OnWindowFocusChangeListener focusListener = hasFocus -> {
        if (!hasFocus && !covered) {
            cancelPendingCover();
        }
    };

    ProximityPocketMode(Activity activity, FrameLayout parent) {
        this.activity = activity;
        this.parent = parent;
        SensorManager sm = (SensorManager) activity.getSystemService(Context.SENSOR_SERVICE);
        this.sensorManager = sm;
        this.proximitySensor = sm != null ? sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) : null;
        parent.getViewTreeObserver().addOnWindowFocusChangeListener(focusListener);
    }

    /** Registers or unregisters the proximity listener to match the user's current toggle state. */
    void sync(boolean enabled) {
        if (closed || !enabled) {
            cancelPendingCover();
            unregister();
            setCovered(false);
            return;
        }
        if (!registered && sensorManager != null && proximitySensor != null) {
            registered = sensorManager.registerListener(this, proximitySensor, SensorManager.SENSOR_DELAY_NORMAL);
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (closed || !registered || event == null || event.sensor == null
                || event.sensor.getType() != Sensor.TYPE_PROXIMITY
                || event.values == null || event.values.length == 0
                || proximitySensor == null) {
            return;
        }
        float distance = event.values[0];
        boolean near = distance < proximitySensor.getMaximumRange();
        if (near) {
            if (!covered && !coverPending) {
                coverPending = true;
                handler.postDelayed(applyCover, COVER_DELAY_MS);
            }
        } else {
            cancelPendingCover();
            setCovered(false);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // No action required for proximity sensor accuracy changes.
    }

    private void cancelPendingCover() {
        if (coverPending) {
            coverPending = false;
            handler.removeCallbacks(applyCover);
        }
    }

    private void setCovered(boolean near) {
        if (covered == near) return;
        covered = near;
        Control.setPocketBlackout(near);
        if (near) {
            showBlackoutDialog();
        } else {
            dismissBlackoutDialog();
        }
    }

    private void showBlackoutDialog() {
        if (closed || activity.isFinishing() || activity.isDestroyed()) return;
        dismissBlackoutDialog();

        Dialog dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);

        View root = new View(activity);
        root.setBackgroundColor(Color.BLACK);
        root.setClickable(true);
        root.setFocusable(true);
        root.setContentDescription("Pocket mode active; uncover proximity sensor or tap to restore screen.");
        root.setOnClickListener(v -> {
            cancelPendingCover();
            setCovered(false);
        });
        dialog.setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF;
            lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
            window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_FULLSCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
            }
            dialog.setOnShowListener(d -> hideSystemBars(window));
        }

        blackoutDialog = dialog;
        dialog.show();
        if (window != null) {
            hideSystemBars(window);
        }
    }

    private static void hideSystemBars(Window window) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getDecorView().getWindowInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    private void dismissBlackoutDialog() {
        Dialog dialog = blackoutDialog;
        blackoutDialog = null;
        if (dialog != null && dialog.isShowing()) {
            try {
                dialog.dismiss();
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void unregister() {
        if (registered && sensorManager != null) {
            sensorManager.unregisterListener(this);
            registered = false;
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        cancelPendingCover();
        unregister();
        setCovered(false);
        dismissBlackoutDialog();
        if (parent != null) {
            parent.getViewTreeObserver().removeOnWindowFocusChangeListener(focusListener);
        }
    }
}
