package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import java.util.Properties;
import org.json.JSONException;

/** "Profiles": save the play settings under a name and use them again with two taps. */
final class ProfilesDialog {
    private ProfilesDialog() {}

    static void show(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new Screen(activity).open();
    }

    private interface Read { void with(Properties settings); }

    private static final class Screen {
        private final Activity activity;
        private final Context ui;
        private SettingsProfiles profiles;
        private LinearLayout rows;
        private TextView status;
        private Button save;
        private AlertDialog dialog;
        private boolean busy;

        Screen(Activity activity) { this.activity = activity; ui = Theme.wrap(activity); }

        void open() {
            String problem = "";
            try { profiles = SettingsProfiles.read(AccountProfiles.preferences(activity, SettingsProfiles.SCOPE).getString(SettingsProfiles.KEY, "")); }
            catch (JSONException | RuntimeException broken) { problem = "The saved profiles cannot be read: " + broken.getMessage(); }
            LinearLayout root = new LinearLayout(ui); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(20), dp(4), dp(20), dp(8));
            root.addView(muted("A profile holds catching, transfer, task, battery and speed settings. The look of the app, your places and your location stay as they are."));
            status = muted(problem); root.addView(status);
            rows = new LinearLayout(ui); rows.setOrientation(LinearLayout.VERTICAL); root.addView(rows);
            save = button("Save current settings as a profile"); root.addView(save, row());
            save.setEnabled(profiles != null);
            save.setOnClickListener(v -> read(now -> name(null, "Save profile", name -> {
                profiles.all().add(new SettingsProfiles.Profile(name, Control.engine.speedKmh, SettingsProfiles.part(now))); store("Saved “" + name + "”");
            })));
            ScrollView scroll = new ScrollView(ui); scroll.addView(root);
            dialog = new AlertDialog.Builder(ui).setTitle("Profiles").setView(scroll).setPositiveButton("Close", null).create();
            DialogLifecycle.bind(activity, dialog, null);
            dialog.setOnShowListener(d -> { Theme.style(root); Theme.chrome(dialog); Theme.card(dialog); if (profiles != null) render(); });
            dialog.show();
        }

        /** Rows with what each profile would change now. */
        private void render() {
            read(now -> {
                rows.removeAllViews();
                if (profiles.all().isEmpty()) say("No profiles yet. Set up the app for one kind of play, for example Community Day, then save it here.");
                else say("");
                for (SettingsProfiles.Profile p : profiles.all()) {
                    int differ = SettingsProfiles.changes(p, now, Control.engine.speedKmh).size();
                    Button b = button(""); b.setText(Hint.append(ui, p.name, differ == 0 ? "In use now" : differ + (differ == 1 ? " setting differs" : " settings differ")));
                    b.setOnClickListener(v -> choose(p));
                    rows.addView(b, row());
                }
                Theme.style(rows);
            });
        }

