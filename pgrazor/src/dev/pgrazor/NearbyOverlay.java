package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The Nearby overlay: the nearest items that pass the Nearby filters, as tiles (icon over a short line) in a
 * slim box over the game. Dragging the bottom-right grip resizes the box and the grid follows live: a narrow
 * box is a column, a short one a strip, and the icons grow with the tiles. Drag anywhere else to move it; a
 * tap walks or teleports there (a long press shows the details); ⚙ opens the Nearby screen. While it shows it keeps Nearby running (the native reader and the enabled feeds); hidden,
 * it stops asking, and everything lapses within a few seconds.
 */
final class NearbyOverlay extends LinearLayout {
    // Layout, in dp. The ⚙ sits over the top-right item (COG square), so no header or cog column takes space.
    // Tiles grow with the box up to TILE_MAX_H tall (then another row).
    private static final int PAD = 4, COG = 20, TILE_W = 40, TILE_H = 38, TILE_MAX_H = 110, GRIP = 30, MAX_CELLS = 40;
    /** The default: a slim column of eight down the left side (the layout the user settled on). */
    private static final int DEFAULT_W = 51, DEFAULT_H = 448, DEFAULT_TOP = 360;
    private static final int MIN_W = 2 * PAD + TILE_W, MIN_H = 2 * PAD + TILE_H;

    private final Activity activity;
    private final NearbyFeeds feeds;
    private final List<AlertDialog> children = new ArrayList<>();
    private final LinearLayout list;
    private final FrameLayout body;
    private final TextView cog;
    private final GradientDrawable cogBackground = new GradientDrawable();
    private final GradientDrawable background = new GradientDrawable();
    private final Paint gripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean sized;
    private int widthDp, heightDp, cols = 1, rows = 1, alpha = -1;
    /** The current cell geometry, in dp (text in sp): worked out from the box size by setSize. */
    private float cellW = TILE_W, cellH = TILE_H, iconSize = 24, textSize = 10;
    /** Narrow tiles show the compact line (a raid's timer without its tier). */
    private static final int COMPACT_TILE_W = 64;
    private long renderedAt;
    private String renderedKeys = "";
    /** Cells are reused across rebuilds (a resize re-flows them; it does not recreate them). */
    private final List<LinearLayout> pool = new ArrayList<>();
    private TextView empty;

    NearbyOverlay(Activity activity) {
        super(activity);
        this.activity = activity;
        feeds = NearbyFeeds.get(activity);
        setPadding(dp(PAD), dp(PAD), dp(PAD), dp(PAD));
        background.setCornerRadius(dp(10));
        setBackground(background);
        gripPaint.setStyle(Paint.Style.STROKE); gripPaint.setStrokeWidth(dp(1.5f)); gripPaint.setStrokeCap(Paint.Cap.ROUND);
        cog = new TextView(activity); cog.setText("⚙"); cog.setTextSize(11); cog.setGravity(Gravity.CENTER);
        cog.setIncludeFontPadding(false);
        cog.setContentDescription("Configure Nearby");
        cog.setOnClickListener(v -> NearbyDialog.show(activity));
        cogBackground.setShape(GradientDrawable.OVAL);
        cog.setBackground(cogBackground);
        list = new LinearLayout(activity); list.setOrientation(VERTICAL);
        // The items fill the box; the ⚙ is drawn over the top-right one (and takes taps there first).
        body = new FrameLayout(activity);
        body.addView(list, new FrameLayout.LayoutParams(-1, -1));
        body.addView(cog, new FrameLayout.LayoutParams(dp(COG), dp(COG), Gravity.TOP | Gravity.END));
        setOrientation(VERTICAL);
        addView(body, new LayoutParams(-1, -1));
        setWillNotDraw(false);
    }

