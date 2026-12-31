package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/** "Showcase Hunter" dialog in Automation: options, Scan here / Find and enter / Stop, and the Showcases found. */
public final class ShowcaseHunterDialog {
    private ShowcaseHunterDialog() {}
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile JSONObject names;

    public static void show(Activity activity) {
        if (!alive(activity)) return;
        if (names == null) {
            final Context app = activity.getApplicationContext();
            new Thread(() -> names = PokemonSpeciesDialog.readNames(app), "pgrazor-showcase-names").start();
        }
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);

        TextView about = new TextView(ui);
        about.setText("Checks the Showcases on the loaded map. It enters the game's best eligible Pokémon only where it would be "
            + "in the top 3 right now: fewer than 3 entries, or more points than third place. Entered Pokémon stay in the "
            + "Showcase until it ends.");
        body.addView(about);
        TextView status = new TextView(ui); status.setPadding(0, pad / 2, 0, pad / 2); body.addView(status);
        CheckBox estimate = new CheckBox(ui); estimate.setText("Use estimated points (unverified)"); body.addView(estimate);
        TextView estimateNote = new TextView(ui); estimateNote.setTextSize(12);
        estimateNote.setText("Needed for full leaderboards and a minimum score. The estimate comes from the game app and may differ from the server's score.");
        body.addView(estimateNote);
        TextView minLabel = new TextView(ui); minLabel.setText("Minimum score (0 = none)"); minLabel.setPadding(0, pad / 2, 0, 0); body.addView(minLabel);
        EditText min = new EditText(ui); min.setSingleLine(true); min.setInputType(InputType.TYPE_CLASS_NUMBER);
        min.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)}); min.setText(Integer.toString(ShowcaseHunter.minScore()));
        body.addView(min);
        CheckBox favorites = new CheckBox(ui); favorites.setText("Allow favorite Pokémon"); body.addView(favorites);
        Button scan = button(body, "Scan here");
        Button enter = button(body, "Find and enter (experimental)");
        Button stop = button(body, "Stop");
        TextView header = new TextView(ui); header.setTextSize(16); header.setPadding(0, pad / 2, 0, pad / 4); body.addView(header);
        LinearLayout list = new LinearLayout(ui); list.setOrientation(LinearLayout.VERTICAL); body.addView(list);

        final boolean[] refreshing = {false};
        final String[] shown = {null};
        final Runnable[] update = {null};
        update[0] = () -> {
            boolean running = ShowcaseHunter.running();
            status.setText(ShowcaseHunter.status());
            refreshing[0] = true;
            estimate.setChecked(ShowcaseHunter.estimate());
            favorites.setChecked(ShowcaseHunter.favorites());
            refreshing[0] = false;
            SettingsUi.enabled(estimate, !running);
            SettingsUi.enabled(favorites, !running);
            SettingsUi.enabled(min, !running && ShowcaseHunter.estimate());
            SettingsUi.enabled(minLabel, !running && ShowcaseHunter.estimate());
            scan.setEnabled(!running); enter.setEnabled(!running); stop.setEnabled(running);
            List<ShowcaseHunter.Finding> found = ShowcaseHunter.findings();
            StringBuilder signature = new StringBuilder();
            for (ShowcaseHunter.Finding f : found) signature.append(f.fort).append(f.outcome()).append('|');
            signature.append(names != null);
            if (signature.toString().equals(shown[0])) return;
            shown[0] = signature.toString();
            header.setText(found.isEmpty() ? "" : "Showcases (" + found.size() + ")");
            list.removeAllViews();
            for (ShowcaseHunter.Finding f : found) {
                TextView row = new TextView(ui); row.setText(line(f)); row.setPadding(0, pad / 4, 0, pad / 4);
                list.addView(row);
            }
            Theme.style(list);
        };

        estimate.setOnCheckedChangeListener((v, on) -> {
            if (refreshing[0]) return;
            ShowcaseHunter.setEstimate(on);
            if (!on) { try { ShowcaseHunter.setMinScore(0); } catch (IllegalArgumentException ignored) {} min.setText("0"); }
            update[0].run();
        });
        favorites.setOnCheckedChangeListener((v, on) -> { if (!refreshing[0]) { ShowcaseHunter.setFavorites(on); update[0].run(); } });
        scan.setOnClickListener(v -> start(activity, min, false, update[0]));
        enter.setOnClickListener(v -> start(activity, min, true, update[0]));
        stop.setOnClickListener(v -> { ShowcaseHunter.stop(); update[0].run(); });

        update[0].run();
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("Showcase Hunter").setView(scroll)
            .setPositiveButton("Done", null).create();
        Runnable refresh = new Runnable() {
            public void run() { if (dialog.isShowing()) { update[0].run(); MAIN.postDelayed(this, 1000); } }
        };
        DialogLifecycle.bind(activity, dialog, () -> MAIN.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog);
            Theme.card(dialog);
            MAIN.post(refresh);
        });
        dialog.show();
    }

    private static void start(Activity activity, EditText min, boolean enter, Runnable update) {
        try {
            String text = min.getText().toString().trim();
            int value;
            try { value = text.isEmpty() ? 0 : Integer.parseInt(text); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("Enter the minimum score as a whole number."); }
            ShowcaseHunter.setMinScore(value);
            ShowcaseHunter.start(enter);
        } catch (IllegalArgumentException | IllegalStateException refused) {
            Toast.makeText(activity, refused.getMessage(), Toast.LENGTH_SHORT).show();
        }
        update.run();
    }

    /** "Pikachu CP 812 · 3 entries: #1 700.0, #2 650.2, #3 512.3 · est. 640.0 · 230 m — would place in the top 3". */
    static String line(ShowcaseHunter.Finding f) {
        StringBuilder s = new StringBuilder();
        if (f.dex > 0) s.append(species(f.dex)).append(" CP ").append(f.cp);
        else if (!"none".equals(f.decision)) s.append("No eligible Pokémon");
        else s.append("Showcase");
        if (f.total >= 0) s.append(" · ").append(f.total).append(f.total == 1 ? " entry" : " entries");
        if (!f.top.isEmpty()) s.append(": ").append(top(f.top));
        if (f.lowerWins) s.append(" (smallest wins)");
        if (f.estimate >= 0) s.append(" · est. ").append(String.format(Locale.US, "%.1f", f.estimate));
        s.append(" · ").append(f.distance >= 1000 ? String.format(Locale.US, "%.1f km", f.distance / 1000.0) : f.distance + " m");
        String outcome = f.outcome();
        s.append(" — ").append(!outcome.isEmpty() ? outcome : ShowcaseHunter.reason(f.decision));
        return s.toString();
    }

    /** "1:812.40;2:790.10" -> "#1 812.4, #2 790.1". */
    private static String top(String rows) {
        StringBuilder s = new StringBuilder();
        for (String row : rows.split(";")) {
            String[] part = row.split(":", 2);
            if (part.length != 2) continue;
            try { s.append(s.length() == 0 ? "" : ", ").append('#').append(part[0]).append(' ').append(String.format(Locale.US, "%.1f", Double.parseDouble(part[1]))); }
            catch (NumberFormatException ignored) { }
        }
        return s.toString();
    }

    private static String species(int dex) {
        JSONObject n = names;
        String name = n == null ? "" : n.optString(Integer.toString(dex), "");
        return name.isEmpty() ? "#" + dex : name;
    }

    private static Button button(LinearLayout parent, String text) {
        Button b = new Button(parent.getContext()); b.setText(text); b.setAllCaps(false); b.setGravity(Gravity.CENTER); parent.addView(b); return b;
    }

    private static boolean alive(Activity a) { return a != null && !a.isFinishing() && !a.isDestroyed(); }
}
