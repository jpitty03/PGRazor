package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.PowerManager;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * Monitors {@link Sensor#TYPE_PROXIMITY} when enabled and {@link Pad} is active, blacking out the
 * display and minimizing brightness while keeping the CPU, game, and background automation awake.
 */
final class ProximityPocketMode implements SensorEventListener {
    private final Activity activity;
    private final FrameLayout parent;
    private final SensorManager sensorManager;
    private final Sensor proximitySensor;
    private final PowerManager.WakeLock wakeLock;
    private View blackoutView;
    private boolean registered;
    private boolean covered;
    private boolean closed;
    private float savedBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
    private boolean hadKeepScreenOn;

    ProximityPocketMode(Activity activity, FrameLayout parent) {
        this.activity = activity;
        this.parent = parent;
        SensorManager sm = (SensorManager) activity.getSystemService(Context.SENSOR_SERVICE);
        this.sensorManager = sm;
        this.proximitySensor = sm != null ? sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) : null;
        PowerManager pm = (PowerManager) activity.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock lock = null;
        if (pm != null) {
            try {
                lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pgrazor:PocketMode");
                lock.setReferenceCounted(false);
            } catch (RuntimeException ignored) {
                lock = null;
            }
        }
        this.wakeLock = lock;

        blackoutView = new View(activity);
        blackoutView.setBackgroundColor(Color.BLACK);
        blackoutView.setClickable(true);
        blackoutView.setFocusable(true);
        blackoutView.setContentDescription("Pocket mode active; uncover proximity sensor to restore screen.");
        blackoutView.setVisibility(View.GONE);
        parent.addView(blackoutView, new FrameLayout.LayoutParams(-1, -1));
    }

    /** Registers or unregisters the proximity listener to match the user's current toggle state. */
    void sync(boolean enabled) {
        if (closed || !enabled) {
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
        setCovered(near);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // No action required for proximity sensor accuracy changes.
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
            acquireWakeLock();
        } else {
            if (blackoutView != null) {
                blackoutView.setVisibility(View.GONE);
            }
            applyDisplayPowerSaving(false);
            releaseWakeLock();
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

    private void acquireWakeLock() {
        if (wakeLock == null) return;
        try {
            if (!wakeLock.isHeld()) wakeLock.acquire();
        } catch (RuntimeException ignored) {
        }
    }

    private void releaseWakeLock() {
        if (wakeLock == null) return;
        try {
            if (wakeLock.isHeld()) wakeLock.release();
        } catch (RuntimeException ignored) {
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
        unregister();
        setCovered(false);
        if (blackoutView != null) {
            parent.removeView(blackoutView);
            blackoutView = null;
        }
    }
}
