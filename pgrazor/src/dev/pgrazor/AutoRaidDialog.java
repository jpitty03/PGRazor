package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * "Auto-Raid" settings dialog in the Automation section. Edits a detached {@link AutoRaidPreferences}
 * draft seeded from the coordinator-owned {@code AutoRaid} controller: every change is validated and
 * persisted through {@link AutoRaid#configure}, and Start hands the draft to {@link AutoRaid#start},
 * which freezes it for the session. Chrome follows {@link Theme}; polling and the dialog stay scoped
 * through {@link DialogLifecycle}, refreshing the visible status once a second. While a session runs the
 * configuration controls are disabled so the running settings cannot change underneath it.
 */
public final class AutoRaidDialog {
    private AutoRaidDialog() {}

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);

        // The draft is this dialog's own working copy; the controller keeps the authoritative one.
        final AutoRaidPreferences draft = AutoRaid.preferences();
        final org.json.JSONObject[] names = {null};

        TextView description = new TextView(ui);
        description.setText("Finds the nearest matching raid the game has loaded, travels there, waits for enough players, "
            + "then battles using your raid auto-attack settings and catches the boss. Stops at the raid limit (or when every boss limit is met), after a shiny "
            + "or 100% IV boss is caught if selected, or after two consecutive losses. Stop ends the session after its current raid.");
        body.addView(description);

        TextView status = new TextView(ui); body.addView(status);
        final TextView caught = button(body, "");

        final TextView tiers = button(body, "");
        final TextView bosses = button(body, "");
        final TextView bossLimits = button(body, "");
        final TextView maxRaids = button(body, "");
        final TextView minPlayers = button(body, "");
        final TextView waitSeconds = button(body, "");
        final TextView travel = button(body, "");
        final TextView distance = button(body, "");

        final CheckBox stopShiny = new CheckBox(ui);
        stopShiny.setText("Stop after catching a shiny (it still counts toward the maximum)"); body.addView(stopShiny);
        final CheckBox stopHundo = new CheckBox(ui);
        stopHundo.setText("Stop after catching a 100% IV boss (it still counts toward the maximum)"); body.addView(stopHundo);
        final CheckBox freePass = new CheckBox(ui);
        freePass.setText("Use the free daily raid pass"); body.addView(freePass);
        final CheckBox premiumPass = new CheckBox(ui);
        premiumPass.setText("Use Premium Battle passes"); body.addView(premiumPass);
        TextView passNote = new TextView(ui);
        passNote.setText("Uses an allowed free pass before a Premium Battle Pass. Remote Raid Passes are never used.");
        body.addView(passNote);

        final CheckBox razzBerry = new CheckBox(ui);
        razzBerry.setText("Use a Razz Berry on bonus catches"); body.addView(razzBerry);
        final CheckBox goldenRazzBerry = new CheckBox(ui);
        goldenRazzBerry.setText("Use a Golden Razz Berry on bonus catches"); body.addView(goldenRazzBerry);
        TextView berryNote = new TextView(ui);
        berryNote.setText("Golden Razz takes priority and falls back to Razz when unavailable. Leave both unchecked to use no berries. "
            + "Auto-Raid uses Excellent curveballs with Always Hit (never miss). Pokémon can still break out.");
        body.addView(berryNote);

        final MultiAccountUi multi = MultiAccountUi.add(activity, body, MultiAccount.Kind.RAID);
        final Button start = new Button(ui); start.setAllCaps(false); start.setText("Start"); body.addView(start);
        final Button proceed = new Button(ui); proceed.setAllCaps(false);
        proceed.setText("Finished manually · Continue run"); body.addView(proceed);
        final Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop"); body.addView(stop);

        final boolean[] refreshing = {false};
        final View[] config = {tiers, bosses, bossLimits, maxRaids, minPlayers, waitSeconds, travel, distance, stopShiny, stopHundo, freePass, premiumPass, razzBerry, goldenRazzBerry};
        final Runnable update = () -> {
            refreshing[0] = true;
            boolean running = AutoRaid.running() || multi.running();
            status.setText(multi.status(AutoRaid.status()));
            multi.refresh(running);
            caught.setText("Latest run: " + RaidCatches.summary(RaidCatches.list()));
            tiers.setText("Raid tiers: " + AutoRaidPreferences.tierSummary(draft.tierMask));
            bosses.setText("Raid bosses: " + bossSummary(draft.bosses, names[0]));
            int limited = AutoRaidPreferences.bossLimitMap(draft.bossLimits).size();
            bossLimits.setText("Per-boss limits: " + (limited == 0 ? "None" : limited + " set"));
            bossLimits.setVisibility(draft.bosses.isEmpty() ? View.GONE : View.VISIBLE);
            maxRaids.setText("Maximum raids: " + draft.maxRaids);
            minPlayers.setText("Minimum players in lobby: " + draft.minPlayers);
            waitSeconds.setText("Lobby wait: " + draft.waitSeconds + " s");
            travel.setText("Travel to raids: " + (draft.walk ? "Walk" : "Teleport"));
            distance.setText("Stay within: " + AutoRaidPreferences.distanceSummary(draft.maxDistanceKm));
            stopShiny.setChecked(draft.stopOnShiny);
            stopHundo.setChecked(draft.stopOnHundo);
            freePass.setChecked(draft.freePass);
            premiumPass.setChecked(draft.premiumPass);
            razzBerry.setChecked(draft.razzBerry);
            goldenRazzBerry.setChecked(draft.goldenRazzBerry);
            for (View v : config) SettingsUi.enabled(v, !running);
            start.setEnabled(!running);
            proceed.setVisibility(MultiAccount.raidPaused() ? View.VISIBLE : View.GONE);
            stop.setEnabled(running);
            refreshing[0] = false;
        };

        caught.setOnClickListener(v -> RaidCatchesDialog.show(activity, names[0]));
        tiers.setOnClickListener(v -> tierPicker(activity, draft, update));
        bosses.setOnClickListener(v -> bossInput(activity, draft, update));
        bossLimits.setOnClickListener(v -> bossLimitsInput(activity, draft, update, names[0]));
        maxRaids.setOnClickListener(v -> intInput(activity, draft, update, "Maximum completed raids ("
            + AutoRaidPreferences.MAX_RAIDS_MIN + "-" + AutoRaidPreferences.MAX_RAIDS_MAX + ")",
            AutoRaidPreferences.MAX_RAIDS_MIN, AutoRaidPreferences.MAX_RAIDS_MAX, draft.maxRaids, n -> draft.maxRaids = n));
        minPlayers.setOnClickListener(v -> intInput(activity, draft, update, "Minimum players in lobby ("
            + AutoRaidPreferences.MIN_PLAYERS_MIN + "-" + AutoRaidPreferences.MIN_PLAYERS_MAX + ")",
            AutoRaidPreferences.MIN_PLAYERS_MIN, AutoRaidPreferences.MIN_PLAYERS_MAX, draft.minPlayers, n -> draft.minPlayers = n));
        waitSeconds.setOnClickListener(v -> intInput(activity, draft, update, "Lobby wait in seconds ("
            + AutoRaidPreferences.WAIT_MIN + "-" + AutoRaidPreferences.WAIT_MAX + ")",
            AutoRaidPreferences.WAIT_MIN, AutoRaidPreferences.WAIT_MAX, draft.waitSeconds, n -> draft.waitSeconds = n));
        travel.setOnClickListener(v -> travelPicker(activity, draft, update));
        distance.setOnClickListener(v -> distancePicker(activity, draft, update));
        stopShiny.setOnCheckedChangeListener((v, on) -> { if (!refreshing[0]) { draft.stopOnShiny = on; apply(activity, draft, update); } });
        stopHundo.setOnCheckedChangeListener((v, on) -> { if (!refreshing[0]) { draft.stopOnHundo = on; apply(activity, draft, update); } });
        freePass.setOnCheckedChangeListener((v, on) -> { if (!refreshing[0]) { draft.freePass = on; apply(activity, draft, update); } });
        premiumPass.setOnCheckedChangeListener((v, on) -> { if (!refreshing[0]) { draft.premiumPass = on; apply(activity, draft, update); } });
        razzBerry.setOnCheckedChangeListener((v, on) -> { if (!refreshing[0]) { draft.razzBerry = on; apply(activity, draft, update); } });
        goldenRazzBerry.setOnCheckedChangeListener((v, on) -> { if (!refreshing[0]) { draft.goldenRazzBerry = on; apply(activity, draft, update); } });

        start.setOnClickListener(v -> {
            try { java.util.Properties settings = new java.util.Properties(); draft.write(settings); multi.start(settings, () -> AutoRaid.start(draft)); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        proceed.setOnClickListener(v -> {
            try { MultiAccount.continueAfterRaid(); }
            catch (IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { multi.stop(AutoRaid::stop); update.run(); });

        update.run();
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("Auto-Raid").setView(scroll)
            .setPositiveButton("Done", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable refresh = new Runnable() {
            public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } }
        };
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog);
            Theme.card(dialog);
            handler.post(refresh);
        });
        dialog.show();
        new Thread(() -> {
            org.json.JSONObject loaded = PokemonSpeciesDialog.readNames(activity);
            activity.runOnUiThread(() -> {
                if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
                names[0] = loaded;
                update.run();
            });
        }, "pgrazor-raid-names").start();
    }

    /** Persists the current draft through the controller, reporting any rejection without changing it. */
    private static void apply(Activity activity, AutoRaidPreferences draft, Runnable update) {
        try { AutoRaid.configure(draft); }
        catch (IllegalArgumentException | IllegalStateException refused) {
            java.util.Properties saved = new java.util.Properties();
            AutoRaid.preferences().write(saved); draft.read(saved);
            toast(activity, refused.getMessage());
        }
        update.run();
    }

    private interface IntSetter { void set(int value); }

    private static void intInput(Activity a, AutoRaidPreferences draft, Runnable update,
                                 String title, int min, int max, int current, IntSetter save) {
        Context ui = Theme.wrap(a);
        EditText edit = new EditText(ui); edit.setSingleLine(true); edit.setText(String.valueOf(current));
        edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        AlertDialog d = Theme.builder(ui).setTitle(title).setView(edit)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.style(edit); Theme.chrome(d);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w -> {
                try {
                    int n = Integer.parseInt(edit.getText().toString().trim());
                    if (n < min || n > max) throw new NumberFormatException();
                    save.set(n); apply(a, draft, update); d.dismiss();
                } catch (NumberFormatException e) { edit.setError("Enter a whole number from " + min + " to " + max + "."); }
            });
        });
        d.show();
    }

    private static void bossInput(Activity a, AutoRaidPreferences draft, Runnable update) {
        // Auto-Raid's picker: category browsing + bulk select, saving only the canonical boss Dex IDs.
        PokemonSpeciesDialog.showRaidLineup(a, "Raid bosses", "bosses", AutoRaidPreferences.MAX_BOSSES, draft.tierMask,
            () -> draft.bosses, value -> {
                draft.bosses = AutoRaidPreferences.normalizeBosses(value);
                draft.bossLimits = AutoRaidPreferences.normalizeBossLimits(draft.bossLimits, draft.bosses);
                apply(a, draft, update);
            }, null, "Any boss (no selection)");
    }

    /** One number per chosen boss; blank means that boss is only bound by the overall maximum. */
    private static void bossLimitsInput(Activity a, AutoRaidPreferences draft, Runnable update, org.json.JSONObject names) {
        if (draft.bosses.isEmpty()) return;
        Context ui = Theme.wrap(a);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, Theme.dp(ui, 8), pad, 0);
        TextView help = new TextView(ui);
        help.setText("Raids per boss. Blank = no limit.");
        body.addView(help);
        java.util.TreeMap<Integer, Integer> limits = AutoRaidPreferences.bossLimitMap(draft.bossLimits);
        java.util.List<Integer> ids = new java.util.ArrayList<>();
        java.util.List<EditText> edits = new java.util.ArrayList<>();
        for (String token : draft.bosses.split(",")) {
            int id = Integer.parseInt(token);
            LinearLayout row = new LinearLayout(ui); row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView label = new TextView(ui);
            String name = names == null ? "" : names.optString(token, "");
            label.setText(name.isEmpty() ? "#" + id : name);
            EditText edit = new EditText(ui); edit.setSingleLine(true); edit.setHint("No limit");
            edit.setInputType(InputType.TYPE_CLASS_NUMBER);
            Integer n = limits.get(id); if (n != null) edit.setText(String.valueOf(n));
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
            row.addView(edit, new LinearLayout.LayoutParams(Theme.dp(ui, 110), -2));
            body.addView(row);
            ids.add(id); edits.add(edit);
        }
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog d = Theme.builder(ui).setTitle("Per-boss limits").setView(scroll)
            .setPositiveButton("Save", null).setNeutralButton("Clear", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.style(body); Theme.chrome(d);
            Theme.card(d);
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(w -> { for (EditText e : edits) e.setText(""); });
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w -> {
                StringBuilder out = new StringBuilder();
                for (int i = 0; i < ids.size(); i++) {
                    String text = edits.get(i).getText().toString().trim();
                    if (text.isEmpty()) continue;
                    int n;
                    try { n = Integer.parseInt(text); } catch (NumberFormatException e) { n = 0; }
                    if (n < AutoRaidPreferences.MAX_RAIDS_MIN || n > AutoRaidPreferences.MAX_RAIDS_MAX) {
                        edits.get(i).setError(AutoRaidPreferences.MAX_RAIDS_MIN + "-" + AutoRaidPreferences.MAX_RAIDS_MAX);
                        return;
                    }
                    if (out.length() > 0) out.append(',');
                    out.append(ids.get(i)).append(':').append(n);
                }
                draft.bossLimits = out.toString(); apply(a, draft, update); d.dismiss();
            });
        });
        d.show();
    }

    private static String bossSummary(String bosses, org.json.JSONObject names) {
        if (bosses == null || bosses.isEmpty()) return "Any";
        String[] ids = bosses.split(",");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < Math.min(3, ids.length); i++) {
            if (i > 0) out.append(", ");
            String name = names == null ? "" : names.optString(ids[i], "");
            out.append(name.isEmpty() ? "#" + ids[i] : name);
        }
        if (ids.length > 3) out.append(" +").append(ids.length - 3).append(" more");
        return out.toString();
    }

    private static void tierPicker(Activity a, AutoRaidPreferences draft, Runnable update) {
        Context ui = Theme.wrap(a);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        TextView help = new TextView(ui);
        help.setText("Select the raid tiers to join. Select none to join any tier."); body.addView(help);
        final int[] mask = {draft.tierMask};
        for (int i = 0; i < AutoRaidPreferences.TIER_LABELS.length; i++) {
            final int bit = 1 << i;
            CheckBox row = new CheckBox(ui); row.setText(AutoRaidPreferences.TIER_LABELS[i]);
            row.setChecked((mask[0] & bit) != 0);
            row.setOnCheckedChangeListener((v, on) -> { if (on) mask[0] |= bit; else mask[0] &= ~bit; });
            body.addView(row);
        }
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog d = Theme.builder(ui).setTitle("Raid tiers").setView(scroll)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.style(body); Theme.chrome(d);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                draft.tierMask = mask[0]; apply(a, draft, update); d.dismiss();
            });
        });
        d.show();
    }

    private static void travelPicker(Activity a, AutoRaidPreferences draft, Runnable update) {
        Context ui = Theme.wrap(a);
        AlertDialog d = Theme.builder(ui).setTitle("Travel to raids")
            .setNegativeButton("Cancel", null).create();
        ChoiceList.attach(d, new String[]{
            "Teleport\nJump straight to the raid",
            "Walk\nMove there at walking speed"
        }, index -> { draft.walk = index == 1; apply(a, draft, update); });
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d);
            Theme.card(d);
        });
        d.show();
    }

    private static void distancePicker(Activity a, AutoRaidPreferences draft, Runnable update) {
        Context ui = Theme.wrap(a);
        AlertDialog d = Theme.builder(ui).setTitle("Stay within")
            .setNegativeButton("Cancel", null).create();
        final int[] choices = AutoRaidPreferences.DISTANCE_CHOICES_KM;
        String[] labels = new String[choices.length];
        for (int i = 0; i < choices.length; i++)
            labels[i] = choices[i] == 0 ? "No limit\nJoin the nearest raid wherever it is"
                : choices[i] + " km\nOnly raids within " + choices[i] + " km of where you press Start";
        ChoiceList.attach(d, labels, index -> { draft.maxDistanceKm = choices[index]; apply(a, draft, update); });
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d);
            Theme.card(d);
        });
        d.show();
    }

    private static TextView button(LinearLayout body, String text) {
        Button b = new Button(body.getContext()); b.setText(text); b.setAllCaps(false); body.addView(b); return b;
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null || message.isEmpty() ? "Could not update Auto-Raid." : message,
            Toast.LENGTH_SHORT).show();
    }
}