    /** Pad calls this on each heartbeat; hidden beneath the settings panel and the quick menu. */
    void refresh(boolean allowed) {
        boolean visible = allowed && feeds.overlay() != NearbyFeeds.OVERLAY_OFF && !Control.overlaysHidden() && Control.nearbyLive();
        setVisibility(visible ? VISIBLE : GONE);
        if (!visible) { touching = false; sized = false; return; }  // picks up a size reset when shown again
        if (!sized) {
            sized = true;
            int[] saved = feeds.overlaySize();
            if (saved != null) setSize(saved[0], saved[1]); else setSize(DEFAULT_W, DEFAULT_H);
        }
        applyColors();
        feeds.tick();
        long now = SystemClock.elapsedRealtime();
        if (resizing || touching || now - renderedAt < 1000) return;
        renderedAt = now;
        render();
    }

    /** Sizes the box (dp, kept above the minimum) and works out the grid that fits it. */
    private void setSize(int w, int h) {
        widthDp = Math.max(MIN_W, w);
        heightDp = Math.max(MIN_H, h);
        ViewGroup.LayoutParams lp = getLayoutParams();
        if (lp != null && (lp.width != dp(widthDp) || lp.height != dp(heightDp))) { lp.width = dp(widthDp); lp.height = dp(heightDp); setLayoutParams(lp); }
        int c, r;
        float cw, ch, icon, text;
        {
            // A taller box makes bigger tiles (past TILE_MAX_H, another row); the width decides how many fit.
            int availW = widthDp - 2 * PAD, availH = heightDp - 2 * PAD;
            r = Math.max(1, (int) Math.ceil(availH / (float) TILE_MAX_H));
            ch = Math.max(TILE_H, availH / (float) r);
            text = clamp(ch * 0.2f, 9.5f, 14f);
            icon = Math.max(16, ch - (text * 1.3f + 1) - 2);
            float tileW = Math.max(TILE_W, icon + 8);
            c = Math.max(1, (int) (availW / tileW));
            cw = availW / (float) c;
            float capped = Math.max(16, Math.min(icon, cw - 4));  // a narrow box: the icon fits the tile's width too
            if (capped < icon) {  // then the tiles are only as tall as icon + one line, and more rows fit
                icon = capped;
                text = clamp(cw * 0.2f, 9.5f, 14f);
                ch = Math.max(TILE_H, icon + text * 1.3f + 1 + 2);
                r = Math.max(1, (int) (availH / ch));
            }
        }
        while (c * r > MAX_CELLS && r > 1) r--;
        c = Math.min(c, MAX_CELLS);
        boolean changed = c != cols || r != rows || Math.round(ch) != Math.round(cellH) || Math.round(icon) != Math.round(iconSize)
            || Math.round(text * 2) != Math.round(textSize * 2) || (cw < COMPACT_TILE_W) != (cellW < COMPACT_TILE_W);
        cols = c; rows = r; cellW = cw; cellH = ch; iconSize = icon; textSize = text;
        if (changed) renderedKeys = "";
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    private void applyColors() {
        int a = feeds.overlayAlpha();
        if (a == alpha) return;
        alpha = a;
        int surface = MapTheme.surface();
        background.setColor(Color.argb(Math.round(a * 2.55f), Color.red(surface), Color.green(surface), Color.blue(surface)));
        // The ⚙ keeps a small disc of its own so it reads over the sprite beneath it.
        cog.setTextColor(MapTheme.ink());
        cogBackground.setColor(Color.argb(Math.round(Math.max(a, 60) * 2.55f), Color.red(surface), Color.green(surface), Color.blue(surface)));
        gripPaint.setColor(MapTheme.ink()); gripPaint.setAlpha(150);
        renderedKeys = "";  // cells pick up the shadow on rebuild
        invalidate();
    }

    /** Over a see-through background the map shows behind the text; a soft shadow keeps it legible. */
    private void shadow(TextView t) {
        if (MapTheme.dark() && alpha < 80) t.setShadowLayer(dp(2), 0, dp(0.5f), 0xC0000000); else t.setShadowLayer(0, 0, 0, 0);
    }

    private long renderedSession;

    private void render() {
        long now = System.currentTimeMillis();
        NearbyController.View view = feeds.view();
        renderedSession = view.session;
        List<NearbyItem> shown = feeds.shown(view);
        feeds.notifyMatches(view,shown);
        feeds.notifyKecleon(shown);
        List<NearbyItem> top = shown.subList(0, Math.min(cols * rows, shown.size()));
        StringBuilder keys = new StringBuilder().append(cols).append('x').append(rows).append('/')
            .append(Math.round(cellH)).append('/').append(Math.round(iconSize)).append('/').append(Math.round(textSize * 2)).append('|');
        for (NearbyItem i : top) keys.append(i.key()).append('|');
        if (top.isEmpty()) keys.append(feeds.focused() ? "targets" : view.state == NearbyController.NativeState.WAITING && view.items.isEmpty() ? "wait" : "none");
        if (!keys.toString().equals(renderedKeys)) {
            renderedKeys = keys.toString();
            build(top, view, now);
        } else {
            int index = 0;
            for (int r = 0; r < list.getChildCount(); r++) {
                if (!(list.getChildAt(r) instanceof LinearLayout)) continue;
                LinearLayout row = (LinearLayout) list.getChildAt(r);
                for (int c = 0; c < row.getChildCount() && index < top.size(); c++) {
                    if (row.getChildAt(c).getTag() instanceof Cell) update(row.getChildAt(c), top.get(index++), now);
                }
            }
        }
    }

    /** Empties the rows, keeping the cells for reuse. */
    private void clearRows() {
        for (int r = 0; r < list.getChildCount(); r++) if (list.getChildAt(r) instanceof ViewGroup) ((ViewGroup) list.getChildAt(r)).removeAllViews();
        list.removeAllViews();
    }

    private void build(List<NearbyItem> top, NearbyController.View view, long now) {
        clearRows();
        if (top.isEmpty()) {
            if (empty == null) {
                empty = new TextView(activity); empty.setTextSize(10);
                empty.setGravity(Gravity.CENTER_VERTICAL); empty.setPadding(dp(2), 0, dp(2), 0);
            }
            empty.setTextColor(MapTheme.muted()); shadow(empty);
            empty.setText(feeds.focused() ? "No targets" : view.state == NearbyController.NativeState.WAITING && view.items.isEmpty() ? "Waiting for the map…" : "Nothing nearby");
            list.addView(empty, new LayoutParams(-1, dp(Math.min(cellH, TILE_H))));
            return;
        }
        int cellH = dp(this.cellH);
        for (int start = 0; start < top.size(); start += cols) {
            LinearLayout row = new LinearLayout(activity); row.setOrientation(HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                int i = start + c;
                LayoutParams lp = new LayoutParams(0, cellH, 1);
                if (i < top.size()) {
                    while (pool.size() <= i) pool.add(cell());
                    LinearLayout cell = pool.get(i);
                    update(cell, top.get(i), now);
                    row.addView(cell, lp);
                } else row.addView(new View(activity), lp);  // keeps the columns even in a short last row
            }
            list.addView(row, new LayoutParams(-1, cellH));
        }
    }

    private LinearLayout cell() {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.setPadding(dp(1), dp(1), dp(1), dp(1));
        FrameLayout holder = new FrameLayout(activity);
        TextView fallback = new TextView(activity); fallback.setGravity(Gravity.CENTER); fallback.setTextColor(Color.WHITE); fallback.setTextSize(8.5f);
        GradientDrawable shape = new GradientDrawable(); shape.setShape(GradientDrawable.OVAL); fallback.setBackground(shape);
        holder.addView(fallback, new FrameLayout.LayoutParams(-1, -1));
        ImageView icon = new ImageView(activity); icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        holder.addView(icon, new FrameLayout.LayoutParams(-1, -1));
        c.addView(holder, new LayoutParams(dp(iconSize), dp(iconSize)));
        TextView text = new TextView(activity); text.setTextSize(textSize); text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END); shadow(text);
        text.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(text, new LayoutParams(-1, -2));
        c.setTag(new Cell(null, icon, fallback, shape, text));
        c.setOnClickListener(view -> tap(((Cell) view.getTag()).item, false));
        c.setOnLongClickListener(view -> { tap(((Cell) view.getTag()).item, true); return true; });
        return c;
    }

