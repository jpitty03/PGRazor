package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import org.json.JSONObject;

/** "Pokédex Hunter": the species that are missing in the Pokédex, by region, and Shiny Sniper sent after them. */
public final class HunterDialog {
    private HunterDialog() {}
    /** For this session. Raid Pokémon almost never spawn, so they start off. */
    private static final EnumSet<MedalPlan.Way> ways = EnumSet.of(MedalPlan.Way.WILD, MedalPlan.Way.EVOLVE);

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView status = new TextView(ui); body.addView(status);
        Button start = action(body, "Start"), stop = action(body, "Stop"), again = action(body, "Read again");
        TextView what = new TextView(ui); what.setText("Hunt these"); what.setTypeface(Theme.medium(), android.graphics.Typeface.BOLD); body.addView(what);
        MedalPlan.Way[] all = MedalPlan.Way.values(); CheckBox[] boxes = new CheckBox[all.length];
        for (int i = 0; i < all.length; i++) {
            MedalPlan.Way way = all[i];
            CheckBox box = boxes[i] = new CheckBox(ui); box.setText(way.label); box.setChecked(ways.contains(way)); body.addView(box);
            box.setOnCheckedChangeListener((v, on) -> { if (on) ways.add(way); else ways.remove(way); });
        }
        TextView where = new TextView(ui); where.setText("Pokédex by region"); where.setTypeface(Theme.medium(), android.graphics.Typeface.BOLD); body.addView(where);
        Button[] regions = new Button[MedalPlan.REGIONS.length];
        for (int i = 0; i < regions.length; i++) {
            int region = i; Button row = regions[i] = new SettingsUi.RowButton(ui, null); row.setText(MedalPlan.REGIONS[i]); body.addView(row);
            row.setOnClickListener(v -> { MedalPlan plan = TrainerProgress.plan(); if (plan != null) missing(activity, plan, region); });
        }
        TextView help = new TextView(ui); body.addView(help);
        help.setText("Constant teleporting and remote catching raise the risk of an account warning or ban. Use an alt account, not your main. "
            + "The hunter is Shiny Sniper with another goal: it goes to spawns of missing species from the feeds and catches them, shiny or not, with any IV. "
            + "It uses the feeds, the distance and the pace that you set in Shiny Sniper, and it needs the same Discord sign-in and Live map sharing. A species leaves the list after its catch. "
            + "The list can include species that are not in the game yet.");
        start.setOnClickListener(v -> {
            MedalPlan plan = TrainerProgress.plan(); if (plan == null) return;
            List<Integer> ids = new ArrayList<>(); for (MedalPlan.Way way : ways) ids.addAll(plan.missing(way));
            if (ids.isEmpty()) Toast.makeText(activity, "Nothing to hunt. Choose at least one group with missing species.", Toast.LENGTH_LONG).show();
            else ShundoSniper.hunt(activity, ids);
        });
        stop.setOnClickListener(v -> ShundoSniper.setEnabled(activity, false));
        again.setOnClickListener(v -> TrainerProgress.read());

        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Pokédex Hunter").setView(scroll).setPositiveButton("Close", null).create();
        final MedalPlan[] listed = {null};
        Handler main = new Handler(Looper.getMainLooper());
        Runnable tick = new Runnable() { public void run() {
            if (!dialog.isShowing()) return;
            MedalPlan plan = TrainerProgress.plan(); boolean reading = TrainerProgress.reading(), hunting = ShundoSniper.hunting(); String problem = TrainerProgress.problem();
            String text = hunting ? ShundoSniper.statusText() : ShundoSniper.active() ? "Shiny Sniper is running. Stop it first."
                : reading ? "Reading your Pokédex…" : !problem.isEmpty() ? problem : plan == null ? "Tap Read again." : plan.caughtTotal() + " of " + plan.dex.length() + " species caught";
            if (!android.text.TextUtils.equals(status.getText(), text)) status.setText(text);
            start.setEnabled(plan != null && !reading && !ShundoSniper.active()); stop.setEnabled(hunting); again.setEnabled(!reading);
            for (CheckBox box : boxes) if (box.isEnabled() == hunting) SettingsUi.enabled(box, !hunting);
            if (plan != null && plan != listed[0]) {
                listed[0] = plan;
                for (int i = 0; i < all.length; i++) SettingsUi.setHint(boxes[i], plan.missing(all[i]).size() + " missing. " + all[i].hint);
                for (int i = 0; i < regions.length; i++) SettingsUi.setHint(regions[i], MedalPlan.caught(plan.dex, i) + " of " + MedalPlan.size(i) + " caught");
            }
            main.postDelayed(this, 300);
        } };
        DialogLifecycle.bind(activity, dialog, () -> main.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d -> {
            Theme.style(body); TaskForm.dress(body, "Pokédex Hunter", status, start, stop, again); Theme.chrome(dialog); Theme.card(dialog);
            if (!ShundoSniper.active()) TrainerProgress.read();
            tick.run();
        });
        dialog.show();
    }

    private static void missing(Activity activity, MedalPlan plan, int region) {
        JSONObject names = PokemonSpeciesDialog.readNames(activity);
        StringBuilder text = new StringBuilder();
        for (MedalPlan.Way way : MedalPlan.Way.values()) {
            StringBuilder line = new StringBuilder();
            for (int id : plan.missing(region)) if (MedalPlan.Way.of(id) == way) {
                String name = names == null ? "" : names.optString(String.valueOf(id));
                line.append(line.length() == 0 ? "" : ", ").append(name.isEmpty() ? "#" + id : name).append(plan.seen(id) ? " (seen)" : "");
            }
            if (line.length() > 0) text.append(text.length() == 0 ? "" : "\n\n").append(way.label).append(":\n").append(line);
        }
        AlertDialog d = new AlertDialog.Builder(Theme.wrap(activity)).setTitle("Missing in " + MedalPlan.REGIONS[region])
            .setMessage(text.length() == 0 ? "Nothing. This region is complete." : text).setNegativeButton("Close", null).create();
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
        d.show();
    }
    private static Button action(LinearLayout body, String label) { Button b = new Button(body.getContext()); b.setAllCaps(false); b.setText(label); body.addView(b); return b; }
}
