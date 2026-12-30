package dev.pgrazor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** North stays up. Only the needle moves, so turning it never requests more map tiles. */
final class IncenseCompass extends View implements MapTileSource.Host {
    interface Selection { void select(int angle, boolean finished); }

    private static final int MIN_ZOOM = 11, MAX_ZOOM = 19;
    private int zoom = 15;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Path disk = new Path(), arrow = new Path();
    private final RectF bounds = new RectF();
    private final MapTileSource tiles;
    private final double centerX, centerY;
    private final Selection selection;
    private final int slop;
    private float radius, mapRadius, downX, downY;
    private int activePointer = -1, heading;
    private boolean dragged, automatic;

    IncenseCompass(Context context, Selection selection) {
        super(context);
        this.selection = selection;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setFocusable(true);
        paint.setTypeface(Theme.medium());
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        mapPaint.setAlpha(Theme.dark() ? 90 : 180);

        // Use the in-game position at open. Never fall back to the phone's GPS for a tile request.
        double lat = Control.engine.latitude, lon = Control.engine.longitude;
        boolean showMap = Control.desiredEnabled() && Math.abs(lat) <= MapProjection.MAX_LATITUDE && Math.abs(lon) <= 180;
        tiles = showMap ? new MapTileSource(this, context.getCacheDir()) : null;
        centerX = MapProjection.x(lon);
        centerY = MapProjection.y(lat);
    }

    boolean hasMap() { return tiles != null; }
    boolean canZoom(int step) { return hasMap() && zoom + step >= MIN_ZOOM && zoom + step <= MAX_ZOOM; }
    void zoomBy(int step) {
        if (!canZoom(step)) return;
        zoom += step;
        updateMap();
        invalidate();
    }

    private void updateMap() {
        int diameter = (int) (2 * mapRadius);
        if (tiles != null) tiles.setViewport(centerX, centerY, zoom, diameter, diameter, diameter);
    }

    void close() { if (tiles != null) tiles.close(); }
    @Override public void onTilesChanged() { invalidate(); }
    @Override public void onProblem(String message) { /* The dial also works without a map. */ }

    void showHeading(int angle, boolean auto) {
        heading = angle;
        automatic = auto;
        setContentDescription((auto ? "Auto, currently " : "Heading ") + angle + "° " + CompassHeading.point(angle));
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = resolveSize(Theme.dp(getContext(), 300), widthSpec);
        int height = resolveSize(Math.min(width, Theme.dp(getContext(), 300)), heightSpec);
        setMeasuredDimension(width, height);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        radius = Math.min(w, h) / 2f - Theme.dp(getContext(), 2);
        if (radius <= 0) return;
        mapRadius = Math.round(radius * .77f);
        disk.reset();
        disk.addCircle(0, 0, mapRadius, Path.Direction.CW);
        arrow.reset();
        arrow.moveTo(0, -.98f * mapRadius);
        arrow.lineTo(.115f * mapRadius, -.68f * mapRadius);
        arrow.lineTo(0, -.74f * mapRadius);
        arrow.lineTo(-.115f * mapRadius, -.68f * mapRadius);
        arrow.close();
        updateMap();
    }

    private void drawMap(Canvas canvas) {
        paint.setColor(Theme.dark() ? 0xff142330 : 0xffeef4f7);
        canvas.drawCircle(0, 0, mapRadius, paint);
        if (tiles == null) return;
        canvas.save();
        canvas.clipPath(disk);
        canvas.translate(-mapRadius, -mapRadius);
        for (MapTileSource.Tile tile : tiles.tiles()) {
            Bitmap bitmap = tiles.bitmap(tile.key);
            if (bitmap == null) continue;
            bounds.set(tile.left, tile.top, tile.left + 2 * mapRadius, tile.top + 2 * mapRadius);
            canvas.drawBitmap(bitmap, null, bounds, mapPaint);
        }
        canvas.restore();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (radius <= 0) return;
        canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        paint.setColor(Theme.raised());
        canvas.drawCircle(0, 0, radius, paint);
        drawMap(canvas);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Theme.border());
        paint.setStrokeWidth(radius * .009f);
        canvas.drawCircle(0, 0, radius, paint);
        canvas.drawCircle(0, 0, mapRadius, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int angle = 0; angle < 360; angle += 5) {
            boolean major = angle % 15 == 0;
            paint.setColor(major ? Theme.muted() : Theme.faint());
            paint.setStrokeWidth(radius * (major ? .014f : .007f));
            canvas.drawLine(0, -.785f * radius, 0, -(major ? .831f : .807f) * radius, paint);
            canvas.rotate(5);
        }
        for (int angle = 0; angle < 360; angle += 45) {
            boolean cardinal = angle % 90 == 0;
            paint.setColor(angle == 0 ? Theme.danger() : cardinal ? Theme.ink() : Theme.muted());
            paint.setTextSize(radius * (cardinal ? .128f : .105f));
            double radians = Math.toRadians(angle);
            float x = (float) Math.sin(radians) * radius * .912f;
            float y = -(float) Math.cos(radians) * radius * .912f;
            canvas.drawText(CompassHeading.point(angle), x, y - (paint.ascent() + paint.descent()) / 2, paint);
        }
        canvas.rotate(heading);
        paint.setColor(Theme.accentSoft());
        canvas.drawArc(-mapRadius, -mapRadius, mapRadius, mapRadius, -105, 30, true, paint);
        paint.setColor(Theme.accent());
        paint.setStrokeWidth(.033f * radius);
        if (automatic) {
            for (int i = 0; i < 5; i++)
                canvas.drawLine(0, -mapRadius * (.08f + .14f * i), 0, -mapRadius * (.15f + .14f * i), paint);
        } else canvas.drawLine(0, 0, 0, -.8f * mapRadius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Theme.dark() ? 0xff142330 : Color.WHITE);
        canvas.drawPath(arrow, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Theme.accent());
        canvas.drawPath(arrow, paint);
        paint.setColor(0x403493fa);
        canvas.drawCircle(0, 0, radius * .11f, paint);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(0, 0, radius * .068f, paint);
        paint.setColor(0xff1674e8);
        canvas.drawCircle(0, 0, radius * .049f, paint);
        canvas.restore();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX(); downY = event.getY();
            if (Math.hypot(downX - getWidth() / 2f, downY - getHeight() / 2f) > radius) return false;
            activePointer = event.getPointerId(0);
            dragged = false;
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        int index = event.findPointerIndex(activePointer);
        if (index < 0) return true;
        boolean up = action == MotionEvent.ACTION_UP || (action == MotionEvent.ACTION_POINTER_UP && event.getActionIndex() == index);
        if (action == MotionEvent.ACTION_MOVE || up) {
            float x = event.getX(index), y = event.getY(index);
            if (Math.hypot(x - downX, y - downY) > slop) dragged = true;
            if (dragged || up) {
                int angle = CompassHeading.fromTouch(x - getWidth() / 2f, y - getHeight() / 2f, radius, !dragged);
                if (angle >= 0) selection.select(angle, up);
            }
            if (up && !dragged) performClick();
        }
        if (up || action == MotionEvent.ACTION_CANCEL) {
            activePointer = -1;
            getParent().requestDisallowInterceptTouchEvent(false);
        }
        return true;
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            selection.select((heading + (keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? 359 : 1)) % 360, true);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
