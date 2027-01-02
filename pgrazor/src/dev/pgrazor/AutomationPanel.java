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
import android.view.View;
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
 * Chrome follows {@link Theme}; polling and dialogs stay scoped through {@link DialogLifecycle}.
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
        Modules.checkExpiry();
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, Theme.dp(ui, 4), pad, pad);
        final AlertDialog[] holder = new AlertDialog[1];
        final java.util.List<Runnable> recolor = new java.util.ArrayList<>();
        final java.util.List<View> group = new java.util.ArrayList<>();
        category(ui, body, group, "Daily", recolor);
        task(ui, group, holder, recolor, "auto-dailies.png", false, "EZ Button Dailies", "Runs your daily tasks in one go",
            EzDailies.running() && !EzDailies.standaloneIncenseRunning(), () -> EzDailiesDialog.show(activity));
        task(ui, group, holder, recolor, "auto-incense.png", false, "Daily Incense Session*", "Walk nearby Routes or follow a heading",
            EzDailies.standaloneIncenseRunning(), () -> showIncense(activity));
        category(ui, body, group, "Catching", recolor);
        task(ui, group, holder, recolor, "auto-shundo.png", true, "Shiny Sniper*", "Walks or teleports to spawns and catches the shiny ones",
            ShundoSniper.active(), () -> ShundoSniper.show(activity));
        task(ui, group, holder, recolor, "auto-shiny-scan.png", true, "Shiny Scanner", "Experimental · checks wild Pokémon within 80 m for shinies",
            ShinyScanner.enabled(), () -> ShinyScanner.show(activity));
        category(ui, body, group, "Battles", recolor);
        task(ui, group, holder, recolor, "auto-raid.png", false, "Auto-Raid*", "Joins nearby raids of the tiers and bosses you pick",
            AutoRaid.running(), () -> AutoRaidDialog.show(activity));
        task(ui, group, holder, recolor, "auto-rocket.png", false, "Auto Rocket*", "Battles Team GO Rocket at nearby PokéStops",
            AutoRocket.running(), () -> AutoRocketDialog.show(activity));
        task(ui, group, holder, recolor, "auto-max.png", false, "Auto Max*", "Joins Max Battles at nearby Power Spots",
            AutoMax.running(), () -> AutoMaxDialog.show(activity));
        task(ui, group, holder, recolor, "gym.png", false, "Auto Gym*", "Battles gyms in an area and places defenders",
            AutoGym.running(), () -> AutoGymDialog.show(activity));
        if (Modules.hasPvp())
            task(ui, group, holder, recolor, "type-2.png", false, "Auto PvP (Preview)",
                "Check a team against league limits and shared weaknesses", false, () -> Modules.openPvp(activity));
        category(ui, body, group, "Exploring", recolor);
        task(ui, group, holder, recolor, "auto-tour.png", false, "PokéStop Tour*", "Follows a GPX route to collect stamps at PokéStops and Gyms or spin PokéStops",
            StampRally.running(), () -> StampRallyDialog.show(activity));
        category(ui, body, group, "Gyms, Friends & Pokémon", recolor);
        task(ui, group, holder, recolor, "auto-gym-feed.png", false, "Remote Gym Feeding", "Feeds the gyms you defend with surplus berries",
            OneShotAutomation.remoteFeedRunning(), () -> showRemoteFeed(activity));
        task(ui, group, holder, recolor, "auto-gifts.png", false, "Send & Open Gifts", "Sends gifts to friends, then opens the ones you received",
            GiftBatchSettings.running(), () -> GiftBatchDialog.show(activity));
        task(ui, group, holder, recolor, "auto-friends.png", false, "Friends", "Add or prune friends",
            Friends.running(), () -> FriendsDialog.show(activity));
        task(ui, group, holder, recolor, "auto-trade.png", false, "Trade", "Trades tagged Pokémon between your accounts",
            Trade.running(), () -> TradeDialog.show(activity));
        task(ui, group, holder, recolor, "auto-evolve.png", false, "Mass Evolve", "Evolves a tagged group of Pokémon",
            BatchEvolutionSettings.enabled(), () -> BatchEvolutionSettings.show(activity));
        flush(ui, body, group);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog.Builder builder = Theme.builder(ui).setTitle("Automation").setView(scroll)
            .setPositiveButton("Close", null);
        if (Modules.available()) builder.setNeutralButton("Modules", (d, i) -> Modules.browse(activity));
        AlertDialog dialog = builder.create();
        Modules.trackPvpWindow(dialog);
        holder[0] = dialog;
        DialogNavigation.bind(activity, dialog, DialogNavigation.Page.AUTOMATION, scroll, null);
        dialog.setOnShowListener(d -> {
            Theme.style(body);
            for (Runnable r : recolor) r.run();  // after style(), which inks every label alike
            // Size the window before applying Acrylic. At creation Android can report MATCH_PARENT;
            // styling that first and narrowing it afterwards skips the floating-window blur setup.
            fitWidth(dialog, body);
            Theme.chrome(dialog);
            Theme.card(dialog);
        });
        dialog.show();
    }

    /** Narrows the window to two tiles as wide as the longest task name needs (never wider than the screen). */
    private static void fitWidth(AlertDialog dialog, LinearLayout body) {
        android.view.Window w = dialog.getWindow();
        if (w == null) return;
        Context c = dialog.getContext();
        float longest = 0;
        java.util.ArrayDeque<View> todo = new java.util.ArrayDeque<>(); todo.add(body);
        while (!todo.isEmpty()) {
            View v = todo.poll();
            if (v.getTag() instanceof TextView) {
                TextView t = (TextView) v.getTag();
                longest = Math.max(longest, android.text.Layout.getDesiredWidth(t.getText(), t.getPaint()));
            }
            if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) todo.add(((android.view.ViewGroup) v).getChildAt(i));
        }
        if (longest <= 0) return;
        // Tile: padding 8 + icon 36 + gap 8 + name + padding 6, plus a little slack; then the 6dp gap between
        // tiles, the body padding (16 a side) and the card's content inset (16 a side).
        int tile = Math.round(longest) + Theme.dp(c, 8 + 36 + 8 + 6 + 12);
        int want = 2 * tile + Theme.dp(c, 6 + 32 + 32);
        int screen = c.getResources().getDisplayMetrics().widthPixels - Theme.dp(c, 24);
        w.setLayout(Math.min(want, screen), w.getAttributes().height);
    }

    private static void category(Context ui, LinearLayout body, java.util.List<View> group, String label, java.util.List<Runnable> recolor) {
        flush(ui, body, group);
        TextView t = new TextView(ui); t.setText(label); t.setTextSize(13); t.setTypeface(Theme.medium());
        t.setPadding(Theme.dp(ui, 4), Theme.dp(ui, body.getChildCount() == 0 ? 4 : 16), 0, Theme.dp(ui, 6));
        body.addView(t); recolor.add(() -> t.setTextColor(Theme.accent()));
    }

    /** Lays out a category's tiles two to a row; an odd last tile keeps its half width. */
    private static void flush(Context ui, LinearLayout body, java.util.List<View> group) {
        int gap = Theme.dp(ui, 3);
        for (int i = 0; i < group.size(); i += 2) {
            LinearLayout row = new LinearLayout(ui); row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < i + 2; j++) {
                View cell = j < group.size() ? group.get(j) : new View(ui);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                lp.leftMargin = j == i ? 0 : gap; lp.rightMargin = j == i ? gap : 0;
                row.addView(cell, lp);
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = Theme.dp(ui, 6); body.addView(row, params);
        }
        group.clear();
    }

    /** One task tile: icon, name, and a status line while it runs or is blocked; tapping opens its dialog. */
    private static void task(Context ui, java.util.List<View> group, AlertDialog[] holder, java.util.List<Runnable> recolor, String icon, boolean tint,
                             String label, String about, boolean running, Runnable open) {
        // A trailing * marks a task that walks or teleports: it is shown switched off while Location spoofing is off.
        final boolean travel = label.endsWith("*"); final String name = travel ? label.substring(0, label.length() - 1) : label;
        final boolean off = travel && !running && !Control.desiredEnabled();
        LinearLayout row = new LinearLayout(ui); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Theme.dp(ui, 60)); row.setPadding(Theme.dp(ui, 8), Theme.dp(ui, 8), Theme.dp(ui, 6), Theme.dp(ui, 8));
        row.setClickable(true); row.setFocusable(true);
        LinearLayout tile = new LinearLayout(ui); tile.setGravity(Gravity.CENTER);
        ImageView image = new ImageView(ui); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap bitmap = null;
        try (java.io.InputStream in = PgAssets.open(ui, "pgrazor/map-icons/" + icon)) { bitmap = BitmapFactory.decodeStream(in); }
        catch (Exception missing) { }
        if (bitmap != null) {
            image.setImageBitmap(bitmap); tile.addView(image, new LinearLayout.LayoutParams(Theme.dp(ui, 28), Theme.dp(ui, 28)));
            if (tint) recolor.add(() -> image.setColorFilter(Theme.accent(), PorterDuff.Mode.SRC_IN));  // white art: theme accent
        } else {
            MenuIcon glyph = new MenuIcon(ui, MenuIcon.AUTOMATION); glyph.accent = true;
            tile.addView(glyph, new LinearLayout.LayoutParams(Theme.dp(ui, 20), Theme.dp(ui, 20)));
        }
        row.addView(tile, new LinearLayout.LayoutParams(Theme.dp(ui, 36), Theme.dp(ui, 36)));
        LinearLayout texts = new LinearLayout(ui); texts.setOrientation(LinearLayout.VERTICAL); texts.setPadding(Theme.dp(ui, 8), 0, 0, 0);
        TextView title = new TextView(ui); title.setText(NewFeatures.label(name)); title.setTextSize(14); title.setTypeface(Theme.medium()); title.setMaxLines(2); texts.addView(title);
        TextView line = new TextView(ui); line.setText(running ? "Running" : "Needs spoofing"); line.setTextSize(11); line.setMaxLines(1);
        line.setEllipsize(android.text.TextUtils.TruncateAt.END); line.setVisibility(running || off ? View.VISIBLE : View.GONE); texts.addView(line);
        row.setContentDescription(name + ". " + about);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.setTag(title);  // fitWidth() sizes the window to the longest name
        group.add(row);
        recolor.add(() -> {
            row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(ui)));
            tile.setBackground(SettingsUi.rounded(ui, Theme.accentSoft(), 10));
            line.setTextColor(running ? Theme.accent() : Theme.muted());
        });
        if (off) { row.setAlpha(0.45f); row.setOnClickListener(v -> Toast.makeText(ui, Control.NEEDS_SPOOFING, Toast.LENGTH_SHORT).show()); return; }
        row.setOnClickListener(v -> { if (holder[0] != null) holder[0].dismiss(); open.run(); });
    }

    /** The status overlay's tap: the dialog of the automation it is showing, else this panel. */
    public static void showRunning(Activity activity) {
        MultiAccount.Kind multi = MultiAccount.overlayVisible() ? MultiAccount.kind() : null;
        if (multi == MultiAccount.Kind.RAID) AutoRaidDialog.show(activity);
        else if (multi == MultiAccount.Kind.GYM) AutoGymDialog.show(activity);
        else if (multi == MultiAccount.Kind.ROCKET) AutoRocketDialog.show(activity);
        else if (multi == MultiAccount.Kind.MAX) AutoMaxDialog.show(activity);
        else if (multi == MultiAccount.Kind.DAILIES) EzDailiesDialog.show(activity);
        else if (Trade.overlayVisible()) TradeDialog.show(activity);
        else if (EzDailies.standaloneIncenseRunning()) showIncense(activity);
        else if (EzDailies.running()) EzDailiesDialog.show(activity);
        else if (AutoRaid.running()) AutoRaidDialog.show(activity);
        else if (AutoRocket.running()) AutoRocketDialog.show(activity);
        else if (AutoMax.running()) AutoMaxDialog.show(activity);
        else if (AutoGym.running()) AutoGymDialog.show(activity);
        else if (StampRally.running()) StampRallyDialog.show(activity);
        else if (OneShotAutomation.remoteFeedRunning()) showRemoteFeed(activity);
        else if (OneShotAutomation.overlayVisible()) showIncense(activity);  // a session, or the hold after one
        else if (Control.recorder.active()) WalkRecorderDialog.show(activity);
        else show(activity);
    }

    // A skipped incense step never starts a walk, so its result lives in the dailies controller.
    private static String incenseStatus() {
        if (OneShotAutomation.incenseRunning()) return OneShotAutomation.incenseStatus();
        if (EzDailies.running()) return EzDailies.status();
        String result = EzDailies.result(EzDailies.Step.INCENSE);
        return result.isEmpty() ? OneShotAutomation.incenseStatus() : result;
    }

    public static void showIncense(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView description = new TextView(ui);
        description.setText("Starts or resumes Daily Adventure Incense and walks at 10.5 km/h. "
            + "Finishes the last Route even if the incense ends first. "
            + "Follows your heading while looking for a Route, or for the whole walk if Routes are off.");
        body.addView(description);
        Button heading = IncenseHeadingPicker.button(activity, ui);
        CheckBox routes = IncenseHeadingPicker.routes(ui, heading);
        body.addView(routes);
        body.addView(heading);
        CheckBox birdAuto = new CheckBox(ui); birdAuto.setText("Auto-catch Galarian birds"); birdAuto.setChecked(Control.incenseBirdAuto());
        birdAuto.setOnCheckedChangeListener((button, on) -> Control.setIncenseBirdAuto(on)); body.addView(birdAuto);
        TextView birdHelp = new TextView(ui); birdHelp.setText("The walk pauses for Galarian birds and resumes when the map returns. Auto Throw uses the best standard ball, an Excellent curveball and a Golden Razz or Razz if available."); body.addView(birdHelp);
        TextView status = new TextView(ui); status.setText(incenseStatus()); body.addView(status);
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start session"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop session"); body.addView(stop);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("Daily Incense Session").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean standalone = EzDailies.standaloneIncenseRunning();
            boolean dailies = MultiAccount.running(MultiAccount.Kind.DAILIES) || (EzDailies.running() && !standalone);
            boolean running = dailies || standalone || OneShotAutomation.incenseRunning();
            IncenseHeadingPicker.refresh(routes, heading, !running);
            SettingsUi.enabled(birdAuto, !running);
            start.setEnabled(!running);
            stop.setEnabled(!dailies && (running || OneShotAutomation.idleBlocked()));
            status.setText(dailies ? "EZ Button Dailies is running." : incenseStatus());
        };
        Runnable refresh = new Runnable() { public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } } };
        start.setOnClickListener(v -> {
            // Starts the incense, or picks up the one running, and walks for the time it has left (EZ Dailies' step).
            try { EzDailies.startIncense(); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> {
            if (EzDailies.standaloneIncenseRunning()) EzDailies.stop();
            if (!EzDailies.running() && OneShotAutomation.idleBlocked()) OneShotAutomation.stopIncense();
            update.run();
        });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog);
            Theme.card(dialog);
            handler.post(refresh);
        });
        dialog.show();
    }

    /** Remote Gym Feeding: one batch across currently defended gyms, using surplus berries. */
    public static void showRemoteFeed(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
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
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start feed"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop feed"); body.addView(stop);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("Remote Gym Feeding").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean running = OneShotAutomation.remoteFeedRunning();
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
            Theme.style(body); Theme.chrome(dialog);
            Theme.card(dialog);
            handler.post(refresh);
        });
        dialog.show();
    }

    private static EditText numberField(Context ui, String initial) {
        EditText field = new EditText(ui); field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER); field.setText(initial); return field;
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
