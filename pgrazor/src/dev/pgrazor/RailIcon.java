package dev.pgrazor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stroke icons for the HUD rails and their menus, drawn from 24x24 SVG path data. */
final class RailIcon extends View {
    private static final Map<String, Path> CACHE = new HashMap<>();

    static Path path(String name) {
        synchronized (CACHE) {
            Path cached = CACHE.get(name);
            if (cached != null) return cached;
            Path p = new Path();
            String[] parts = RailIconPaths.PATHS.get(name);
            if (parts != null) for (String d : parts) append(p, SvgPath.parse(d));
            CACHE.put(name, p);
            return p;
        }
    }

    private static void append(Path p, List<float[]> steps) {
        for (float[] s : steps) {
            if (s[0] == SvgPath.MOVE) p.moveTo(s[1], s[2]);
            else if (s[0] == SvgPath.LINE) p.lineTo(s[1], s[2]);
            else if (s[0] == SvgPath.CUBIC) p.cubicTo(s[1], s[2], s[3], s[4], s[5], s[6]);
            else p.close();
        }
    }

    /** A stroke paint with the round ends every icon uses. */
    static Paint stroke() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        return p;
    }

    /** Draws one icon centred on (cx, cy), {@code size} pixels wide. */
    static void draw(Canvas c, String name, float cx, float cy, float size, int color, Paint paint) {
        float scale = size / 24f;
        if (scale <= 0) return;
        paint.setColor(color);
        paint.setStrokeWidth(Theme.Rail.ICON_STROKE);
        c.save();
        c.translate(cx - size / 2f, cy - size / 2f);
        c.scale(scale, scale);
        c.drawPath(path(name), paint);
        c.restore();
    }

    private final Paint paint = stroke();
    private String name;
    private int color;

    RailIcon(Context context, String name, int color) {
        super(context);
        this.name = name; this.color = color;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void set(String name, int color) {
        if (name.equals(this.name) && color == this.color) return;
        this.name = name; this.color = color; invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        draw(c, name, getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()), color, paint);
    }
}
