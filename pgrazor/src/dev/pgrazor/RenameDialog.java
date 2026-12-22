package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;

/** "Rename Pokémon" in Automation and Tools: template, which Pokémon, a preview of the names, Start, Stop and Undo. */
public final class RenameDialog {
    private RenameDialog() {}
    private static final int SHOWN = 200;
    private static final String SAMPLE = "Charizard";

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView status = new TextView(ui); body.addView(status);
        Button preview = action(body, "Preview"), start = action(body, "Start"), stop = action(body, "Stop");
        Button name = button(body, ""), which = button(body, "");
        EditText tag = new EditText(ui); tag.setSingleLine(true); tag.setHint("Tag name"); tag.setText(RenamePokemon.tag()); body.addView(tag);
        CheckBox keep = new CheckBox(ui); keep.setText("Keep names I gave"); keep.setChecked(RenamePokemon.keepOwn()); body.addView(keep);
        Button undo = button(body, "Put old names back");
        TextView heading = new TextView(ui); heading.setText("New names"); heading.setTypeface(Theme.medium(), android.graphics.Typeface.BOLD); body.addView(heading);
        TextView names = new TextView(ui); names.setTag(TaskForm.OWN); names.setTextIsSelectable(true); body.addView(names);
        TextView help = new TextView(ui); body.addView(help);
        help.setText("Names have at most 12 characters, so a long species name loses its last letters. One Pokémon is renamed about every 3 seconds. You can close this window; the game must stay open.");

