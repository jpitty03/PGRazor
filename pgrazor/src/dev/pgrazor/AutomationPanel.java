package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Automation hub (Shiny Sniper and one-shot tasks), opened from the quick menu and mirrored in the settings panel's
 * "Automation" section. Shiny Sniper runs until stopped; every other task runs once when the user starts it, with no recurring
 * toggles. The Daily Incense Session and Remote Gym Feeding dialogs drive the coordinator-owned
 * {@link OneShotAutomation} runtime; Mass Evolve reuses the existing {@link BatchEvolutionSettings}.
 * Chrome follows {@link MapTheme}; polling and dialogs stay scoped through {@link DialogLifecycle}.
 */
public final class AutomationPanel {
    private AutomationPanel() {}

    /**
     * The Automation list: tasks grouped by category, the way the settings home groups its pages. Each row
     * carries the game's own icon for the task (bundled PokeMiners art, see assets/map-icons/NOTICE.txt),
     * a line on what it does, and "Running" while it runs.
     */
    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = MapTheme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(ui, 16); body.setPadding(pad, MapTheme.dp(ui, 4), pad, pad);
        final AlertDialog[] holder = new AlertDialog[1];
        final java.util.List<Runnable> recolor = new java.util.ArrayList<>();
        category(ui, body, "Daily", recolor);
        task(ui, body, holder, recolor, "auto-dailies.png", false, "EZ Button Dailies", "Runs your daily tasks in one go",
            EzDailies.running(), () -> EzDailiesDialog.show(activity));
        category(ui, body, "Catching", recolor);
        task(ui, body, holder, recolor, "auto-shundo.png", true, "Shiny Sniper*", "Experimental · teleports to spawns and catches the shiny ones",
            ShundoSniper.active(), () -> ShundoSniper.show(activity));
        task(ui, body, holder, recolor, "auto-shiny-scan.png", true, "Shiny Scanner", "Experimental · checks wild Pokémon within 80 m for shinies",
            ShinyScanner.enabled(), () -> ShinyScanner.show(activity));
        category(ui, body, "Battles", recolor);
        task(ui, body, holder, recolor, "auto-raid.png", false, "Auto-Raid*", "Joins nearby raids of the tiers and bosses you pick",
            AutoRaid.running(), () -> AutoRaidDialog.show(activity));
        task(ui, body, holder, recolor, "auto-rocket.png", false, "Auto Rocket*", "Battles Team GO Rocket at nearby PokéStops",
            AutoRocket.running(), () -> AutoRocketDialog.show(activity));
        task(ui, body, holder, recolor, "auto-max.png", false, "Auto Max*", "Joins Max Battles at nearby Power Spots",
            AutoMax.running(), () -> AutoMaxDialog.show(activity));
        task(ui, body, holder, recolor, "gym.png", false, "Auto Gym*", "Battles gyms in an area and places defenders",
            AutoGym.running(), () -> AutoGymDialog.show(activity));
        category(ui, body, "Exploring", recolor);
        task(ui, body, holder, recolor, "auto-tour.png", false, "PokéStop Tour*", "Visits a GPX list of PokéStops to stamp or spin them",
            StampRally.running(), () -> StampRallyDialog.show(activity));
        task(ui, body, holder, recolor, "auto-incense.png", false, "Daily Incense Session*", "Walks a straight line while Daily Adventure Incense is active",
            OneShotAutomation.incenseRunning(), () -> showIncense(activity));
        category(ui, body, "Gyms, Friends & Pokémon", recolor);
        task(ui, body, holder, recolor, "gym.png", false, "My gym defenders", "Placement timers, estimated coins and battle requests",
            false, () -> DefenderPanel.show(activity));
        task(ui, body, holder, recolor, "auto-gym-feed.png", false, "Remote Gym Feeding", "Feeds the gyms you defend with surplus berries",
            OneShotAutomation.remoteFeedRunning(), () -> showRemoteFeed(activity));
        task(ui, body, holder, recolor, "auto-gifts.png", false, "Send & Open Gifts", "Sends gifts to friends, then opens the ones you received",
            GiftBatchSettings.running(), () -> GiftBatchDialog.show(activity));
        task(ui, body, holder, recolor, "auto-friends.png", false, "Friends", "Add or prune friends",
            Friends.running(), () -> FriendsDialog.show(activity));
        task(ui, body, holder, recolor, "auto-trade.png", false, "Trade", "Trades tagged Pokémon between your accounts",
            Trade.running(), () -> TradeDialog.show(activity));
        task(ui, body, holder, recolor, "auto-evolve.png", false, "Mass Evolve", "Evolves a tagged group of Pokémon",
            BatchEvolutionSettings.enabled(), () -> BatchEvolutionSettings.show(activity));
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Automation").setView(scroll)
            .setPositiveButton("Close", null).create();
        holder[0] = dialog;
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> {
            MapTheme.style(body); MapTheme.styleButtons(dialog);
            for (Runnable r : recolor) r.run();  // after style(), which inks every label alike
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
        });
        dialog.show();
    }

    private static void category(Context ui, LinearLayout body, String label, java.util.List<Runnable> recolor) {
        TextView t = new TextView(ui); t.setText(label); t.setTextSize(13); t.setTypeface(SettingsUi.medium());
        t.setPadding(MapTheme.dp(ui, 4), MapTheme.dp(ui, body.getChildCount() == 0 ? 4 : 16), 0, MapTheme.dp(ui, 6));
        body.addView(t); recolor.add(() -> t.setTextColor(SettingsUi.accent()));
    }

    /** One task row: icon tile, name, a line about it (or "Running"), chevron; tapping opens its dialog. */
    private static void task(Context ui, LinearLayout body, AlertDialog[] holder, java.util.List<Runnable> recolor, String icon, boolean tint,
                             String label, String about, boolean running, Runnable open) {
        // A trailing * marks a task that walks or teleports: it is shown switched off while Location spoofing is off.
        final boolean travel = label.endsWith("*"); final String name = travel ? label.substring(0, label.length() - 1) : label;
        final boolean off = travel && !running && !Control.desiredEnabled();
        LinearLayout row = new LinearLayout(ui); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(MapTheme.dp(ui, 60)); row.setPadding(MapTheme.dp(ui, 10), MapTheme.dp(ui, 8), MapTheme.dp(ui, 8), MapTheme.dp(ui, 8));
        row.setClickable(true); row.setFocusable(true); row.setContentDescription(name);
        LinearLayout tile = new LinearLayout(ui); tile.setGravity(Gravity.CENTER);
        ImageView image = new ImageView(ui); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap bitmap = null;
        try (java.io.InputStream in = PgAssets.open(ui, "pgrazor/map-icons/" + icon)) { bitmap = BitmapFactory.decodeStream(in); }
        catch (Exception missing) { }
        if (bitmap != null) {
            image.setImageBitmap(bitmap); tile.addView(image, new LinearLayout.LayoutParams(MapTheme.dp(ui, 28), MapTheme.dp(ui, 28)));
            if (tint) recolor.add(() -> image.setColorFilter(SettingsUi.accent(), PorterDuff.Mode.SRC_IN));  // white art: theme accent
        } else {
            MenuIcon glyph = new MenuIcon(ui, MenuIcon.AUTOMATION); glyph.accent = true;
            tile.addView(glyph, new LinearLayout.LayoutParams(MapTheme.dp(ui, 20), MapTheme.dp(ui, 20)));
        }
        row.addView(tile, new LinearLayout.LayoutParams(MapTheme.dp(ui, 40), MapTheme.dp(ui, 40)));
        LinearLayout texts = new LinearLayout(ui); texts.setOrientation(LinearLayout.VERTICAL); texts.setPadding(MapTheme.dp(ui, 12), 0, 0, 0);
        TextView title = new TextView(ui); title.setText(name); title.setTextSize(15); title.setTypeface(SettingsUi.medium()); texts.addView(title);
        TextView line = new TextView(ui); line.setText(running ? "Running" : off ? "Needs Location spoofing" : about); line.setTextSize(12); line.setMaxLines(2);
        line.setEllipsize(android.text.TextUtils.TruncateAt.END); texts.addView(line);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(new SettingsUi.Chevron(ui), new LinearLayout.LayoutParams(MapTheme.dp(ui, 24), MapTheme.dp(ui, 24)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = MapTheme.dp(ui, 6); body.addView(row, params);
        recolor.add(() -> {
            row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(ui)));
            tile.setBackground(SettingsUi.rounded(ui, SettingsUi.accentSoft(), 10));
            line.setTextColor(running ? SettingsUi.accent() : SettingsUi.muted());
        });
        if (off) { row.setAlpha(0.45f); row.setOnClickListener(v -> Toast.makeText(ui, Control.NEEDS_SPOOFING, Toast.LENGTH_SHORT).show()); return; }
        row.setOnClickListener(v -> { if (holder[0] != null) holder[0].dismiss(); open.run(); });
    }

    /** The status overlay's tap: the dialog of the automation it is showing, else this panel. */
    public static void showRunning(Activity activity) {
        if (Trade.overlayVisible()) TradeDialog.show(activity);
        else if (EzDailies.running()) EzDailiesDialog.show(activity);
        else if (AutoRaid.running()) AutoRaidDialog.show(activity);
        else if (AutoRocket.running()) AutoRocketDialog.show(activity);
        else if (AutoMax.running()) AutoMaxDialog.show(activity);
        else if (AutoGym.running()) AutoGymDialog.show(activity);
        else if (StampRally.running()) StampRallyDialog.show(activity);
        else if (OneShotAutomation.remoteFeedRunning()) showRemoteFeed(activity);
        else if (OneShotAutomation.overlayVisible()) showIncense(activity);  // a session, or the hold after one
        else show(activity);
    }

    public static void showIncense(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = MapTheme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView description = new TextView(ui);
        description.setText("Activate Daily Adventure Incense in the game first. This steers a straight line at 10.5 km/h "
            + "for up to 15 minutes, or 30 when an event doubles the incense. Stop any time. "
            + "Galarian birds open automatically for you to handle. Walking and VGP stop. Move the joystick to resume idle walking.");
        body.addView(description);
        TextView headingLabel = new TextView(ui); headingLabel.setText("Heading (0–359°)"); body.addView(headingLabel);
        EditText headingInput = new EditText(ui); headingInput.setSingleLine(true);
        headingInput.setInputType(InputType.TYPE_CLASS_NUMBER); headingInput.setText(defaultHeading());
        body.addView(headingInput);
        CheckBox longSession = new CheckBox(ui); longSession.setText("30-minute session"); body.addView(longSession);
        TextView status = new TextView(ui); status.setText(OneShotAutomation.incenseStatus()); body.addView(status);
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start session"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop session"); body.addView(stop);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Daily Incense Session").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean running = OneShotAutomation.incenseRunning();
            SettingsUi.enabled(headingInput, !running); longSession.setEnabled(!running);
            start.setEnabled(!running); stop.setEnabled(running||OneShotAutomation.idleBlocked());
            status.setText(OneShotAutomation.incenseStatus());
        };
        Runnable refresh = new Runnable() { public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } } };
        start.setOnClickListener(v -> {
            int heading;
            try { heading = parseHeading(headingInput.getText().toString()); }
            catch (IllegalArgumentException invalid) { headingInput.setError(invalid.getMessage()); return; }
            try { OneShotAutomation.startIncense(heading, longSession.isChecked() ? 30 : 15); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { OneShotAutomation.stopIncense(); update.run(); });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            MapTheme.style(body); MapTheme.styleButtons(dialog);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
            handler.post(refresh);
        });
        dialog.show();
    }

    /** Remote Gym Feeding: one batch across currently defended gyms, using surplus berries. */
    public static void showRemoteFeed(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = MapTheme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView description = new TextView(ui);
        description.setText("Feeds the gyms you currently defend once, using surplus berries. Nanab is fed down to its "
            + "reserve, then surplus Razz. Pinap is optional and off by default. A single batch runs now — there is no "
            + "recurring schedule. The game's own server limits still apply, so some feeds may be declined. No dust or "
            + "candy payout is promised.");
        body.addView(description);
        EditText nanab = numberField(ui, "0");
        TextView nanabLabel = new TextView(ui); nanabLabel.setText("Nanab Berry reserve (0–1000)"); body.addView(nanabLabel); body.addView(nanab);
        EditText razz = numberField(ui, "20");
        TextView razzLabel = new TextView(ui); razzLabel.setText("Razz Berry reserve (0–1000)"); body.addView(razzLabel); body.addView(razz);
        CheckBox pinap = new CheckBox(ui); pinap.setText("Also feed surplus Pinap berries"); pinap.setChecked(false); body.addView(pinap);
        EditText pinapReserve = numberField(ui, "50");
        TextView pinapLabel = new TextView(ui); pinapLabel.setText("Pinap Berry reserve (0–1000)"); body.addView(pinapLabel); body.addView(pinapReserve);
        TextView status = new TextView(ui); status.setText(OneShotAutomation.remoteFeedStatus()); body.addView(status);
        Button read = new Button(ui); read.setText("Refresh defenders only"); read.setAllCaps(false); body.addView(read);
        read.setOnClickListener(v->{try{OneShotAutomation.readDefenders();}catch(IllegalStateException e){toast(activity,e.getMessage());}});
        Button defenders=new Button(ui);defenders.setAllCaps(false);defenders.setText("My gym defenders");body.addView(defenders);
        defenders.setOnClickListener(v->DefenderPanel.show(activity));
        Button slotter=new Button(ui);slotter.setAllCaps(false);slotter.setText("Nearby feeding & auto-placement settings");body.addView(slotter);
        slotter.setOnClickListener(v->GymAutomationSettings.show(activity));
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start feed"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop feed"); body.addView(stop);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Remote Gym Feeding").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean running = OneShotAutomation.remoteFeedRunning();
            read.setEnabled(!running);
            SettingsUi.enabled(nanab, !running); SettingsUi.enabled(razz, !running); pinap.setEnabled(!running);
            SettingsUi.enabled(pinapReserve, !running && pinap.isChecked());
            start.setEnabled(!running); stop.setEnabled(running);
            status.setText(OneShotAutomation.remoteFeedStatus());
        };
        Runnable refresh = new Runnable() { public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } } };
        pinap.setOnCheckedChangeListener((v, on) -> update.run());
        start.setOnClickListener(v -> {
            int nanabReserve, razzReserve;
            try { nanabReserve = parseReserve(nanab.getText().toString()); }
            catch (IllegalArgumentException invalid) { nanab.setError(invalid.getMessage()); return; }
            try { razzReserve = parseReserve(razz.getText().toString()); }
            catch (IllegalArgumentException invalid) { razz.setError(invalid.getMessage()); return; }
            boolean feedPinap = pinap.isChecked();
            int pinapReserveValue;
            if (feedPinap) {
                try { pinapReserveValue = parseReserve(pinapReserve.getText().toString()); }
                catch (IllegalArgumentException invalid) { pinapReserve.setError(invalid.getMessage()); return; }
            } else {
                pinapReserveValue = reserveOr(pinapReserve.getText().toString(), 50);
            }
            try { OneShotAutomation.startRemoteFeed(nanabReserve, razzReserve, feedPinap, pinapReserveValue); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { OneShotAutomation.stopRemoteFeed(); update.run(); });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            MapTheme.style(body); MapTheme.styleButtons(dialog);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
            handler.post(refresh);
        });
        dialog.show();
    }

    private static EditText numberField(Context ui, String initial) {
        EditText field = new EditText(ui); field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER); field.setText(initial); return field;
    }

    /** The current engine bearing is the sensible default, falling back to due north if non-finite. */
    private static String defaultHeading() {
        double bearing = Control.engine.bearing;
        if (!Double.isFinite(bearing)) return "0";
        int heading = (((int) Math.round(bearing)) % 360 + 360) % 360;
        return String.valueOf(heading);
    }

    private static int parseHeading(String value) {
        try { int n = Integer.parseInt(value.trim()); if (n >= 0 && n <= 359) return n; }
        catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException("Enter a heading from 0 to 359.");
    }

    private static int parseReserve(String value) {
        try { int n = Integer.parseInt(value.trim()); if (n >= 0 && n <= 1000) return n; }
        catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException("Enter a whole number from 0 to 1000.");
    }

    private static int reserveOr(String value, int fallback) {
        try { int n = Integer.parseInt(value.trim()); if (n >= 0 && n <= 1000) return n; }
        catch (NumberFormatException ignored) {}
        return fallback;
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null || message.isEmpty() ? "Could not start." : message, Toast.LENGTH_SHORT).show();
    }
}