        private void choose(SettingsProfiles.Profile p) {
            read(now -> {
                List<String> changes = SettingsProfiles.changes(p, now, Control.engine.speedKmh);
                StringBuilder text = new StringBuilder();
                if (changes.isEmpty()) text.append("Your settings are the same as this profile.");
                else {
                    int shown = Math.min(12, changes.size());
                    for (int i = 0; i < shown; i++) text.append("• ").append(changes.get(i)).append('\n');
                    if (shown < changes.size()) text.append("and ").append(changes.size() - shown).append(" more\n");
                    text.append("\nWalking stops and Autopilot turns off.");
                }
                AlertDialog.Builder b = new AlertDialog.Builder(ui).setTitle(p.name).setMessage(text).setNegativeButton("Cancel", null).setNeutralButton("Edit", (d, w) -> edit(p));
                if (!changes.isEmpty()) b.setPositiveButton("Use", (d, w) -> use(p));
                show(b.create());
            });
        }
        private void use(SettingsProfiles.Profile p) {
            for (RunningTasks.Task t : RunningTasks.all(activity)) if (t.stop != null && !t.name.equals("Autopilot")) { toast("Stop " + t.name + " first"); return; }
            if (busy) return; busy = true;
            Application app = activity.getApplication();
            // Waits for the settings file, so not on the main thread.
            new Thread(() -> {
                String error = null;
                try { Control.importSettings(app, p.settings, p.speed); }
                catch (java.io.IOException | RuntimeException failed) { error = "Could not use the profile: " + failed.getMessage(); Control.event("profile-error", failed.toString()); }
                String result = error == null ? "Using “" + p.name + "”" : error;
                activity.runOnUiThread(() -> { busy = false; toast(result); if (dialog.isShowing()) render(); });
            }, "pgrazor-profile").start();
        }
        private void edit(SettingsProfiles.Profile p) {
            AlertDialog d = new AlertDialog.Builder(ui).setTitle(p.name).setNegativeButton("Cancel", null).create();
            ChoiceList.attach(d, new String[]{"Replace with current settings", "Rename", "Delete"}, i -> {
                if (i == 0) read(now -> { p.settings.clear(); p.settings.putAll(SettingsProfiles.part(now)); p.speed = Control.engine.speedKmh; store("Updated “" + p.name + "”"); });
                else if (i == 1) name(p, "Rename profile", name -> { p.name = name; store("Renamed"); });
                else show(new AlertDialog.Builder(ui).setTitle("Delete “" + p.name + "”?").setMessage("Your current settings do not change.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Delete", (x, w) -> { profiles.all().remove(p); store("Deleted “" + p.name + "”"); }).create());
            });
            show(d);
        }
        private void name(SettingsProfiles.Profile own, String title, java.util.function.Consumer<String> done) {
            LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL); body.setPadding(dp(20), dp(4), dp(20), 0);
            EditText input = new EditText(ui); input.setSingleLine(true); input.setHint("Community Day, Raid hour, Overnight…");
            if (own != null) { input.setText(own.name); input.setSelection(input.length()); }
            TextView wrong = muted(""); body.addView(input); body.addView(wrong);
            AlertDialog d = new AlertDialog.Builder(ui).setTitle(title).setView(body).setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (x, w) -> done.accept(input.getText().toString().trim())).create();
            Runnable check = () -> {
                String problem = profiles.problem(input.getText().toString(), own);
                wrong.setText(problem == null || input.length() == 0 ? "" : problem); d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(problem == null);
            };
            input.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                public void onTextChanged(CharSequence s, int a, int b, int c) {}
                public void afterTextChanged(Editable e) { check.run(); }
            });
            DialogLifecycle.bind(activity, d, null);
            d.setOnShowListener(x -> { Theme.style(body); Theme.chrome(d); Theme.card(d); check.run(); });
            d.show();
        }

        private void store(String message) {
            try {
                AccountProfiles.preferences(activity, SettingsProfiles.SCOPE).edit().putString(SettingsProfiles.KEY, profiles.text()).commit();
                toast(message);
            } catch (JSONException error) { toast("Could not save: " + error.getMessage()); }
            render();
        }
        /** Current settings, read off the main thread because it waits for the settings file. */
        private void read(Read then) {
            if (busy) return; busy = true;
            new Thread(() -> {
                Properties now = null; String error = "";
                try { now = Control.exportSettings(); } catch (java.io.IOException failed) { error = "Settings are not ready: " + failed.getMessage(); }
                Properties settings = now; String problem = error;
                activity.runOnUiThread(() -> { busy = false; if (!dialog.isShowing()) return; if (settings == null) say(problem); else then.with(settings); });
            }, "pgrazor-profile-read").start();
        }
        private void say(String text) { status.setText(text); status.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE); }
        private void show(AlertDialog d) { DialogLifecycle.bind(activity, d, null); d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); }); d.show(); }
        private Button button(String text) { Button b = new Button(ui); b.setText(text); b.setAllCaps(false); return b; }
        private LinearLayout.LayoutParams row() { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(8); return lp; }
        private TextView muted(String text) { TextView v = SettingsUi.text(ui, text, (int) Theme.TYPE_META, Theme.muted()); v.setTag(SettingsUi.TAG_TINT, Boolean.TRUE); return v; }
        private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
        private int dp(float v) { return Theme.dp(ui, v); }
    }
}