    /** One tap walks or teleports there (Nearby's "Tap" setting); a long press shows the details. */
    private void tap(NearbyItem item, boolean details) {
        if (item == null) return;
        if (details) NearbyDetails.show(activity, item, renderedSession, children, null);
        else NearbyDetails.act(activity, item, renderedSession, feeds.overlayTap() == NearbyFeeds.TAP_TELEPORT);
    }

    private void update(View view, NearbyItem item, long now) {
        if (!(view.getTag() instanceof Cell)) return;
        Cell cell = (Cell) view.getTag();
        cell.item = item;
        // Follow the current geometry (cells are pooled across resizes).
        View holder = (View) cell.icon.getParent();
        ViewGroup.LayoutParams ilp = holder.getLayoutParams();
        int icon = dp(iconSize);
        if (ilp != null && (ilp.width != icon || ilp.height != icon)) { ilp.width = icon; ilp.height = icon; holder.setLayoutParams(ilp); }
        if (Math.abs(cell.text.getTextSize() - textSize * getResources().getDisplayMetrics().scaledDensity) > 0.5f) cell.text.setTextSize(textSize);
        cell.fallback.setTextSize(Math.max(8f, iconSize * 0.32f));
        Bitmap b = feeds.icon(item, now);
        if (b != null) { cell.icon.setImageBitmap(b); cell.icon.setVisibility(VISIBLE); cell.fallback.setVisibility(GONE); }
        else {
            cell.icon.setImageDrawable(null); cell.icon.setVisibility(GONE);
            cell.fallback.setText(NearbyFeeds.letter(item)); cell.shape.setColor(NearbyFeeds.letterColor(item)); cell.fallback.setVisibility(VISIBLE);
        }
        // No distance on the overlay; narrow tiles use the compact line.
        String name = feeds.title(item, now), line = feeds.overlayLine(item, now, cellW < COMPACT_TILE_W);
        cell.text.setTextColor(MapTheme.ink()); shadow(cell.text);
        cell.text.setText(line);
        String where = NearbyFeeds.distanceTo(item);
        view.setContentDescription(name + (line.isEmpty() ? "" : ", " + line) + (where.isEmpty() ? "" : ", " + where));
        view.setAlpha(item.isPokemon() && !item.inGame() ? 0.8f : 1f);
    }

