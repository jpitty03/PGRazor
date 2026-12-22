package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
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
import java.util.List;

/** "Storage clean-up" in Automation and Tools: what to keep, the spare Pokémon by species, and the tag to put on them. */
public final class CleanupDialog {
    private CleanupDialog() {}
    private static final int SHOWN = 150;
    private static final String SEARCH = "#" + CleanupPokemon.TAG;

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView status = new TextView(ui); body.addView(status);
        Button find = action(body, "Find"), start = action(body, "Add tag"), stop = action(body, "Stop");
        Button best = button(body), weak = button(body), pvp = button(body);
        Button undo = button(body), copy = button(body);
        copy.setText("Copy search text\n" + SEARCH);
        TextView heading = new TextView(ui); heading.setText("Spare Pokémon"); heading.setTypeface(Theme.medium(), android.graphics.Typeface.BOLD); body.addView(heading);
        LinearLayout list = new LinearLayout(ui); list.setOrientation(LinearLayout.VERTICAL); list.setTag(TaskForm.OWN); body.addView(list);
        TextView kept = new TextView(ui); body.addView(kept);
        TextView help = new TextView(ui); body.addView(help);
        help.setText("This transfers nothing. It puts the tag " + CleanupPokemon.TAG + " on the Pokémon, so you can look at them in storage and transfer them yourself. "
            + "These always stay: favorites, shiny, lucky, shadow, purified, event, Dynamax, Legendary, Mythical, XXS, XXL, tagged, renamed and powered-up Pokémon, and the one with the highest CP of each kind.");