        final Object[] listed = {null};
        Runnable update = () -> {
            RenamePokemon.Phase phase = RenamePokemon.phase(); boolean busy = RenamePokemon.busy();
            String text = RenamePokemon.status(); put(status, text.isEmpty() ? "Choose the names, then look at the preview." : text);
            put(name, "Name: " + RenamePokemon.template() + "\n" + sample(RenamePokemon.template()));
            put(which, "Pokémon: " + RenamePokemon.scope().label);
            tag.setVisibility(RenamePokemon.scope() == RenamePokemon.Scope.TAG ? View.VISIBLE : View.GONE);
            for (View v : new View[]{name, which, tag, keep, preview}) if (v.isEnabled() == busy) SettingsUi.enabled(v, !busy);
            start.setEnabled(phase == RenamePokemon.Phase.READY); stop.setEnabled(busy);
            int old = RenamePokemon.undoCount(activity);
            put(undo, "Put old names back\n" + (old == 0 ? "No Pokémon renamed yet" : old == 1 ? "1 Pokémon" : old + " Pokémon"));
            if (undo.isEnabled() != (old > 0 && !busy)) SettingsUi.enabled(undo, old > 0 && !busy);
            List<RenamePlan.Item> plan = RenamePokemon.plan();
            if (plan != listed[0]) { listed[0] = plan; put(names, lines(plan)); names.setVisibility(plan.isEmpty() ? View.GONE : View.VISIBLE); heading.setVisibility(names.getVisibility()); }
        };
        Runnable changed = () -> update.run();
        name.setOnClickListener(v -> pickTemplate(activity, changed));
        RenamePokemon.Scope[] scopes = RenamePokemon.Scope.values();
        String[] scopeLabels = new String[scopes.length];
        for (int i = 0; i < scopes.length; i++) scopeLabels[i] = scopes[i].label;
        which.setOnClickListener(v -> choose(activity, "Pokémon to rename", scopeLabels, i -> { set(null, scopes[i], null, null); update.run(); }));
        tag.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { set(null, null, s.toString().trim(), null); update.run(); }
            public void afterTextChanged(Editable s) {}
        });
        keep.setOnCheckedChangeListener((v, on) -> { set(null, null, null, on); update.run(); });
        preview.setOnClickListener(v -> { RenamePokemon.preview(activity); update.run(); });
        stop.setOnClickListener(v -> { RenamePokemon.stop(); update.run(); });
        start.setOnClickListener(v -> {
            int n = RenamePokemon.plan().size();
            confirm(activity, "Rename " + count(n) + "?", time(n) + " You can put the old names back later.", "Rename", () -> { RenamePokemon.start(activity); update.run(); });
        });
        undo.setOnClickListener(v -> {
            int n = RenamePokemon.undoCount(activity);
            confirm(activity, "Put back " + (n == 1 ? "1 old name?" : n + " old names?"), time(n) + " Pokémon you renamed by hand since then stay as they are.", "Put back", () -> { RenamePokemon.undo(activity); update.run(); });
        });

        update.run();
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Rename Pokémon").setView(scroll).setPositiveButton("Close", null).create();
        Handler main = new Handler(Looper.getMainLooper());
        Runnable tick = new Runnable() { public void run() { if (dialog.isShowing()) { update.run(); main.postDelayed(this, 500); } } };
        DialogLifecycle.bind(activity, dialog, () -> main.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d -> {
            Theme.style(body); TaskForm.dress(body, "Rename Pokémon", status, preview, start, stop); Theme.chrome(dialog); Theme.card(dialog);
            names.setTextColor(Theme.ink()); names.setTextSize(Theme.TYPE_BODY); names.setLineSpacing(0, 1.3f); names.setPadding(Theme.dp(ui, 12), 0, Theme.dp(ui, 12), Theme.dp(ui, 8));
            tick.run();
        });
        dialog.show();
    }

    private static void set(String template, RenamePokemon.Scope scope, String tag, Boolean keep) {
        RenamePokemon.choose(template != null ? template : RenamePokemon.template(), scope != null ? scope : RenamePokemon.scope(),
            tag != null ? tag : RenamePokemon.tag(), keep != null ? keep : RenamePokemon.keepOwn());
    }

    /** What a level 40, 15/14/13 Charizard, rank 27 and 5, would be called. */
    static String sample(String template) {
        if (RenamePlan.problem(template) != null) return "";
        PokemonDump.Entry e = new PokemonDump.Entry(6, SAMPLE, false, 0, 80, 15, 14, 13, "", "", "", "", new Object[PokemonDump.DETAIL_FIELDS.size()], java.util.Collections.emptyList());
        return RenamePlan.name(template, e, new int[]{27, 5});
    }
    private static void pickTemplate(Activity activity, Runnable changed) {
        String[] labels = new String[RenamePlan.TEMPLATES.length + 1];
        for (int i = 0; i < RenamePlan.TEMPLATES.length; i++) labels[i] = sample(RenamePlan.TEMPLATES[i]) + "\n" + RenamePlan.TEMPLATES[i];
        labels[labels.length - 1] = "Your own template\nMix text and parts";
        choose(activity, "Name", labels, i -> {
            if (i < RenamePlan.TEMPLATES.length) { set(RenamePlan.TEMPLATES[i], null, null, null); changed.run(); }
            else ownTemplate(activity, changed);
        });
    }
    private static void ownTemplate(Activity activity, Runnable changed) {
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad / 2, pad, pad / 2);
        EditText input = new EditText(ui); input.setSingleLine(true); input.setText(RenamePokemon.template()); input.setSelection(input.length()); body.addView(input);
        TextView result = new TextView(ui); body.addView(result);
        TextView parts = new TextView(ui); body.addView(parts);
        parts.setText("{name} species\n{iv} IVs as ⑮⑭⑬\n{hex} IVs as FED\n{pct} IV percent\n{atk} {def} {hp} one IV\n{level} level\n{gl} {ul} best Great or Ultra League IV rank, evolutions included");
        AlertDialog d = new AlertDialog.Builder(ui).setTitle("Your own template").setView(body).setNegativeButton("Cancel", null).setPositiveButton("Use", null).create();
        Runnable check = () -> {
            String wrong = RenamePlan.problem(input.getText().toString());
            result.setText(wrong != null ? wrong : "Example: " + sample(input.getText().toString()));
            Button use = d.getButton(AlertDialog.BUTTON_POSITIVE); if (use != null) use.setEnabled(wrong == null);
        };
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { check.run(); }
            public void afterTextChanged(Editable s) {}
        });
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> {
            Theme.style(body); Theme.chrome(d); Theme.card(d); check.run();
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> { set(input.getText().toString().trim(), null, null, null); d.dismiss(); changed.run(); });
        });
        d.show();
    }

    private static String lines(List<RenamePlan.Item> plan) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < Math.min(SHOWN, plan.size()); i++) out.append(i > 0 ? "\n" : "").append(plan.get(i).line());
        if (plan.size() > SHOWN) out.append("\nand ").append(plan.size() - SHOWN).append(" more");
        return out.toString();
    }
    private static String count(int n) { return n == 1 ? "1 Pokémon" : n + " Pokémon"; }
    private static String time(int n) { long m = RenameRun.minutes(n); return "This takes about " + (m == 1 ? "1 minute." : m + " minutes."); }

    private static void choose(Activity activity, String title, String[] labels, java.util.function.IntConsumer pick) {
        AlertDialog d = new AlertDialog.Builder(Theme.wrap(activity)).setTitle(title).setNegativeButton("Cancel", null).create();
        ChoiceList.attach(d, labels, pick);
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
        d.show();
    }
    private static void confirm(Activity activity, String title, String message, String yes, Runnable action) {
        AlertDialog d = new AlertDialog.Builder(Theme.wrap(activity)).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel", null).setPositiveButton(yes, (x, w) -> action.run()).create();
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
        d.show();
    }
    private static Button button(LinearLayout body, String label) {
        Button b = SettingsUi.button(body.getContext(), label); b.setAllCaps(false); body.addView(b); return b;
    }
    private static Button action(LinearLayout body, String label) {
        Button b = new Button(body.getContext()); b.setAllCaps(false); b.setText(label); body.addView(b); return b;
    }
    private static void put(TextView v, String text) { if (!android.text.TextUtils.equals(v.getText(), text)) { if (v instanceof SettingsUi.RowButton) SettingsUi.setLabel(v, text); else v.setText(text); } }
}
