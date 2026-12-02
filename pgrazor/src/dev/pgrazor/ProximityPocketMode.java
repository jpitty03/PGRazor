package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * Monitors {@link Sensor#TYPE_PROXIMITY} when enabled and {@link Pad} is active, blacking out the
 * display and minimizing brightness after a short cover debounce while keeping the game awake.
 */
final class ProximityPocketMode implements SensorEventListener {
    private static final long COVER_DELAY_MS = 500L;

    private final Activity activity;
    private final FrameLayout parent;
    private final SensorManager sensorManager;
    private final Sensor proximitySensor;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private View blackoutView;
    private boolean registered;
    private boolean coverPending;
    private boolean covered;
    private boolean closed;
    private float savedBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
    private boolean hadKeepScreenOn;
    private final Runnable applyCover = () -> {
        coverPending = false;
        if (!closed && registered) setCovered(true);
    };
    private final ViewTreeObserver.OnWindowFocusChangeListener focusListener = hasFocus -> {
        if (!hasFocus) {
            cancelPendingCover();
            setCovered(false);
        }
    };

    ProximityPocketMode(Activity activity, FrameLayout parent) {
        this.activity = activity;
        this.parent = parent;
        SensorManager sm = (SensorManager) activity.getSystemService(Context.SENSOR_SERVICE);
        this.sensorManager = sm;
        this.proximitySensor = sm != null ? sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) : null;

        blackoutView = new View(activity);
        blackoutView.setBackgroundColor(Color.BLACK);
        blackoutView.setClickable(true);
        blackoutView.setFocusable(true);
        blackoutView.setContentDescription("Pocket mode active; uncover proximity sensor or tap to restore screen.");
        blackoutView.setOnClickListener(v -> {
            cancelPendingCover();
            setCovered(false);
        });
        blackoutView.setVisibility(View.GONE);
        parent.addView(blackoutView, new FrameLayout.LayoutParams(-1, -1));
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
            if (blackoutView != null) {
                blackoutView.bringToFront();
                blackoutView.setVisibility(View.VISIBLE);
            }
            applyDisplayPowerSaving(true);
        } else {
            if (blackoutView != null) {
                blackoutView.setVisibility(View.GONE);
            }
            applyDisplayPowerSaving(false);
        }
    }

    private void applyDisplayPowerSaving(boolean dim) {
        Window window = activity.getWindow();
        if (window == null) return;
        WindowManager.LayoutParams lp = window.getAttributes();
        if (dim) {
            savedBrightness = lp.screenBrightness;
            hadKeepScreenOn = (lp.flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0;
            lp.screenBrightness = 0.0f;
            window.setAttributes(lp);
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            lp.screenBrightness = savedBrightness;
            window.setAttributes(lp);
            if (!hadKeepScreenOn) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
        if (parent != null) {
            parent.getViewTreeObserver().removeOnWindowFocusChangeListener(focusListener);
        }
        if (blackoutView != null) {
            blackoutView.setOnClickListener(null);
            parent.removeView(blackoutView);
            blackoutView = null;
        }
    }
}
