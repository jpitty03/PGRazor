package dev.pgrazor;

/** Where a rail goes when it is mounted to the R button. Pure math, also tested on the host JVM. */
final class RailLayout {
    private RailLayout() {}

    /** Length of a rail along its axis: the gap to the R button, then the buttons and the gaps between them. */
    static float length(int count, float button, float gap) { return count <= 0 ? 0 : count * (button + gap); }

    /**
     * True when the rail grows right or down from R. It turns around when that side is too short and the
     * other side has more space, for example after the user drags R to the right edge.
     */
    static boolean forward(float anchorStart, float anchorEnd, float start, float end, float length) {
        float ahead = end - anchorEnd, behind = anchorStart - start;
        return length <= ahead || ahead >= behind;
    }

    /** Scale that makes the rail fit on the side it grows to; never above 1. */
    static float fit(float anchorStart, float anchorEnd, float start, float end, float length) {
        if (length <= 0) return 1;
        float space = forward(anchorStart, anchorEnd, start, end, length) ? end - anchorEnd : anchorStart - start;
        return Math.max(.4f, Math.min(1f, space / length));
    }

    /** Start of button {@code index} inside the rail; index 0 is always the one next to R. */
    static float offset(int index, int count, float button, float gap, boolean forward) {
        float near = gap + index * (button + gap);
        return forward ? near : length(count, button, gap) - near - button;
    }
}
