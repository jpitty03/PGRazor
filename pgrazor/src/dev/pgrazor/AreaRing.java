package dev.pgrazor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.View;

import java.lang.ref.WeakReference;

/**
 * Area catch (Catch & Collect > Auto throw). The native side (area_catch.inc) catches every Pokémon around a
 * tapped one; this class only shows the area: a ring that grows out from it and fades, drawn from the
 * "area-ring" event ("cx,cy;x,y;...", 0..1 of the screen, y down, the centre first, then the ring as the
 * map camera sees it).
 */
public final class AreaRing {
    private AreaRing() {}

    static final long GROW_MS = 220, SHOW_MS = 900;
    private static volatile float[] ring;
    private static volatile long shownAt;
    private static volatile WeakReference<Layer> layer = new WeakReference<>(null);

    /** An "area-ring" event. Malformed text shows nothing. */
    static void show(String detail) {
        float[] next = parse(detail);
        if (next == null) return;
        ring = next;
        shownAt = SystemClock.elapsedRealtime();
        Layer l = layer.get();
        if (l != null) l.postInvalidateOnAnimation();
    }

    /**
     * An "area-sound" event ("pokemon,volume"): an Area catch scooped more than the tapped Pokémon. volume is the
     * game's Sound effects level, 0..100 (0 muted, so silent); -1 when the native side could not read it.
     */
    static void scooped(String detail) {
        try {
            String[] p = detail.split(",", -1);
            int pokemon = Integer.parseInt(p[0].trim()), volume = Integer.parseInt(p[1].trim());
            if (p.length == 2 && pokemon > 0 && volume != 0) AreaSound.play(pokemon, volume < 0 ? 100 : Math.min(100, volume));
        } catch (RuntimeException ignored) {}
    }

    static float[] parse(String detail) {
        if (detail == null || detail.isEmpty()) return null;
        String[] points = detail.split(";", -1);
        if (points.length < 9 || points.length > 64) return null;
        float[] out = new float[points.length * 2];
        for (int i = 0; i < points.length; i++) {
            String[] xy = points[i].split(",", -1);
            if (xy.length != 2) return null;
            try {
                float x = Float.parseFloat(xy[0]), y = Float.parseFloat(xy[1]);
                if (!(x > -2 && x < 3 && y > -2 && y < 3)) return null;
                if (i == 0 && !(x >= 0 && x <= 1 && y >= 0 && y <= 1)) return null;
                out[i * 2] = x; out[i * 2 + 1] = y;
            } catch (NumberFormatException e) { return null; }
        }
        return out;
    }

    /** Full-screen, untouchable layer that draws the ring while it is showing. */
    static final class Layer extends View {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private boolean hidden;

        Layer(Context context) {
            super(context);
            float density = context.getResources().getDisplayMetrics().density;
            stroke.setStyle(Paint.Style.STROKE); stroke.setStrokeWidth(3 * density); stroke.setColor(0xFF4DD0E1);
            stroke.setShadowLayer(3 * density, 0, 0, 0x99000000);
            fill.setStyle(Paint.Style.FILL); fill.setColor(0xFF4DD0E1);
            setClickable(false); setFocusable(false); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setWillNotDraw(false);
            layer = new WeakReference<>(this);
        }

        void sync(boolean hide) {
            if (hide == hidden) return;
            hidden = hide; invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float[] r = ring;
            long age = SystemClock.elapsedRealtime() - shownAt;
            if (hidden || r == null || age < 0 || age > SHOW_MS) return;
            float w = getWidth(), h = getHeight(), cx = r[0] * w, cy = r[1] * h;
            // Grows out from the finger, then fades.
            float grow = Math.min(1f, age / (float) GROW_MS);
            grow = 1 - (1 - grow) * (1 - grow);
            float fade = age <= GROW_MS ? 1f : 1f - (age - GROW_MS) / (float) (SHOW_MS - GROW_MS);
            path.rewind();
            for (int i = 2; i + 1 < r.length; i += 2) {
                float x = cx + (r[i] * w - cx) * grow, y = cy + (r[i + 1] * h - cy) * grow;
                if (i == 2) path.moveTo(x, y); else path.lineTo(x, y);
            }
            path.close();
            fill.setAlpha(Math.round(60 * fade));
            stroke.setAlpha(Math.round(230 * fade));
            canvas.drawPath(path, fill);
            canvas.drawPath(path, stroke);
            postInvalidateOnAnimation();
        }
    }
}
