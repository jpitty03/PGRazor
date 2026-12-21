package dev.pgrazor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * The on/off pill. One drawing for every place that shows it: the track and the thumb of a Switch,
 * and the end drawable of a checkbox row. Colours are read when it draws, so a theme switch only
 * needs a redraw.
 */
final class Toggle extends Drawable {
    static final int WIDTH_DP = 42, HEIGHT_DP = 24;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private final boolean track, knob;
    private boolean on, enabled = true;

    Toggle(Context c, boolean track, boolean knob) {
        density = c.getResources().getDisplayMetrics().density; this.track = track; this.knob = knob;
    }

    static void draw(Canvas c, RectF r, boolean on, boolean track, boolean knob, float knobX, Paint paint) {
        float radius = r.height() / 2f;
        if (track) {
            paint.setColor(on ? Theme.accent() : Theme.border());
            c.drawRoundRect(r, radius, radius, paint);
        }
        if (knob) {
            paint.setColor(on ? Theme.accentInk() : Theme.muted());
            c.drawCircle(knobX, r.centerY(), radius * 0.74f, paint);
        }
    }

    @Override public void draw(Canvas c) {
        rect.set(getBounds());
        float h = HEIGHT_DP * density;
        if (rect.height() > h) { float mid = rect.centerY(); rect.top = mid - h / 2f; rect.bottom = mid + h / 2f; }
        float x = !track ? rect.centerX() : on ? rect.right - rect.height() / 2f : rect.left + rect.height() / 2f;
        boolean dim = !enabled;
        if (dim) c.saveLayerAlpha(rect, 0x73);
        draw(c, rect, on, track, knob, x, paint);
        if (dim) c.restore();
    }

    @Override public boolean isStateful() { return true; }
    @Override protected boolean onStateChange(int[] states) {
        boolean checked = false, active = false;
        for (int s : states) { if (s == android.R.attr.state_checked) checked = true; if (s == android.R.attr.state_enabled) active = true; }
        if (checked == on && active == enabled) return false;
        on = checked; enabled = active; invalidateSelf(); return true;
    }
    @Override public int getIntrinsicWidth() { return Math.round((track ? WIDTH_DP : HEIGHT_DP - 3) * density); }
    @Override public int getIntrinsicHeight() { return Math.round(HEIGHT_DP * density); }
    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
