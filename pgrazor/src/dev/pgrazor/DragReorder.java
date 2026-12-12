package dev.pgrazor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * Drag-to-reorder for the rows of a vertical {@link LinearLayout}. Holding a row's grip lifts the
 * row; the other rows make room as it passes their middle, and the enclosing {@link ScrollView}
 * scrolls while the finger is near its top or bottom edge. {@code onDrop} runs after a drag that
 * changed the order. The rows themselves stay ordinary children, so their own taps keep working.
 */
final class DragReorder {
    private final LinearLayout list;
    private final Runnable onDrop;
    private View dragged;
    private Drawable restingBackground;
    private float lastRawY, scale = 1f;
    private int startIndex, edgeSpeed;
    private ScrollView scroller;

    private final Runnable scrollStep = new Runnable() {
        @Override public void run() {
            if (dragged == null || scroller == null || edgeSpeed == 0) return;
            int before = scroller.getScrollY();
            scroller.scrollBy(0, edgeSpeed);
            int moved = scroller.getScrollY() - before;
            // The content moved under a still finger: keep the row under it.
            if (moved != 0) { dragged.setTranslationY(dragged.getTranslationY() + moved); settle(); }
            scroller.postOnAnimation(this);
        }
    };

    DragReorder(LinearLayout list, Runnable onDrop) { this.list = list; this.onDrop = onDrop; }

    boolean dragging() { return dragged != null; }

    /** Makes {@code grip} start dragging {@code row}, which must be a child of the list. */
    void grip(View row, View grip) {
        grip.setOnTouchListener((v, e) -> touch(row, v, e));
    }

    private boolean touch(View row, View grip, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                if (dragged != null || row.getParent() != list) return false;
                ViewParent parent = grip.getParent();
                if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
                dragged = row; startIndex = list.indexOfChild(row); lastRawY = e.getRawY();
                scale = scale(list); scroller = scroller(list);
                restingBackground = row.getBackground();
                Context c = row.getContext();
                row.setBackground(SettingsUi.shape(c, SettingsUi.raised(), SettingsUi.RADIUS_CONTROL, SettingsUi.border()));
                row.setElevation(SettingsUi.dp(c, 6));
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (dragged != row) return false;
                float raw = e.getRawY();
                row.setTranslationY(row.getTranslationY() + (raw - lastRawY) / scale);
                lastRawY = raw;
                settle();
                edge(raw);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (dragged != row) return false;
                drop();
                return true;
            }
            default:
                return dragged == row;
        }
    }

    /** Moves the lifted row past every neighbour whose middle it has crossed. */
    private void settle() {
        View row = dragged;
        int i = list.indexOfChild(row), gap = gap();
        float t = row.getTranslationY();
        while (t > 0 && i < list.getChildCount() - 1) {
            View next = list.getChildAt(i + 1);
            float h = next.getHeight() + gap;
            if (t < h / 2f) break;
            list.removeViewAt(i + 1); list.addView(next, i);
            slide(next, row.getHeight() + gap);
            t -= h; i++;
        }
        while (t < 0 && i > 0) {
            View previous = list.getChildAt(i - 1);
            float h = previous.getHeight() + gap;
            if (-t < h / 2f) break;
            list.removeViewAt(i - 1); list.addView(previous, i);
            slide(previous, -(row.getHeight() + gap));
            t += h; i--;
        }
        // Keep the row inside the list: past its edges the parents clip it out of sight. The slot
        // top is computed from the order, since layout has not caught up with a swap yet.
        int top = list.getPaddingTop();
        for (int k = 0; k < i; k++) top += list.getChildAt(k).getHeight() + gap;
        float min = -top, max = list.getHeight() - list.getPaddingBottom() - top - row.getHeight();
        row.setTranslationY(Math.max(min, Math.min(max, t)));
    }

    /** The neighbour jumps to its new slot on the next layout; start it where it was and ease it in. */
    private static void slide(View neighbour, float from) {
        neighbour.animate().cancel();
        neighbour.setTranslationY(neighbour.getTranslationY() + from);
        neighbour.animate().translationY(0).setDuration(120).start();
    }

    private void edge(float rawY) {
        int speed = 0;
        if (scroller != null) {
            int[] at = new int[2]; scroller.getLocationOnScreen(at);
            float top = at[1], bottom = top + scroller.getHeight() * scale(scroller), zone = SettingsUi.dp(list.getContext(), 48);
            int step = SettingsUi.dp(list.getContext(), 8);
            if (rawY < top + zone) speed = -step;
            else if (rawY > bottom - zone) speed = step;
        }
        boolean start = edgeSpeed == 0 && speed != 0;
        edgeSpeed = speed;
        if (start) scroller.postOnAnimation(scrollStep);
    }

    private void drop() {
        View row = dragged;
        dragged = null; edgeSpeed = 0;
        if (scroller != null) scroller.removeCallbacks(scrollStep);
        Drawable resting = restingBackground; restingBackground = null;
        row.animate().translationY(0).setDuration(120).withEndAction(() -> { row.setElevation(0); row.setBackground(resting); }).start();
        if (list.indexOfChild(row) != startIndex) onDrop.run();
    }

    private int gap() {
        Drawable divider = list.getDividerDrawable();
        return (list.getShowDividers() & LinearLayout.SHOW_DIVIDER_MIDDLE) != 0 && divider != null ? Math.max(0, divider.getIntrinsicHeight()) : 0;
    }

    /** Screen pixels per layout pixel, so a scaled overlay still drags 1:1 under the finger. */
    private static float scale(View view) {
        float s = 1f;
        for (Object v = view; v instanceof View; v = ((View) v).getParent()) s *= ((View) v).getScaleY();
        return s > 0.01f ? s : 1f;
    }

    private static ScrollView scroller(View view) {
        for (ViewParent p = view.getParent(); p != null; p = p.getParent()) if (p instanceof ScrollView) return (ScrollView) p;
        return null;
    }

    /** Three short bars: the handle a row is dragged by. */
    static final class Grip extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Grip(Context c, String label) { super(c); setContentDescription("Drag to move " + label); }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float cx = getWidth() / 2f, cy = getHeight() / 2f, w = SettingsUi.dp(getContext(), 7), gap = SettingsUi.dp(getContext(), 5);
            paint.setColor(SettingsUi.muted()); paint.setStrokeWidth(SettingsUi.dp(getContext(), 2)); paint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = -1; i <= 1; i++) c.drawLine(cx - w, cy + i * gap, cx + w, cy + i * gap, paint);
        }
    }
}
