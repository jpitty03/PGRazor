package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

/**
 * Quick-teleport modals for the {@link QuickMenu}. Both delegate the actual move to a
 * {@link TeleportTarget} (the host validates readiness and calls {@link Control#teleport}, or
 * {@link Control#walkTo} for the coordinate modal's Walk button),
 * and reuse the shared {@link SavedPlaces} store. Persistence reads run off the UI thread.
 */
public final class QuickLocationDialogs {
    private QuickLocationDialogs() {}

    /** Applies a destination; returns false when it was rejected so the modal can stay open. */
    public interface TeleportTarget { boolean teleport(double latitude, double longitude); }

    /** A simple latitude/longitude modal (no speed field): Teleport there, or Walk there at the current speed. */
    public static void showTeleport(Activity activity, TeleportTarget target, TeleportTarget walk) {
        if (activity.isFinishing() || activity.isDestroyed() || !activity.hasWindowFocus()) return;
        Context ctx = themed(activity);
        LinearLayout form = new LinearLayout(ctx); form.setOrientation(LinearLayout.VERTICAL);
        int p = dp(ctx, 22); form.setPadding(p, dp(ctx, 8), p, dp(ctx, 8));
        // Where you are now, with a button to copy it.
        final double hereLat = Control.engine.latitude, hereLon = Control.engine.longitude;
        LinearLayout here = new LinearLayout(ctx); here.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.TextView hereText = new android.widget.TextView(ctx);
        hereText.setText("You are at\n" + CoordinateClipboard.text(hereLat, hereLon)); hereText.setTextSize(14);
        here.addView(hereText, new LinearLayout.LayoutParams(0, -2, 1));
        android.widget.Button copy = new android.widget.Button(ctx); copy.setText("Copy"); copy.setAllCaps(false); copy.setTextSize(13);
        copy.setContentDescription("Copy your current coordinates");
        MapTheme.setButtonBackground(copy);
        copy.setOnClickListener(v -> CoordinateClipboard.copy(activity, hereLat, hereLon, "Your location copied"));
        here.addView(copy, new LinearLayout.LayoutParams(dp(ctx, 76), dp(ctx, 48)));
        android.widget.Button favorite = new android.widget.Button(ctx); favorite.setText("Favorite"); favorite.setAllCaps(false); favorite.setTextSize(13);
        favorite.setContentDescription("Save your current location to Favorites");
        MapTheme.setButtonBackground(favorite);
        favorite.setOnClickListener(v -> new FavoritesDialog(activity,target,walk,null).save(hereLat,hereLon,null));
        LinearLayout.LayoutParams favoriteLp = new LinearLayout.LayoutParams(dp(ctx, 92), dp(ctx, 48)); favoriteLp.leftMargin = dp(ctx, 6);
        here.addView(favorite, favoriteLp);
        LinearLayout.LayoutParams hereLp = new LinearLayout.LayoutParams(-1, -2); hereLp.bottomMargin = dp(ctx, 8);
        form.addView(here, hereLp);
        EditText coordinates = input(ctx, "Latitude, longitude");
        coordinates.setText(CoordinateClipboard.coordinates(activity));
        coordinates.setSelectAllOnFocus(true);
        form.addView(coordinates);
        AlertDialog dialog = new AlertDialog.Builder(ctx).setTitle("Go to coordinates").setView(form)
            .setNegativeButton("Cancel", null).setNeutralButton("Walk", null).setPositiveButton("Teleport", null).create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                double[] point;
                try { point=CoordinateInput.parse(coordinates.getText().toString()); }
                catch (IllegalArgumentException e) { coordinates.setError(e.getMessage()); return; }
                TeleportDialog.confirm(activity,point[0],point[1],(lat,lon)->{
                    if(!target.teleport(lat,lon))return false;
                    dialog.dismiss();return true;
                });
            });
            // Walking needs no cooldown check: it starts from where you are at the current speed.
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                double[] point;
                try { point=CoordinateInput.parse(coordinates.getText().toString()); }
                catch (IllegalArgumentException e) { coordinates.setError(e.getMessage()); return; }
                if(walk.teleport(point[0],point[1])){
                    dialog.dismiss();
                    Toast.makeText(activity,"Walking to "+CoordinateClipboard.text(point[0],point[1]),Toast.LENGTH_SHORT).show();
                }
            });
        });
        DialogLifecycle.bind(activity,dialog,null);dialog.show();
    }

    public static void showFavorites(Activity activity, TeleportTarget target, TeleportTarget walk) {
        if (!activity.hasWindowFocus()) return;
        new FavoritesDialog(activity,target,walk,null).open(Control.engine.latitude,Control.engine.longitude,null);
    }

    private static EditText input(Context ctx, String hint) {
        EditText e = new EditText(ctx); e.setSingleLine(true); e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        return e;
    }
    private static Context themed(Activity a) {
        return new ContextThemeWrapper(a, Control.darkTheme() ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
    }
    private static int dp(Context c, float x) { return Math.round(x * c.getResources().getDisplayMetrics().density); }
}
