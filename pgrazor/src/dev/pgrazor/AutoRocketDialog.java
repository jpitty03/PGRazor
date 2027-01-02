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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * "Auto Rocket" dialog in Automation. Edits a detached {@link AutoRocketPreferences} draft; every change
 * is saved through {@link AutoRocket#configure}, and Start freezes it for the session. Settings are
 * locked while a session runs.
 */
public final class AutoRocketDialog {
    private AutoRocketDialog() {}

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);

        final AutoRocketPreferences draft = AutoRocket.preferences();

        TextView description = new TextView(ui);
        description.setText("Goes to the nearest Team GO Rocket stop the game has loaded, battles, catches the shadow Pokémon "
            + "with its Premier Balls, then moves on to the next. Battles use the Rocket auto attack and shield, Smart battling "
            + "and Smart healing if they are on. Stops at the battle limit or after two losses in a row; Stop ends the session "
            + "after the current battle. With Pokémon to catch chosen, a grunt whose first Pokémon (the one you catch) is "
            + "not one of them is left as soon as the battle opens, without counting, and its stop is skipped. "
            + "The reward is checked again before a ball is thrown; one that is not on the list, or cannot be read, is not caught.");
        body.addView(description);

        TextView status = new TextView(ui); body.addView(status);

        final TextView targets = button(body, "");
        final TextView grunts = button(body, "");
        final TextView maxBattles = button(body, "");
        final TextView travel = button(body, "");
        final TextView spins = button(body, "");
        final TextView distance = button(body, "");
        final TextView catches = button(body, "");
        final TextView species = button(body, "");
        final org.json.JSONObject[] names = {null};
        TextView note = new TextView(ui);
        note.setText("Leaders need an equipped Rocket Radar. Giovanni is never battled automatically.");
        body.addView(note);

        final MultiAccountUi multi = MultiAccountUi.add(activity, body, MultiAccount.Kind.ROCKET);
        final Button start = new Button(ui); start.setAllCaps(false); start.setText("Start"); body.addView(start);
        final Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop"); body.addView(stop);

        final View[] config = {targets, grunts, maxBattles, travel, spins, distance, catches, species};
        final Runnable update = () -> {
            boolean running = AutoRocket.running() || multi.running();
            status.setText(multi.status(AutoRocket.status()));
            multi.refresh(running);
            targets.setText("Battle: " + AutoRocketPreferences.TARGET_LABELS[draft.targets]);
            grunts.setText("Grunts: " + AutoRocketPreferences.gruntSummary(draft.gruntTypes));
            maxBattles.setText("Maximum battles: " + draft.maxBattles);
            travel.setText("Travel to stops: " + (draft.walk ? "Walk" : "Teleport"));
            spins.setText("Skip spins at Rocket targets: " + (draft.skipTargetSpins ? "On" : "Off"));
            distance.setText("Stay within: " + AutoRocketPreferences.distanceSummary(draft.maxDistanceKm));
            catches.setText("Caught Pokémon: " + (draft.useTransferRules ? "Use my transfer rules" : "Keep all"));
            species.setText("Catch only: " + AutoMaxDialog.bossSummary(draft.species, names[0]));
            for (View v : config) SettingsUi.enabled(v, !running);
            start.setEnabled(!running);
            stop.setEnabled(running);
        };

        targets.setOnClickListener(v -> choose(activity, "Battle", new String[]{
            "Grunts only\nRegular grunts at invaded PokéStops",
            "Grunts and leaders\nAlso Arlo, Cliff and Sierra when a Rocket Radar is equipped"
        }, i -> { draft.targets = i; apply(activity, draft, update); }));
        grunts.setOnClickListener(v -> chooseGrunts(activity, draft, update));
        maxBattles.setOnClickListener(v -> intInput(activity, draft, update, "Maximum battles ("
            + AutoRocketPreferences.MAX_BATTLES_MIN + "-" + AutoRocketPreferences.MAX_BATTLES_MAX + ")",
            AutoRocketPreferences.MAX_BATTLES_MIN, AutoRocketPreferences.MAX_BATTLES_MAX, draft.maxBattles));
        travel.setOnClickListener(v -> choose(activity, "Travel to stops", new String[]{
            "Walk\nMove there at walking speed",
            "Teleport\nJump straight to the stop (waits for cooldown before battling)"
        }, i -> { draft.walk = i == 0; apply(activity, draft, update); }));
        spins.setOnClickListener(v -> { draft.skipTargetSpins = !draft.skipTargetSpins; apply(activity, draft, update); });
        distance.setOnClickListener(v -> {
            final int[] choices = AutoRocketPreferences.DISTANCE_CHOICES_KM;
            String[] labels = new String[choices.length];
            for (int i = 0; i < choices.length; i++)
                labels[i] = choices[i] == 0 ? "No limit\nGo to the nearest Rocket stop wherever it is"
                    : choices[i] + " km\nOnly stops within " + choices[i] + " km of where you press Start";
            choose(activity, "Stay within", labels, i -> { draft.maxDistanceKm = choices[i]; apply(activity, draft, update); });
        });
        catches.setOnClickListener(v -> choose(activity, "Caught Pokémon", new String[]{
            "Keep all\nEvery shadow Pokémon caught is kept",
            "Use my transfer rules\nEach catch goes through your Auto transfer rules (Auto transfer must be on). "
                + "With Keep shadow Pokémon on in those rules, shadows are always kept"
        }, i -> { draft.useTransferRules = i == 1; apply(activity, draft, update); }));

        species.setOnClickListener(v -> PokemonSpeciesDialog.showFilter(activity, "Pokémon to catch", "Pokémon",
            AutoRocketPreferences.MAX_SPECIES, () -> draft.species, value -> {
                draft.species = AutoRocketPreferences.normalizeSpecies(value);
                apply(activity, draft, update);
            }, null, "Any (no selection)", null));

        start.setOnClickListener(v -> {
            try { java.util.Properties settings = new java.util.Properties(); draft.write(settings); multi.start(settings, () -> AutoRocket.start(draft)); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { multi.stop(AutoRocket::stop); update.run(); });

        update.run();
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("Auto Rocket").setView(scroll)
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
        }, "pgrazor-rocket-names").start();
    }

    /** Saves the draft through the controller, reverting it and reporting any rejection. */
    private static void apply(Activity activity, AutoRocketPreferences draft, Runnable update) {
        try { AutoRocket.configure(draft); }
        catch (IllegalArgumentException | IllegalStateException refused) {
            java.util.Properties saved = new java.util.Properties();
            AutoRocket.preferences().write(saved); draft.read(saved);
            toast(activity, refused.getMessage());
        }
        update.run();
    }

    private interface Chosen { void pick(int index); }

    private static void choose(Activity a, String title, String[] labels, Chosen chosen) {
        Context ui = Theme.wrap(a);
        AlertDialog d = Theme.builder(ui).setTitle(title).setNegativeButton("Cancel", null).create();
        ChoiceList.attach(d, labels, chosen::pick);
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d);
            Theme.card(d);
        });
        d.show();
    }

    /** Ticks for each grunt type; at least one must stay ticked. */
    private static void chooseGrunts(Activity a, AutoRocketPreferences draft, Runnable update) {
        Context ui = Theme.wrap(a);
        LinearLayout list = new LinearLayout(ui); list.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); list.setPadding(pad, Theme.dp(ui, 4), pad, 0);
        // Typed grunts only; none picked (or all picked) battles every grunt, untyped ones included.
        final boolean all = (draft.gruntTypes & AutoRocketPreferences.GRUNTS_ALL) == AutoRocketPreferences.GRUNTS_ALL;
        final boolean[] ticks = new boolean[19];
        final LinearLayout[] tiles = new LinearLayout[19];
        TextView note = new TextView(ui); note.setTextSize(13); note.setTextColor(Theme.muted());
        note.setPadding(0, 0, 0, Theme.dp(ui, 8));
        final Runnable refresh = () -> {
            int picked = 0;
            for (int t = 1; t <= 18; t++) { styleTile(ui, tiles[t], ticks[t]); if (ticks[t]) picked++; }
            note.setText(picked == 0 ? "None picked: battles every grunt" : picked + " picked");
        };
        list.addView(note);
        LinearLayout row = null;
        for (int t = 1; t <= 18; t++) {
            if ((t - 1) % 3 == 0) {
                row = new LinearLayout(ui); row.setOrientation(LinearLayout.HORIZONTAL);
                list.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            final int type = t;
            ticks[t] = !all && (draft.gruntTypes >> t & 1) != 0;
            LinearLayout tile = typeTile(ui, t);
            tile.setOnClickListener(v -> { ticks[type] = !ticks[type]; refresh.run(); });
            tiles[t] = tile;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            int gap = Theme.dp(ui, 4); lp.setMargins(gap, gap, gap, gap);
            row.addView(tile, lp);
        }
        refresh.run();
        ScrollView scroll = new ScrollView(ui); scroll.addView(list);
        AlertDialog d = Theme.builder(ui).setTitle("Grunts (none = all)").setView(scroll)
            .setPositiveButton("Save", null).setNeutralButton("Clear", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d);
            Theme.card(d);
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(w -> { java.util.Arrays.fill(ticks, false); refresh.run(); });
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w -> {
                draft.gruntTypes = AutoRocketPreferences.gruntMask(ticks); apply(a, draft, update); d.dismiss();
            });
        });
        d.show();
    }

    /** A grunt-type tile: the game's type icon above its name. */
    private static LinearLayout typeTile(Context ui, int type) {
        LinearLayout tile = new LinearLayout(ui); tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        int p = Theme.dp(ui, 8); tile.setPadding(p, p, p, p);
        tile.setClickable(true); tile.setFocusable(true);
        tile.setContentDescription(PokemonTypes.name(type) + " grunts");
        android.widget.ImageView icon = new android.widget.ImageView(ui);
        try (java.io.InputStream in = PgAssets.open(ui, "pgrazor/map-icons/type-" + type + ".png")) {
            icon.setImageBitmap(android.graphics.BitmapFactory.decodeStream(in));
        } catch (Exception missing) {
            android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
            dot.setShape(android.graphics.drawable.GradientDrawable.OVAL); dot.setColor(PokemonTypes.color(type));
            icon.setImageDrawable(dot);
        }
        int size = Theme.dp(ui, 40);
        tile.addView(icon, new LinearLayout.LayoutParams(size, size));
        TextView name = new TextView(ui); name.setText(PokemonTypes.name(type)); name.setTextSize(13);
        name.setGravity(android.view.Gravity.CENTER); name.setSingleLine(true);
        name.setPadding(0, Theme.dp(ui, 4), 0, 0);
        tile.addView(name, new LinearLayout.LayoutParams(-1, -2));
        return tile;
    }

    /** Picked: accent outline, tinted fill, full colour. Not picked: faint outline, dimmed. */
    private static void styleTile(Context ui, LinearLayout tile, boolean picked) {
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(Theme.dp(ui, 12));
        int accent = Theme.accent();
        if (picked) { bg.setColor((accent & 0x00ffffff) | 0x26000000); bg.setStroke(Theme.dp(ui, 2), accent); }
        else { bg.setColor(0x00000000); bg.setStroke(Theme.dp(ui, 1), (Theme.muted() & 0x00ffffff) | 0x40000000); }
        tile.setBackground(bg);
        tile.getChildAt(0).setAlpha(picked ? 1f : 0.45f);
        TextView name = (TextView) tile.getChildAt(1);
        name.setTextColor(picked ? Theme.ink() : Theme.muted());
        name.setTypeface(null, picked ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        tile.setSelected(picked);
    }

    private static void intInput(Activity a, AutoRocketPreferences draft, Runnable update, String title, int min, int max, int current) {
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
                    draft.maxBattles = n; apply(a, draft, update); d.dismiss();
                } catch (NumberFormatException e) { edit.setError("Enter a whole number from " + min + " to " + max + "."); }
            });
        });
        d.show();
    }

    private static TextView button(LinearLayout body, String text) {
        Button b = new Button(body.getContext()); b.setText(text); b.setAllCaps(false); body.addView(b); return b;
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null || message.isEmpty() ? "Could not update Auto Rocket." : message,
            Toast.LENGTH_SHORT).show();
    }
}
