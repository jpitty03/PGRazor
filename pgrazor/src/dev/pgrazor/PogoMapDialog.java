package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The pogomap.fr sign-in. The feed itself has no screen of its own: once signed in, its Pokémon show in
 * Nearby with the other feeds. The password goes to pogomap.fr only and is never stored.
 */
final class PogoMapDialog {
    private PogoMapDialog() {}

    static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        PogoMapClient client = NearbyFeeds.get(activity).pogoMap;
        LinearLayout form = new LinearLayout(ui);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(Theme.dp(ui, 18), Theme.dp(ui, 8), Theme.dp(ui, 18), 0);
        TextView status = new TextView(ui);
        status.setTextSize(14);
        EditText username = field(ui, "Username", InputType.TYPE_CLASS_TEXT, View.AUTOFILL_HINT_USERNAME);
        EditText password = field(ui, "Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, View.AUTOFILL_HINT_PASSWORD);
        form.addView(status);
        form.addView(username);
        form.addView(password);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("PogoMap.fr").setView(form)
            .setPositiveButton("Log in", null).setNegativeButton("Close", null).create();
        boolean[] closed = {false};
        // The form survives a password-manager screen, as the LivePokeMap one does.
        DialogLifecycle.bind(activity, dialog, () -> closed[0] = true, () -> !client.ready(), () -> {}, () -> {});
        dialog.setOnShowListener(d -> {
            Theme.style(form);
            Theme.chrome(dialog);
            Button action = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Runnable render = () -> {
                boolean in = client.ready();
                status.setText(in ? "Signed in. PogoMap.fr Pokémon now show in Feeds > Nearby." : "Sign in with your pogomap.fr account.");
                username.setVisibility(in ? View.GONE : View.VISIBLE);
                password.setVisibility(in ? View.GONE : View.VISIBLE);
                action.setText(in ? "Log out" : "Log in");
            };
            render.run();
            action.setOnClickListener(v -> {
                if (client.ready()) { client.logout(); render.run(); return; }
                String u = username.getText().toString().trim(), p = password.getText().toString();
                password.setText("");
                if (u.isEmpty() || p.isEmpty()) { status.setText("Enter your username and password."); return; }
                action.setEnabled(false);
                status.setText("Signing in…");
                Thread worker = new Thread(() -> {
                    String error = null;
                    try { client.login(u, p); }
                    catch (NearbyProvider.Failure e) { error = e.getMessage(); }
                    catch (Exception e) { error = "Sign-in failed. Please try again."; }
                    final String failed = error;
                    activity.runOnUiThread(() -> {
                        if (closed[0]) return;
                        action.setEnabled(true);
                        render.run();
                        if (failed != null) status.setText(failed);
                    });
                }, "pgrazor-pogomap");
                worker.setDaemon(true);
                worker.start();
            });
        });
        dialog.show();
    }

    private static EditText field(Context ui, String hint, int type, String autofill) {
        EditText e = new EditText(ui);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setAutofillHints(autofill);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_YES);
        return e;
    }
}
