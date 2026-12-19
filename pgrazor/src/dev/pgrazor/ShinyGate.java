package dev.pgrazor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

/**
 * Block non-shiny (Catch & Collect > Throws). The native map tap hook (shiny_gate.inc) checks a tapped Pokémon
 * and keeps a non-shiny one closed; this class only shows where those are: a crossed-out sparkle above
 * each one's head, from the "shiny-marks" events ("x,y;x,y", 0..1 of the screen, y down).
 */
public final class ShinyGate {
    private ShinyGate() {}

    private static volatile float[] marks = new float[0];
    private static volatile long marksAt;

    /** A "shiny-marks" event. Malformed text hides every mark. */
    static void marks(String detail) {
        float[] next = parse(detail);
        marks = next == null ? new float[0] : next;
        marksAt = SystemClock.elapsedRealtime();
    }

    static float[] parse(String detail) {
        if (detail == null || detail.isEmpty()) return new float[0];
        String[] points = detail.split(";", -1);
        if (points.length > 24) return null;
        float[] out = new float[points.length * 2];
        for (int i = 0; i < points.length; i++) {
            String[] xy = points[i].split(",", -1);
            if (xy.length != 2) return null;
            try {
                float x = Float.parseFloat(xy[0]), y = Float.parseFloat(xy[1]);
                if (!(x >= 0 && x <= 1 && y >= 0 && y <= 1)) return null;
                out[i * 2] = x; out[i * 2 + 1] = y;
            } catch (NumberFormatException e) { return null; }
        }
        return out;
    }

    /** The marks to draw: none once the native side has been quiet for 1.5 s or the setting is off. */
    static float[] visibleMarks() {
        if (!Control.blockNonShiny() || SystemClock.elapsedRealtime() - marksAt > 1500) return new float[0];
        return marks;
    }

    /** Full-screen, untouchable layer that draws the marks. */
    static final class Layer extends View {
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), slash = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float[] drawn = new float[0];

        Layer(Context context) {
            super(context);
            float density = context.getResources().getDisplayMetrics().density;
            text.setTextSize(15 * density); text.setTextAlign(Paint.Align.CENTER); text.setAlpha(190);
            text.setShadowLayer(3 * density, 0, 0, Color.BLACK);
            slash.setColor(0xFFE53935); slash.setStrokeWidth(2.5f * density); slash.setStrokeCap(Paint.Cap.ROUND);
            slash.setShadowLayer(2 * density, 0, 0, Color.BLACK);
            setClickable(false); setFocusable(false); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setWillNotDraw(false);
        }

        /** Redraws only when the marks moved. */
        void sync(boolean hidden) {
            float[] next = hidden ? new float[0] : visibleMarks();
            if (java.util.Arrays.equals(next, drawn)) return;
            drawn = next; invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float density = getResources().getDisplayMetrics().density, r = 8 * density;
            for (int i = 0; i + 1 < drawn.length; i += 2) {
                // The point is the top of the Pokémon; the symbol sits just above it.
                float x = drawn[i] * getWidth(), y = drawn[i + 1] * getHeight() - 14 * density;
                canvas.drawText("✨", x, y + 5 * density, text);
                canvas.drawLine(x - r, y + r, x + r, y - r, slash);
            }
        }
    }
}
