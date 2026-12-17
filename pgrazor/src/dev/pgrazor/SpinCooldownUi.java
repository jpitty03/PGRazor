package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Autopilot settings section for rolling 24-hour PokéStop spin limit management and cooldown-period
 * activity switching. Built into its own card alongside Autopilot / Auto off triggers.
 */
public final class SpinCooldownUi {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService GPX_LIST_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pgrazor-spin-ui-gpx");
        t.setDaemon(true);
        return t;
    });

    private SpinCooldownUi() {}

    @FunctionalInterface
    private interface PrefEdit { void apply(SpinCooldownPreferences p); }

    @FunctionalInterface
    private interface IntSetter { void set(SpinCooldownPreferences p, int value); }

    public static AlertDialog show(Activity activity) {
        return show(activity, null);
    }

    public static AlertDialog show(Activity activity, Runnable onChanged) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16);
        body.setPadding(pad, pad, pad, pad);

        final Runnable update = populate(activity, body);
        ScrollView scroll = new ScrollView(ui);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui)
            .setTitle("PokéStop Spin Manager")
            .setView(scroll)
            .setPositiveButton("Done", null)
            .create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable tick = new Runnable() {
            public void run() {
                if (dialog.isShowing()) {
                    update.run();
                    handler.postDelayed(this, 1000L);
                }
            }
        };
        DialogLifecycle.bind(activity, dialog, () -> {
            handler.removeCallbacks(tick);
            if (onChanged != null) onChanged.run();
        });
        dialog.setOnShowListener(d -> {
            Theme.style(body);
            Theme.chrome(dialog);
            Theme.card(dialog);
            handler.post(tick);
        });
        dialog.show();
        return dialog;
    }

    public static Runnable populate(Activity activity, LinearLayout body) {
        Context ui = body.getContext();
        LinearLayout root = new LinearLayout(ui);
        root.setOrientation(LinearLayout.VERTICAL);
        body.addView(root);

        TextView liveSummary = captionText(ui, root, "");

        CheckBox enableBox = new CheckBox(ui);
        enableBox.setText("Enable 24h PokéStop spin limit & cooldown");
        root.addView(enableBox);

        CheckBox overlayBox = new CheckBox(ui);
        overlayBox.setText("Show 24h PokéStop count on screen");
        root.addView(overlayBox);

        captionText(ui, root, "Tracks actual PokéStop spins in a rolling 24-hour window from your log. When Autopilot hits the spin limit, spinning pauses until the roll-forward batch clears (e.g., 1,150 limit with 100 roll-forward resumes at 1,050) and any minimum wait expires.");

        LinearLayout options = new LinearLayout(ui);
        options.setOrientation(LinearLayout.VERTICAL);
        root.addView(options);

        Button limitBtn = actionButton(options, "");
        Button rotationBtn = actionButton(options, "");
        Button minWaitBtn = actionButton(options, "");

        captionText(ui, options, "Example: with limit 1,150 and roll-forward 100, spinning pauses at 1,150 until the oldest 100 spins clear (~1,050 in 24h), then spins 100 more and repeats. Set Minimum wait (e.g., 60 or 120 min) to guarantee at least that much downtime.");

        CheckBox catchBox = new CheckBox(ui);
        catchBox.setText("Continue catching Pokémon during cooldown");
        options.addView(catchBox);

        CheckBox manualSpinBox = new CheckBox(ui);
        manualSpinBox.setText("Pause Quick spin & Area spin during cooldown");
        options.addView(manualSpinBox);

        captionText(ui, options, "Cooldown actions (multi-select; any active raid, Max Battle, or Rocket battle finishes completely before PokéStop spinning resumes):");

        final Runnable[] refreshHolder = new Runnable[1];

        CheckBox walkBox = new CheckBox(ui);
        walkBox.setText("Auto-walk as usual");
        options.addView(walkBox);

        Button walkRouteBtn = actionButton(options, "");
        walkRouteBtn.setOnClickListener(v -> showWalkModeDialog(activity, () -> {
            if (refreshHolder[0] != null) refreshHolder[0].run();
        }));

        CheckBox powerSpotsBox = new CheckBox(ui);
        powerSpotsBox.setText("Collect Nearby Power Spots");
        options.addView(powerSpotsBox);

        CheckBox raidBox = new CheckBox(ui);
        Button raidSettingsBtn = actionRow(ui, options, "Auto-Raid", raidBox, "Configure", () -> AutoRaidDialog.show(activity));

        CheckBox maxBox = new CheckBox(ui);
        Button maxSettingsBtn = actionRow(ui, options, "Auto Max (Max Battles)", maxBox, "Configure", () -> AutoMaxDialog.show(activity));

        CheckBox rocketBox = new CheckBox(ui);
        Button rocketSettingsBtn = actionRow(ui, options, "Auto Team GO Rocket", rocketBox, "Configure", () -> AutoRocketDialog.show(activity));

        CheckBox gymBox = new CheckBox(ui);
        Button gymSettingsBtn = actionRow(ui, options, "Auto Gym (battle & deploy)", gymBox, "Configure", () -> AutoGymDialog.show(activity));

        CheckBox routesBox = new CheckBox(ui);
        routesBox.setText("Walk in-game Routes");
        options.addView(routesBox);

        captionText(ui, options, "If an Auto-walk route is already running before cooldown starts, \"Auto-walk as usual\" keeps it going unless a battle temporarily pauses it, then resumes it afterward.");

        final long[] lastSummaryAt = {0L};
        final long[] lastSummaryVer = {-1L};
        final String[] lastSummaryKey = {""};
        final String[] lastSummaryText = {""};

        Runnable refresh = () -> {
            SpinCooldownPreferences p = SpinCooldownController.preferences();
            long nowMono = SystemClock.elapsedRealtime();
            long ver = SessionStats.version();
            String key = p.key() + "|" + SpinCooldownController.isCoolingDown() + "|" + SpinCooldownController.shortRemaining() + "|" + Control.spinOverlay() + "|" + Control.spinCounter();
            if (!key.equals(lastSummaryKey[0]) || ver != lastSummaryVer[0] || nowMono - lastSummaryAt[0] >= 1000L || nowMono < lastSummaryAt[0]) {
                lastSummaryKey[0] = key;
                lastSummaryVer[0] = ver;
                lastSummaryAt[0] = nowMono;
                String summary = SpinCooldownController.settingsStatusSummary();
                if (!summary.equals(lastSummaryText[0])) {
                    lastSummaryText[0] = summary;
                    liveSummary.setText(summary);
                }
            }
            refreshView(liveSummary, enableBox, overlayBox, options, limitBtn, rotationBtn, minWaitBtn, catchBox, manualSpinBox,
                powerSpotsBox, raidBox, raidSettingsBtn, rocketBox, rocketSettingsBtn, maxBox, maxSettingsBtn,
                gymBox, gymSettingsBtn, routesBox, walkBox, walkRouteBtn);
        };
        refreshHolder[0] = refresh;

        enableBox.setOnCheckedChangeListener((v, on) -> {
            if (on != SpinCooldownController.preferences().enabled) {
                edit(p -> p.enabled = on);
                refresh.run();
            }
        });
        overlayBox.setOnCheckedChangeListener((v, on) -> {
            if (on && !Control.spinCounter()) Control.setSpinCounter(true);
            if (on != Control.spinOverlay()) {
                Control.setSpinOverlay(on);
                refresh.run();
            }
        });
        limitBtn.setOnClickListener(v -> promptInt(activity, "24-hour spin limit (1–" + SpinCooldownPreferences.MAX_LIMIT + ")",
            SpinCooldownController.preferences().limit,
            (p, val) -> {
                p.limit = val;
                if (p.rotation > p.limit) p.rotation = p.limit;
            }, refresh));
        rotationBtn.setOnClickListener(v -> {
            int maxRot = SpinCooldownController.preferences().limit;
            promptInt(activity, "Roll-forward PokéStops (0–" + maxRot + "; 0 = timer only)",
                SpinCooldownController.preferences().rotation,
                (p, val) -> p.rotation = val, refresh);
        });
        minWaitBtn.setOnClickListener(v -> promptInt(activity, "Minimum cooldown wait in minutes (0–1440)",
            SpinCooldownController.preferences().minWaitMinutes,
            (p, val) -> p.minWaitMinutes = val, refresh));

        catchBox.setOnCheckedChangeListener((v, on) -> { if (on != SpinCooldownController.preferences().catchPokemon) { edit(p -> p.catchPokemon = on); refresh.run(); } });
        manualSpinBox.setOnCheckedChangeListener((v, on) -> { if (on != SpinCooldownController.preferences().blockManualSpin) { edit(p -> p.blockManualSpin = on); refresh.run(); } });
        powerSpotsBox.setOnCheckedChangeListener((v, on) -> { if (on != SpinCooldownController.preferences().powerSpots) { edit(p -> p.powerSpots = on); refresh.run(); } });
        raidBox.setOnCheckedChangeListener((v, on) -> { if (on != SpinCooldownController.preferences().autoRaid) { edit(p -> p.autoRaid = on); refresh.run(); } });
        rocketBox.setOnCheckedChangeListener((v, on) -> { if (on != SpinCooldownController.preferences().autoRocket) { edit(p -> p.autoRocket = on); refresh.run(); } });
        maxBox.setOnCheckedChangeListener((v, on) -> { if (on != SpinCooldownController.preferences().autoMax) { edit(p -> p.autoMax = on); refresh.run(); } });
        gymBox.setOnCheckedChangeListener((v, on) -> { if (on != SpinCooldownController.preferences().autoGym) { edit(p -> p.autoGym = on); refresh.run(); } });
        routesBox.setOnCheckedChangeListener((v, on) -> { if (on != SpinCooldownController.preferences().gameRoutes) { edit(p -> p.gameRoutes = on); refresh.run(); } });
        walkBox.setOnCheckedChangeListener((v, on) -> { if (on != SpinCooldownController.preferences().autoWalk) { edit(p -> p.autoWalk = on); refresh.run(); } });

        refresh.run();
        return refresh;
    }

    private static void refreshView(
            TextView liveSummary,
            CheckBox enableBox,
            CheckBox overlayBox,
            LinearLayout options,
            Button limitBtn,
            Button rotationBtn,
            Button minWaitBtn,
            CheckBox catchBox,
            CheckBox manualSpinBox,
            CheckBox powerSpotsBox,
            CheckBox raidBox, Button raidSettingsBtn,
            CheckBox rocketBox, Button rocketSettingsBtn,
            CheckBox maxBox, Button maxSettingsBtn,
            CheckBox gymBox, Button gymSettingsBtn,
            CheckBox routesBox,
            CheckBox walkBox, Button walkRouteBtn) {
        SpinCooldownPreferences p = SpinCooldownController.preferences();
        enableBox.setChecked(p.enabled);
        overlayBox.setChecked(Control.spinCounter() && Control.spinOverlay());
        options.setVisibility(p.enabled ? View.VISIBLE : View.GONE);
        setTextIfChanged(limitBtn, String.format(Locale.US, "24h PokéStop limit: %,d", p.limit));
        setTextIfChanged(rotationBtn, p.rotation == 0
            ? "Roll-forward PokéStops: 0 (use minimum wait only)"
            : String.format(Locale.US, "Roll-forward PokéStops: %,d (resume at %,d)", p.rotation, p.resumeTarget()));
        setTextIfChanged(minWaitBtn, p.minWaitMinutes == 0
            ? "Minimum cooldown wait: Auto (from earliest spins)"
            : formatWaitButton(p.minWaitMinutes));
        catchBox.setChecked(p.catchPokemon);
        manualSpinBox.setChecked(p.blockManualSpin);
        powerSpotsBox.setChecked(p.powerSpots);
        raidBox.setChecked(p.autoRaid);
        rocketBox.setChecked(p.autoRocket);
        maxBox.setChecked(p.autoMax);
        gymBox.setChecked(p.autoGym);
        routesBox.setChecked(p.gameRoutes);
        walkBox.setChecked(p.autoWalk);
        SettingsUi.enabled(raidSettingsBtn, p.enabled);
        SettingsUi.enabled(rocketSettingsBtn, p.enabled);
        SettingsUi.enabled(maxSettingsBtn, p.enabled);
        SettingsUi.enabled(gymSettingsBtn, p.enabled);
        SettingsUi.enabled(walkRouteBtn, p.enabled && p.autoWalk);
        String walkLabel = p.autoWalkMode == SpinCooldownPreferences.WALK_GPX && !p.autoWalkRouteId.isEmpty()
            ? "Auto-walk route: GPX — " + (p.autoWalkRouteName.isEmpty() ? "Saved route" : p.autoWalkRouteName)
            : "Auto-walk route: Nearby POIs (loop)";
        setTextIfChanged(walkRouteBtn, walkLabel);
    }

    private static String formatWaitButton(int minutes) {
        int h = minutes / 60, m = minutes % 60;
        String dur = h > 0 && m > 0 ? h + "h " + m + "m" : h > 0 ? h + "h" : m + "m";
        return "Minimum cooldown wait: " + minutes + " min (" + dur + ")";
    }

    private static TextView captionText(Context ui, LinearLayout parent, String text) {
        TextView view = new TextView(ui);
        view.setText(text);
        view.setTextSize(Theme.TYPE_META);
        int h = Theme.dp(ui, 8);
        view.setPadding(h, Theme.dp(ui, 6), h, h);
        parent.addView(view);
        return view;
    }

    private static Button actionButton(LinearLayout parent, String text) {
        Button b = new Button(parent.getContext());
        b.setText(text);
        b.setAllCaps(false);
        parent.addView(b);
        return b;
    }

    private static Button actionRow(Context ui, LinearLayout parent, String label, CheckBox box, String btnLabel, Runnable action) {
        LinearLayout row = new LinearLayout(ui);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        box.setText(label);
        row.addView(box, new LinearLayout.LayoutParams(0, -2, 1f));
        Button b = new Button(ui);
        b.setText(btnLabel);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        row.addView(b, new LinearLayout.LayoutParams(-2, -2));
        parent.addView(row);
        return b;
    }

    private static void promptInt(Activity a, String title, int initial, IntSetter setter, Runnable onSaved) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        Context ui = Theme.wrap(a);
        EditText edit = new EditText(ui);
        edit.setSingleLine(true);
        edit.setText(String.valueOf(initial));
        edit.setSelectAllOnFocus(true);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        AlertDialog d = new AlertDialog.Builder(ui)
            .setTitle(title)
            .setView(edit)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> {
            Theme.style(edit);
            Theme.chrome(d);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w -> {
                int parsed;
                try {
                    parsed = Integer.parseInt(edit.getText().toString().trim());
                } catch (NumberFormatException ignored) {
                    edit.setError("Enter a whole number.");
                    return;
                }
                SpinCooldownPreferences copy = SpinCooldownController.preferences();
                setter.set(copy, parsed);
                try {
                    SpinCooldownController.configure(copy);
                } catch (IllegalArgumentException ex) {
                    edit.setError(ex.getMessage());
                    return;
                }
                if (onSaved != null) onSaved.run();
                d.dismiss();
            });
        });
        d.show();
    }

    private static void showWalkModeDialog(Activity a, Runnable onSaved) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        String[] items = { "Nearby POIs (nearest 50, looping)", "Choose a saved GPX route…" };
        AlertDialog d = ChoiceList.attach(
            new AlertDialog.Builder(Theme.wrap(a))
                .setTitle("Cooldown Auto-walk route")
                .setNegativeButton("Cancel", null)
                .create(),
            items,
            which -> {
                if (which == 0) {
                    edit(p -> { p.autoWalkMode = SpinCooldownPreferences.WALK_NEARBY; });
                    if (onSaved != null) onSaved.run();
                } else {
                    pickSavedGpxRoute(a, onSaved);
                }
            });
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> Theme.chrome(d));
        d.show();
    }

    private static void pickSavedGpxRoute(Activity a, Runnable onSaved) {
        GPX_LIST_IO.execute(() -> {
            List<GpxStore.Entry> entries;
            String error = null;
            try {
                entries = new GpxStore(a).list();
            } catch (Exception e) {
                entries = null;
                error = e.getMessage();
            }
            final List<GpxStore.Entry> result = entries;
            final String err = error;
            MAIN.post(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (err != null) {
                    Toast.makeText(a, "Could not list saved routes: " + err, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (result == null || result.isEmpty()) {
                    Toast.makeText(a, "No saved GPX routes yet — save one from Auto-walk > GPX first.", Toast.LENGTH_LONG).show();
                    return;
                }
                String[] labels = new String[result.size()];
                for (int i = 0; i < result.size(); i++) {
                    GpxStore.Entry e = result.get(i);
                    labels[i] = e.name + " (" + e.count + (e.count == 1 ? " stop)" : " stops)");
                }
                AlertDialog picker = ChoiceList.attach(
                    new AlertDialog.Builder(Theme.wrap(a))
                        .setTitle("Saved GPX route for cooldown")
                        .setNegativeButton("Cancel", null)
                        .create(),
                    labels,
                    which -> {
                        GpxStore.Entry chosen = result.get(which);
                        edit(p -> {
                            p.autoWalkMode = SpinCooldownPreferences.WALK_GPX;
                            p.autoWalkRouteId = chosen.id;
                            p.autoWalkRouteName = SpinCooldownPreferences.sanitizeRouteName(chosen.name);
                        });
                        if (onSaved != null) onSaved.run();
                    });
                DialogLifecycle.bind(a, picker, null);
                picker.setOnShowListener(x -> Theme.chrome(picker));
                picker.show();
            });
        });
    }

    private static void edit(PrefEdit mutator) {
        SpinCooldownPreferences copy = SpinCooldownController.preferences();
        mutator.apply(copy);
        try { SpinCooldownController.configure(copy); }
        catch (IllegalArgumentException ignored) {}
    }

    private static void setTextIfChanged(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }
}
