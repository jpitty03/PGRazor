package dev.pgrazor;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.Toast;
import java.util.Locale;

/** Copies coordinates as "lat, lon" at 6 decimals, the precision the map and Teleport show. */
final class CoordinateClipboard {
    private CoordinateClipboard() {}

    static String text(double latitude, double longitude) {
        return String.format(Locale.US, "%.6f, %.6f", latitude, longitude);
    }

    /** Read plain coordinate text only; never resolve clipboard URIs or other content. */
    static String coordinates(Activity activity) {
        try {
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipDescription description = clipboard == null ? null : clipboard.getPrimaryClipDescription();
            if (description == null || (!description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)
                    && !description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML))) return "";
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence value = clip.getItemAt(0).getText();
            if (value == null || value.length() > 256) return "";
            double[] point = CoordinateInput.find(value.toString());
            return point == null ? "" : java.math.BigDecimal.valueOf(point[0]).toPlainString()
                    + ", " + java.math.BigDecimal.valueOf(point[1]).toPlainString();
        } catch (RuntimeException unavailable) {
            return "";
        }
    }

    /** Copies and confirms with a short toast naming what was copied ({@code done}). */
    static void copy(Activity activity, double latitude, double longitude, String done) {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) return;
        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        String text = text(latitude, longitude);
        clipboard.setPrimaryClip(ClipData.newPlainText("Coordinates", text));
        Toast.makeText(activity, done + ": " + text, Toast.LENGTH_SHORT).show();
    }
}
