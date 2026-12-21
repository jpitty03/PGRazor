package dev.pgrazor;

/** The numbers behind {@link Stepper}. Pure Java, so a test can check them. */
final class Steps {
    private Steps() {}

    /** The next value: on the grid of the step, so 32 with step 5 goes to 35 or 30, and never outside the limits. */
    static int next(int value, int step, boolean up, int min, int max) {
        int to = up ? Math.floorDiv(value, step) * step + step : -Math.floorDiv(-value, step) * step - step;
        return clamp(to, min, max);
    }
    /** A held button takes larger steps after a while. */
    static int held(int step, int repeats) { return repeats < 10 ? step : repeats < 25 ? step * 5 : step * 10; }
    static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }
}