        final Object[] listed = {null};
        Runnable update = () -> {
            boolean busy = CleanupPokemon.busy(), ready = CleanupPokemon.phase() == CleanupPokemon.Phase.READY;
            String text = CleanupPokemon.status(); put(status, text.isEmpty() ? "Find spare Pokémon with weak IVs." : text);
            put(best, "Keep the best: " + kinds(CleanupPokemon.keep())); put(weak, "IV at most: " + CleanupPokemon.maxIv() + "%"); put(pvp, "Keep PvP ranks: " + rank(CleanupPokemon.pvp()));
            for (View v : new View[]{best, weak, pvp, find}) if (v.isEnabled() == busy) SettingsUi.enabled(v, !busy);
            int n = ready ? CleanupPokemon.chosenIds().size() : 0;
            start.setEnabled(n > 0); stop.setEnabled(busy);
            int old = CleanupPokemon.taggedCount(activity);
            put(undo, "Take the tag off\n" + (old == 0 ? "No Pokémon tagged yet" : count(old)));
            if (undo.isEnabled() != (old > 0 && !busy)) SettingsUi.enabled(undo, old > 0 && !busy);
            List<CleanupPlan.Group> groups = CleanupPokemon.groups();
            if (groups != listed[0]) {
                listed[0] = groups; fill(ui, list, groups);
                heading.setVisibility(groups.isEmpty() ? View.GONE : View.VISIBLE); list.setVisibility(heading.getVisibility());
                put(kept, CleanupPokemon.keptLine()); kept.setVisibility(kept.length() == 0 ? View.GONE : View.VISIBLE);
            }
        };
        best.setOnClickListener(v -> pick(activity, "Keep the best", CleanupPlan.KEEP, CleanupDialog::kinds, n -> { CleanupPokemon.choose(n, CleanupPokemon.maxIv(), CleanupPokemon.pvp()); update.run(); }));
        weak.setOnClickListener(v -> pick(activity, "IV at most", CleanupPlan.MAX_IV, n -> n + "%", n -> { CleanupPokemon.choose(CleanupPokemon.keep(), n, CleanupPokemon.pvp()); update.run(); }));
        pvp.setOnClickListener(v -> pick(activity, "Keep PvP ranks", CleanupPlan.PVP, CleanupDialog::rank, n -> { CleanupPokemon.choose(CleanupPokemon.keep(), CleanupPokemon.maxIv(), n); update.run(); }));
        find.setOnClickListener(v -> { CleanupPokemon.find(activity); update.run(); });
        stop.setOnClickListener(v -> { CleanupPokemon.stop(); update.run(); });
        start.setOnClickListener(v -> confirm(activity, "Tag " + count(CleanupPokemon.chosenIds().size()) + "?",
            "They get the tag " + CleanupPokemon.TAG + ". Nothing is transferred, and you can take the tag off later.", "Tag", () -> { CleanupPokemon.start(activity); update.run(); }));
        undo.setOnClickListener(v -> confirm(activity, "Take the tag off?", count(CleanupPokemon.taggedCount(activity)) + " will lose the tag " + CleanupPokemon.TAG + ".", "Take off",
            () -> { CleanupPokemon.undo(activity); update.run(); }));
        copy.setOnClickListener(v -> {
            ((ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Storage search", SEARCH));
            Toast.makeText(activity, "Copied. Paste it in the storage search.", Toast.LENGTH_SHORT).show();
        });

        update.run();
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Storage clean-up").setView(scroll).setPositiveButton("Close", null).create();
        Handler main = new Handler(Looper.getMainLooper());
        Runnable tick = new Runnable() { public void run() { if (dialog.isShowing()) { update.run(); main.postDelayed(this, 500); } } };
        DialogLifecycle.bind(activity, dialog, () -> main.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d -> {
            Theme.style(body); TaskForm.dress(body, "Storage clean-up", status, find, start, stop); Theme.chrome(dialog); Theme.card(dialog);
            listed[0] = null; tick.run();
        });
        dialog.show();
    }

    private static void fill(Context ui, LinearLayout list, List<CleanupPlan.Group> groups) {
        list.removeAllViews();
        for (CleanupPlan.Group g : groups.subList(0, Math.min(SHOWN, groups.size()))) {
            CheckBox box = new CheckBox(ui); box.setText(g.name); box.setChecked(CleanupPokemon.chosen(g)); list.addView(box);
            box.setOnCheckedChangeListener((v, on) -> CleanupPokemon.choose(g, on));
        }
        if (groups.size() > SHOWN) {
            TextView more = new TextView(ui); more.setText("and " + (groups.size() - SHOWN) + " more kinds. They get the tag too."); list.addView(more);
        }
        Theme.style(list);
        for (int i = 0; i < list.getChildCount(); i++) if (list.getChildAt(i) instanceof CheckBox) {
            CheckBox box = (CheckBox) list.getChildAt(i);
            SettingRows.option(ui, box, "ball", Hue.KEEP, false); SettingsUi.setHint(box, groups.get(i).line());
        }
    }
    private static String kinds(int n) { return n + " of each kind"; }
    private static String rank(int n) { return n == 0 ? "Off" : "1 to " + n; }
    private static String count(int n) { return n + " Pokémon"; }

    private static void pick(Activity activity, String title, int[] values, java.util.function.IntFunction<String> label, java.util.function.IntConsumer pick) {
        String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) labels[i] = label.apply(values[i]);
        AlertDialog d = new AlertDialog.Builder(Theme.wrap(activity)).setTitle(title).setNegativeButton("Cancel", null).create();
        ChoiceList.attach(d, labels, i -> pick.accept(values[i]));
        shown(activity, d);
    }
    private static void confirm(Activity activity, String title, String message, String yes, Runnable action) {
        shown(activity, new AlertDialog.Builder(Theme.wrap(activity)).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel", null).setPositiveButton(yes, (x, w) -> action.run()).create());
    }
    private static void shown(Activity activity, AlertDialog d) {
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
        d.show();
    }
    private static Button button(LinearLayout body) { Button b = SettingsUi.button(body.getContext(), ""); b.setAllCaps(false); body.addView(b); return b; }
    private static Button action(LinearLayout body, String label) { Button b = new Button(body.getContext()); b.setAllCaps(false); b.setText(label); body.addView(b); return b; }
    private static void put(TextView v, String text) { if (!android.text.TextUtils.equals(v.getText(), text)) { if (v instanceof SettingsUi.RowButton) SettingsUi.setLabel(v, text); else v.setText(text); } }
}
