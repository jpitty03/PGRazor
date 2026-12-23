package dev.pgrazor;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

/** Exercises real OverlayDrag tap, drag, cancel, and long-press transitions against narrow View stubs. */
public final class OverlayDragTest {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static MotionEvent event(int action, float x, float y) {
        return new MotionEvent(action, x, y);
    }

    public static void main(String[] args) {
        Context ctx = new Context();
        ViewGroup parent = new ViewGroup(ctx);
        parent.width = 1000;
        parent.height = 1000;

        View handle = new View(ctx);
        handle.width = 54;
        handle.height = 54;
        handle.x = 100;
        handle.y = 200;
        handle.setLongClickable(true);
        handle.shown = true;

        OverlayDrag drag = OverlayDrag.attach(parent, handle, "vgp").enableLongPress();

        // 1. Short tap before long-press timeout fires click only and saves nothing.
        drag.onTouch(handle, event(MotionEvent.ACTION_DOWN, 120, 220));
        check(handle.delayed != null && handle.delayedDelay == 1000, "long press timer scheduled at 1 s");
        check(handle.pressed, "pressed during down");
        drag.onTouch(handle, event(MotionEvent.ACTION_UP, 122, 222));
        check(handle.clicks == 1 && handle.longClicks == 0, "short tap fires click only");
        check(handle.delayed == null, "up cancels long press timer");
        check(!drag.hasSaved(), "tap does not save drag position");

        // 2. Long press fires, reschedules at the fixed repeat interval while held, ignores slop jitter, and cancels on up.
        handle.longClickResult = true;
        drag.onTouch(handle, event(MotionEvent.ACTION_DOWN, 120, 220));
        check(handle.delayed != null, "long press timer scheduled again");
        handle.fireDelayed();
        check(handle.longClicks == 1 && !handle.pressed, "long press fired and cleared pressed");
        check(handle.delayed != null && handle.delayedDelay == 1000, "repeat timer scheduled while held");
        handle.fireDelayed();
        check(handle.longClicks == 2 && handle.delayed != null, "continued hold repeats mode cycle");
        drag.onTouch(handle, event(MotionEvent.ACTION_MOVE, 124, 224));
        check(handle.x == 100f && handle.y == 200f, "jitter within slop after long press must not drag");
        Runnable queuedAfterRepeat = handle.delayed;
        drag.onTouch(handle, event(MotionEvent.ACTION_UP, 124, 224));
        check(handle.delayed == null, "up cancels repeat timer");
        queuedAfterRepeat.run();
        check(handle.longClicks == 2 && handle.delayed == null, "late repeat callback after lift must not fire or reschedule");
        check(handle.clicks == 1, "up after long press without drag must not fire click");
        check(!drag.hasSaved(), "up after long press without drag must not save position");

        // 3. Drag past touch slop before timeout cancels long press, moves view, and saves on up.
        drag.onTouch(handle, event(MotionEvent.ACTION_DOWN, 120, 220));
        check(handle.delayed != null, "timer scheduled before drag");
        drag.onTouch(handle, event(MotionEvent.ACTION_MOVE, 160, 260));
        check(handle.delayed == null, "drag past slop cancels long press timer");
        check(handle.x == 140f && handle.y == 240f, "view moved by drag delta");
        drag.onTouch(handle, event(MotionEvent.ACTION_UP, 160, 260));
        check(handle.clicks == 1 && handle.longClicks == 2, "drag does not fire click or long press");
        check(drag.hasSaved(), "drag saves position");

        // 4. Hidden view, ACTION_CANCEL, or hold() cancels pending long press without firing.
        drag.onTouch(handle, event(MotionEvent.ACTION_DOWN, 160, 260));
        handle.shown = false;
        handle.fireDelayed();
        check(handle.longClicks == 2, "hidden view must not fire long press");
        handle.shown = true;
        drag.onTouch(handle, event(MotionEvent.ACTION_CANCEL, 160, 260));
        check(handle.delayed == null, "cancel clears timer");

        drag.onTouch(handle, event(MotionEvent.ACTION_DOWN, 160, 260));
        drag.hold();
        check(handle.delayed == null, "hold clears timer");
        drag.cancelResize();

        // 5. Multi-touch pointer down cancels long-press timer and suppresses click on up.
        drag.onTouch(handle, event(MotionEvent.ACTION_DOWN, 160, 260));
        check(handle.delayed != null, "timer scheduled before pointer down");
        drag.onTouch(handle, event(MotionEvent.ACTION_POINTER_DOWN, 200, 260));
        check(handle.delayed == null, "pointer down clears long-press timer");
        drag.onTouch(handle, event(MotionEvent.ACTION_UP, 160, 260));
        check(handle.clicks == 1 && handle.longClicks == 2, "pointer down suppresses click and long press");

        // 6. Declined performLongClick() keeps tap clickable on ACTION_UP and does not repeat.
        handle.longClickResult = false;
        drag.onTouch(handle, event(MotionEvent.ACTION_DOWN, 160, 260));
        handle.fireDelayed();
        check(handle.longClicks == 3 && handle.pressed && handle.delayed == null, "declined long click leaves pressed and does not repeat");
        drag.onTouch(handle, event(MotionEvent.ACTION_UP, 160, 260));
        check(handle.clicks == 2, "declined long click still triggers click on up");

        // 7. Hold fires long press, then moving past slop cancels repeat, lets drag continue, and saves without click.
        handle.longClickResult = true;
        float startX = handle.x, startY = handle.y;
        drag.onTouch(handle, event(MotionEvent.ACTION_DOWN, 160, 260));
        handle.fireDelayed();
        check(handle.longClicks == 4 && !handle.pressed && handle.delayed != null, "hold fired before drag");
        drag.onTouch(handle, event(MotionEvent.ACTION_MOVE, 210, 310));
        check(handle.delayed == null && handle.x == startX + 50f && handle.y == startY + 50f, "drag continues after hold and stops repeat");
        drag.onTouch(handle, event(MotionEvent.ACTION_UP, 210, 310));
        check(handle.clicks == 2, "drag after hold must not fire click");

        drag.onTouch(handle, event(MotionEvent.ACTION_DOWN, 160, 260));
        handle.fireDelayed();
        check(handle.longClicks == 5 && handle.delayed != null, "mid-hold repeat scheduled before cancel");
        Runnable queuedBeforeCancel = handle.delayed;
        drag.onTouch(handle, event(MotionEvent.ACTION_CANCEL, 160, 260));
        check(handle.delayed == null && !handle.pressed, "cancel mid-hold clears repeat timer and pressed");
        queuedBeforeCancel.run();
        check(handle.longClicks == 5 && handle.delayed == null, "late repeat callback after cancel must not fire");
        drag.onTouch(handle, event(MotionEvent.ACTION_UP, 160, 260));
        check(handle.clicks == 2, "up after cancel must not fire click");

        // 8. Non-opt-in OverlayDrag never schedules long press even if view reports isLongClickable.
        View other = new View(ctx);
        other.width = 54;
        other.height = 54;
        other.setLongClickable(true);
        other.shown = true;
        OverlayDrag otherDrag = OverlayDrag.attach(parent, other, "other");
        otherDrag.onTouch(other, event(MotionEvent.ACTION_DOWN, 10, 10));
        check(other.delayed == null, "non-opt-in drag must not schedule long press");

        drag.detach();
        otherDrag.detach();
        check(handle.touchListener == null, "detach clears touch listener");

        System.out.println("PASS: OverlayDrag tap, drag, cancel, and long-press transitions");
    }
}
