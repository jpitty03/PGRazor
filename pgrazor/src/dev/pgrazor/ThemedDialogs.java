package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.View;

/** The app's dialog look for panels outside this package (they cannot reach the package-private themes). */
public final class ThemedDialogs {
    private ThemedDialogs() {}

    /** The shared dialog context: themed and faded in like every other PGRazor dialog. */
    public static Context context(Activity activity) { return MapTheme.wrap(activity); }

    /**
     * Call from the show listener: the quick menu's panel look (as Feeds and Autowalk), with a centred
     * title and short rule, a rounded card, themed content and pill buttons.
     */
    public static void apply(AlertDialog dialog, View content) {
        if (content != null) { FeedTheme.style(content); FeedTheme.styleGameButtons(content); }
        FeedTheme.styleButtons(dialog);
    }
}
