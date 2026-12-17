package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.view.View;

/** The app's dialog look for panels outside this package (they cannot reach the package-private MapTheme). */
public final class ThemedDialogs {
    private ThemedDialogs() {}

    /** The shared dialog context: themed and faded in like every other PGRazor dialog. */
    public static Context context(Activity activity) { return MapTheme.wrap(activity); }

    /** Call from the show listener: themed surface, content colours and accented action buttons. */
    public static void apply(AlertDialog dialog, View content) {
        if (content != null) MapTheme.style(content);
        MapTheme.styleButtons(dialog);
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
    }
}
