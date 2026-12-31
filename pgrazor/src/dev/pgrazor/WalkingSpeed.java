package dev.pgrazor;

import java.util.Locale;

/** Values shared by the walking-speed slider and its decimal field. */
final class WalkingSpeed {
    private WalkingSpeed() {}

    // The first step after pause is 0.5 km/h. Skip the four invalid tenths.
    private static final int SKIPPED = 4;
    static final int MAX_PROGRESS = MotionEngine.MAX_SPEED_KMH * 10 - SKIPPED;

    static double fromProgress(int progress) {
        return progress == 0 ? 0 : (progress + SKIPPED) / 10.0;
    }

    static int progress(double kmh) {
        return kmh == 0 ? 0 : (int) Math.round(kmh * 10) - SKIPPED;
    }

    /** Keep presets compact and show hundredths for manually entered speeds. */
    static String label(double kmh) {
        if (kmh == Math.round(kmh * 10) / 10.0) return kmh + " km/h";
        return String.format(Locale.US, "%.2f km/h", kmh);
    }

    /** Invalid and partially typed values leave the slider at its last valid position. */
    static double parse(CharSequence text) {
        try {
            double value = Double.parseDouble(text.toString().trim().replace(',', '.'));
            return MotionEngine.validSpeed(value) ? value : Double.NaN;
        } catch (NumberFormatException invalid) {
            return Double.NaN;
        }
    }
}
