package dev.pgrazor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.TextView;

/**
 * An icon in its feature colour: on a tinted rounded square (rows), a tinted circle (pages, dialogs)
 * or a solid fill (what is on or running). Colours are read when it draws, so a theme switch only
 * needs a redraw.
 */
final class IconTile extends Drawable {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = RailIcon.stroke();
    private final RectF box = new RectF();
    private final float density;
    private final int sizeDp;
    private final String icon;
    private final Hue hue;
    private boolean round, solid, bare, enabled = true;

    IconTile(Context c, String icon, Hue hue, int sizeDp) {
        density = c.getResources().getDisplayMetrics().density;
        this.icon = icon; this.hue = hue; this.sizeDp = sizeDp;
    }
    IconTile round() { round = true; return this; }
    IconTile solid() { solid = true; return this; }
    /** The icon alone, without a tile behind it. */
    IconTile bare() { bare = true; return this; }

    /** A view that shows only this tile. */
    static View view(Context c, IconTile tile) {
        View v = new View(c); v.setBackground(tile);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }
    /** Puts the tile before a label, keeping what the label has on its other sides. */
    static void before(TextView label, IconTile tile, int gapDp) {
        Drawable[] old = label.getCompoundDrawablesRelative();
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(tile, null, old[2], null);
        label.setCompoundDrawablePadding(Theme.dp(label.getContext(), gapDp));
    }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        float size = Math.min(b.width(), b.height()), cx = b.exactCenterX(), cy = b.exactCenterY();
        box.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
        if (!enabled) c.saveLayerAlpha(box, 0x99);
        if (!bare) {
            fill.setColor(solid ? Theme.hue(hue) : Theme.hueSoft(hue));
            float radius = round ? size / 2f : Math.min(size * 0.3f, Theme.RADIUS_CONTROL * density);
            c.drawRoundRect(box, radius, radius, fill);
        }
        RailIcon.draw(c, icon, cx, cy, bare ? size : size * 0.56f, solid ? Theme.hueInk() : Theme.hue(hue), line);
        if (!enabled) c.restore();
    }

    @Override public boolean isStateful() { return true; }
    @Override protected boolean onStateChange(int[] states) {
        boolean active = false;
        for (int s : states) if (s == android.R.attr.state_enabled) active = true;
        if (active == enabled) return false;
        enabled = active; invalidateSelf(); return true;
    }
    @Override public int getIntrinsicWidth() { return Math.round(sizeDp * density); }
    @Override public int getIntrinsicHeight() { return Math.round(sizeDp * density); }
    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
