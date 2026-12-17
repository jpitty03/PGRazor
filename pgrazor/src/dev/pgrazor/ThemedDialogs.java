package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;
import java.util.ArrayList;
import java.util.List;

/** The app's dialog look for panels outside this package (they cannot reach the package-private themes). */
public final class ThemedDialogs {
    private ThemedDialogs() {}

    /** The shared dialog context: themed and faded in like every other PGRazor dialog. */
    public static Context context(Activity activity) { return MapTheme.wrap(activity); }

    /**
     * Call from the show listener: the quick menu's panel look (as Feeds and Autowalk), with a centred
     * title and short rule, a rounded card, themed content and pill buttons. Switches keep the Settings
     * toggle (teal knob) instead of the feed dialogs' game-style ring knob.
     */
    public static void apply(AlertDialog dialog, View content) {
        if (content != null) {
            List<Switch> switches = new ArrayList<>();
            collect(content, switches);
            List<Drawable[]> looks = new ArrayList<>();
            List<Integer> widths = new ArrayList<>();
            for (Switch s : switches) { looks.add(new Drawable[]{s.getThumbDrawable(), s.getTrackDrawable()}); widths.add(s.getSwitchMinWidth()); }
            FeedTheme.style(content); FeedTheme.styleGameButtons(content);
            for (int i = 0; i < switches.size(); i++) {
                Switch s = switches.get(i);
                s.setThumbDrawable(looks.get(i)[0]); s.setTrackDrawable(looks.get(i)[1]); s.setSwitchMinWidth(widths.get(i));
                s.setThumbTintList(SettingsUi.switchThumb()); s.setTrackTintList(SettingsUi.switchTrack());
            }
        }
        FeedTheme.styleButtons(dialog);
    }

    private static void collect(View view, List<Switch> out) {
        if (view instanceof Switch) out.add((Switch) view);
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }
}