    private static final class Cell {
        NearbyItem item; final ImageView icon; final TextView fallback, text; final GradientDrawable shape;
        Cell(NearbyItem item, ImageView icon, TextView fallback, GradientDrawable shape, TextView text) {
            this.item = item; this.icon = icon; this.fallback = fallback; this.shape = shape; this.text = text;
        }
    }

    // ------------------------------------------------------------------ the resize grip

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        float w = getWidth(), h = getHeight(), inset = dp(3);
        for (float k : new float[]{dp(6), dp(11)}) canvas.drawLine(w - inset - k, h - inset, w - inset, h - inset - k, gripPaint);
    }

    private boolean resizing, touching;
    private float resizeX, resizeY, resizeLeft, resizeTop;
    private int resizeW, resizeH;

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        // The drag helper saves the spot relative to the laid-out size, so it is released once the last size is
        // laid out (posted: after its own layout listener, which stays held until then).
        if (releaseAfterLayout && !resizing) { releaseAfterLayout = false; post(this::releaseDrag); }
    }
    void placeDefault(){
        if(!(getParent() instanceof ViewGroup))return;
        Rect safe=UiViewport.bounds((ViewGroup)getParent());
        setX(safe.left);
        setY(UiViewportPolicy.clamp(safe.top+dp(DEFAULT_TOP),safe.top,safe.bottom,OverlayDrag.visualHeight(this)));
    }
    private boolean releaseAfterLayout;

    private void releaseDrag() { if (!resizing && drag instanceof OverlayDrag) ((OverlayDrag) drag).release(); }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN && e.getX() >= getWidth() - dp(GRIP) && e.getY() >= getHeight() - dp(GRIP)) {
            resizing = true;
            resizeX = e.getRawX(); resizeY = e.getRawY(); resizeW = widthDp; resizeH = heightDp;
            resizeLeft = getX(); resizeTop = getY();
            if (drag instanceof OverlayDrag) ((OverlayDrag) drag).hold();
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        if (!resizing) {
            boolean handled = super.dispatchTouchEvent(e);
            if (action == MotionEvent.ACTION_DOWN) touching = handled;
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) touching = false;
            return handled;
        }
        if (action == MotionEvent.ACTION_CANCEL || e.getPointerCount() != 1) {
            resizing = false; releaseAfterLayout = false;
            setSize(resizeW, resizeH);
            if (renderedKeys.isEmpty()) render();
            if (drag instanceof OverlayDrag) ((OverlayDrag) drag).cancelResize();
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            renderedAt = 0;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            float perDp = getResources().getDisplayMetrics().density * Math.max(0.1f, getScaleX());
            int w = Math.round(resizeW + (e.getRawX() - resizeX) / perDp), h = Math.round(resizeH + (e.getRawY() - resizeY) / perDp);
            // Never past the screen's usable edge.
            if (getParent() instanceof ViewGroup) {
                Rect safe = UiViewport.bounds((ViewGroup) getParent());
                w = Math.min(w, Math.max(1, Math.round((safe.right - resizeLeft) / perDp)));
                h = Math.min(h, Math.max(1, Math.round((safe.bottom - resizeTop) / perDp)));
            }
            setSize(w, h);
            if (renderedKeys.isEmpty()) render();  // the layout (and icon size) follows the finger
        } else if (action == MotionEvent.ACTION_UP) {
            resizing = false;
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            feeds.setOverlaySize(widthDp, heightDp);
            if (isLayoutRequested()) releaseAfterLayout = true; else releaseDrag();
            renderedAt = 0;
        }
        return true;
    }

    // ------------------------------------------------------------------ dragging over the items
    // Items fill the overlay and consume their own taps, so a drag starting on one would never reach
    // OverlayDrag (the view's touch listener). Past the touch slop the gesture is taken from the item and the
    // listener gets the saved DOWN first; a plain tap never reaches the listener (touching its pressed state
    // mid-tap would cancel the item's click).
    private OnTouchListener drag;
    private MotionEvent down;

    @Override public void setOnTouchListener(OnTouchListener l) { drag = l; super.setOnTouchListener(l); }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (drag == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (down != null) down.recycle();
                down = MotionEvent.obtain(e);
                return false;
            case MotionEvent.ACTION_MOVE:
                if (down != null && Math.hypot(e.getRawX() - down.getRawX(), e.getRawY() - down.getRawY())
                        > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                    drag.onTouch(this, down);  // the listener measures the drag from where the finger went down
                    down.recycle(); down = null;
                    return true;               // the item gets CANCEL; the rest of the gesture goes to the listener
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (down != null) { down.recycle(); down = null; }
                return false;
            default:
                return false;
        }
    }

    void close() {
        for (AlertDialog d : new ArrayList<>(children)) { try { d.dismiss(); } catch (RuntimeException ignored) {} }
        children.clear();
        setVisibility(GONE);
    }

    private int dp(float v) { return SettingsUi.dp(activity, v); }
}
