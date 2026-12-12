package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/** Trade: pick the other account and the tag, then Start. Drives {@link Trade}; refreshes once a second. */
public final class TradeDialog {
    private TradeDialog() {}

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = MapTheme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView about = new TextView(ui);
        about.setText("Trades tagged Pokémon with another saved account. The game restarts to switch accounts.");
        body.addView(about);
        List<AccountProfileStore.Profile> partners = Trade.partners();
        String[] chosen = {Trade.lastPartner()};
        if (partners.stream().noneMatch(p -> p.id.equals(chosen[0]))) chosen[0] = partners.isEmpty() ? "" : partners.get(0).id;
        Button partner = new Button(ui); partner.setAllCaps(false); body.addView(partner);
        EditText tag = new EditText(ui); tag.setHint("Tag"); tag.setSingleLine(true);
        tag.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        tag.setText("#" + Trade.tag()); body.addView(tag);
        TextView status = new TextView(ui); body.addView(status);
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop"); body.addView(stop);

        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Trade").setView(scroll).setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean busy = Trade.running();
            String name = "";
            for (AccountProfileStore.Profile p : partners) if (p.id.equals(chosen[0])) name = p.trainer;
            partner.setText(partners.isEmpty() ? "No other account" : "With: " + name);
            partner.setEnabled(!busy && partners.size() > 1);
            tag.setEnabled(!busy);
            start.setEnabled(!busy && !chosen[0].isEmpty());
            stop.setEnabled(busy && !Trade.stopPending());
            String s = Trade.status();
            status.setText(s.isEmpty() ? "" : s);
        };
        partner.setOnClickListener(v -> {
            String[] labels = new String[partners.size()];
            for (int i = 0; i < labels.length; i++) labels[i] = partners.get(i).trainer;
            AlertDialog d = new AlertDialog.Builder(ui).setTitle("Trade with").setNegativeButton("Cancel", null).create();
            ChoiceList.attach(d, labels, i -> { chosen[0] = partners.get(i).id; update.run(); });
            DialogLifecycle.bind(activity, d, null);
            d.setOnShowListener(x -> { MapTheme.styleButtons(d); d.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface())); });
            d.show();
        });
        start.setOnClickListener(v -> {
            try { Trade.start(chosen[0], tag.getText().toString()); }
            catch (IllegalArgumentException | IllegalStateException refused) {
                Toast.makeText(activity, refused.getMessage(), Toast.LENGTH_SHORT).show();
            }
            update.run();
        });
        stop.setOnClickListener(v -> { Trade.stop(); update.run(); });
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
    }

}
