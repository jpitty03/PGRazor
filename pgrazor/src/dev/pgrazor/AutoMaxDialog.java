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
 * "Auto Max" dialog in Automation. Edits a detached {@link AutoMaxPreferences} draft; every change is
 * saved through {@link AutoMax#configure}, and Start freezes it for the session. Settings are locked
 * while a session runs.
 */
public final class AutoMaxDialog {
    private AutoMaxDialog() {}

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = MapTheme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);

        final AutoMaxPreferences draft = AutoMax.preferences();
        final org.json.JSONObject[] names = {null};

        TextView description = new TextView(ui);
        description.setText("Goes to the nearest Power Spot the game has loaded with a Max Battle you chose, joins its lobby, "
            + "readies up with the game's recommended party once enough trainers are in, battles with the Dynamax auto attacks "
            + "and catches the boss. Stops at the battle limit, when you run out of Max Particles, or after two losses in a row; "
            + "Stop ends the session after the current battle.");
        body.addView(description);

        TextView status = new TextView(ui); body.addView(status);

        final TextView tiers = button(body, "");
        final TextView bosses = button(body, "");
        final TextView maxBattles = button(body, "");
        final TextView minPlayers = button(body, "");
        final TextView travel = button(body, "");
        final TextView distance = button(body, "");
        final CheckBox station = new CheckBox(ui);
        station.setText("Add a Pokémon to the Power Spot after a win"); body.addView(station);
        TextView note = new TextView(ui);
        note.setText("When the game offers it after a win, the first eligible Pokémon from your battle party is added to the "
            + "Power Spot. The game keeps it there until the Power Spot's battle ends, so it is not in your party meanwhile. "
            + "4-star and harder battles usually need other trainers: raise Minimum trainers for those. Each battle uses the "
            + "game's Max Particles; the coin reward upgrade is never bought.");
        body.addView(note);

        final Button start = new Button(ui); start.setAllCaps(false); start.setText("Start"); body.addView(start);
        final Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop"); body.addView(stop);

        final boolean[] refreshing = {false};
        final View[] config = {tiers, bosses, maxBattles, minPlayers, travel, distance, station};
        final Runnable update = () -> {
            refreshing[0] = true;
            boolean running = AutoMax.running();
            status.setText(AutoMax.status());
            tiers.setText("Battles: " + AutoMaxPreferences.tierSummary(draft.tierMask));
            bosses.setText("Bosses: " + bossSummary(draft.bosses, names[0]));
            maxBattles.setText("Maximum battles: " + draft.maxBattles);
            minPlayers.setText("Minimum trainers (including you): " + draft.minPlayers);
            travel.setText("Travel to Power Spots: " + (draft.walk ? "Walk" : "Teleport"));
            distance.setText("Stay within: " + AutoMaxPreferences.distanceSummary(draft.maxDistanceKm));
            station.setChecked(draft.station);
            for (View v : config) SettingsUi.enabled(v, !running);
            start.setEnabled(!running);
            stop.setEnabled(running);
            refreshing[0] = false;
        };

        tiers.setOnClickListener(v -> tierPicker(activity, draft, update));
        bosses.setOnClickListener(v -> PokemonSpeciesDialog.showRaid(activity, "Max Battle bosses", "bosses",
            AutoRaidPreferences.MAX_BOSSES, () -> draft.bosses, value -> {
                draft.bosses = AutoRaidPreferences.normalizeBosses(value);
                apply(activity, draft, update);
            }, null, "Any boss (no selection)"));
        maxBattles.setOnClickListener(v -> intInput(activity, draft, update, "Maximum battles ("
            + AutoMaxPreferences.MAX_BATTLES_MIN + "-" + AutoMaxPreferences.MAX_BATTLES_MAX + ")",
            AutoMaxPreferences.MAX_BATTLES_MIN, AutoMaxPreferences.MAX_BATTLES_MAX, draft.maxBattles, n -> draft.maxBattles = n));
        minPlayers.setOnClickListener(v -> intInput(activity, draft, update, "Minimum trainers in the lobby, including you ("
            + AutoMaxPreferences.MIN_PLAYERS_MIN + "-" + AutoMaxPreferences.MIN_PLAYERS_MAX + ")",
            AutoMaxPreferences.MIN_PLAYERS_MIN, AutoMaxPreferences.MIN_PLAYERS_MAX, draft.minPlayers, n -> draft.minPlayers = n));
        travel.setOnClickListener(v -> choose(activity, "Travel to Power Spots", new String[]{
            "Walk\nMove there at walking speed",
            "Teleport\nJump straight to the Power Spot (waits for cooldown before battling)"
        }, i -> { draft.walk = i == 0; apply(activity, draft, update); }));
        distance.setOnClickListener(v -> {
            final int[] choices = AutoMaxPreferences.DISTANCE_CHOICES_KM;
            String[] labels = new String[choices.length];
            for (int i = 0; i < choices.length; i++)
                labels[i] = choices[i] == 0 ? "No limit\nGo to the nearest Power Spot wherever it is"
                    : choices[i] + " km\nOnly Power Spots within " + choices[i] + " km of where you press Start";
            choose(activity, "Stay within", labels, i -> { draft.maxDistanceKm = choices[i]; apply(activity, draft, update); });
        });
        station.setOnCheckedChangeListener((v, on) -> { if (!refreshing[0]) { draft.station = on; apply(activity, draft, update); } });

        start.setOnClickListener(v -> {
            try { AutoMax.start(draft); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { AutoMax.stop(); update.run(); });

        update.run();
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Auto Max").setView(scroll)
            .setPositiveButton("Done", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable refresh = new Runnable() {
            public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } }
        };
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            MapTheme.style(body); MapTheme.styleButtons(dialog);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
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
        }, "pgrazor-max-names").start();
    }

    /** Saves the draft through the controller, reverting it and reporting any rejection. */
    private static void apply(Activity activity, AutoMaxPreferences draft, Runnable update) {
        try { AutoMax.configure(draft); }
        catch (IllegalArgumentException | IllegalStateException refused) {
            java.util.Properties saved = new java.util.Properties();
            AutoMax.preferences().write(saved); draft.read(saved);
            toast(activity, refused.getMessage());
        }
        update.run();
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

    private static void tierPicker(Activity a, AutoMaxPreferences draft, Runnable update) {
        Context ui = MapTheme.wrap(a);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        TextView help = new TextView(ui);
        help.setText("Select the Max Battles to join. Gigantamax battles are 6-star and need a large group."); body.addView(help);
        final int[] mask = {draft.tierMask};
        for (int i = 0; i < AutoMaxPreferences.TIER_LABELS.length; i++) {
            final int bit = 1 << i;
            CheckBox row = new CheckBox(ui); row.setText(AutoMaxPreferences.TIER_LABELS[i]);
            row.setChecked((mask[0] & bit) != 0);
            row.setOnCheckedChangeListener((v, on) -> { if (on) mask[0] |= bit; else mask[0] &= ~bit; });
            body.addView(row);
        }
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog d = new AlertDialog.Builder(ui).setTitle("Max Battles").setView(scroll)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { MapTheme.style(body); MapTheme.styleButtons(d);
            d.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (mask[0] == 0) { toast(a, "Choose at least one kind of Max Battle."); return; }
                draft.tierMask = mask[0]; apply(a, draft, update); d.dismiss();
            });
        });
        d.show();
    }

    private interface Chosen { void pick(int index); }

    private static void choose(Activity a, String title, String[] labels, Chosen chosen) {
        Context ui = MapTheme.wrap(a);
        AlertDialog d = new AlertDialog.Builder(ui).setTitle(title).setNegativeButton("Cancel", null).create();
        ChoiceList.attach(d, labels, chosen::pick);
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { MapTheme.styleButtons(d);
            d.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
        });
        d.show();
    }

    private interface IntSetter { void set(int value); }

    private static void intInput(Activity a, AutoMaxPreferences draft, Runnable update, String title, int min, int max,
                                 int current, IntSetter save) {
        Context ui = MapTheme.wrap(a);
        EditText edit = new EditText(ui); edit.setSingleLine(true); edit.setText(String.valueOf(current));
        edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        AlertDialog d = new AlertDialog.Builder(ui).setTitle(title).setView(edit)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { MapTheme.style(edit); MapTheme.styleButtons(d);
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

    private static TextView button(LinearLayout body, String text) {
        Button b = new Button(body.getContext()); b.setText(text); b.setAllCaps(false); body.addView(b); return b;
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null || message.isEmpty() ? "Could not update Auto Max." : message,
            Toast.LENGTH_SHORT).show();
    }
}
