package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * One-shot "Send &amp; Open Gifts" dialog. Drives the coordinator-owned {@link GiftBatchSettings}
 * runtime: a single pass sends available gifts and then opens received gifts, with the native
 * coordinator handling each eligible friend once. Chrome follows {@link Theme}; polling and the
 * dialog stay scoped through {@link DialogLifecycle}, refreshing only the visible dialog once a second.
 */
public final class GiftBatchDialog {
    private GiftBatchDialog() {}

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);

        TextView description = new TextView(ui);
        description.setText("Sends your gifts to friends, then opens the ones you've received. Daily limits still apply.");
        body.addView(description);

        CheckBox stickers = new CheckBox(ui);
        stickers.setText("Add an owned sticker");
        stickers.setChecked(Control.giftStickers());
        body.addView(stickers);
        TextView stickerCaption = new TextView(ui);
        stickerCaption.setText("Shared with Friend gifts and EZ Dailies. Gifts still send if you run out of stickers.");
        body.addView(stickerCaption);

        CheckBox fullBag = new CheckBox(ui);
        fullBag.setText("Open even when item bag is full");
        fullBag.setChecked(GiftBatchSettings.fullBagDefault());
        body.addView(fullBag);
        TextView fullBagCaption = new TextView(ui);
        fullBagCaption.setText("May give fewer rewards.");
        body.addView(fullBagCaption);

        CheckBox pin = new CheckBox(ui);
        pin.setText("Pin postcards for Vivillon medal");
        pin.setChecked(GiftBatchSettings.pinPostcardsDefault());
        body.addView(pin);
        TextView pinCaption = new TextView(ui);
        pinCaption.setText("Pins each gift's postcard, then deletes it so your book stays free. Also applies to Mateo's gifts.");
        body.addView(pinCaption);

        TextView status = new TextView(ui); status.setText(GiftBatchSettings.status()); body.addView(status);
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop"); body.addView(stop);

        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("Send & Open Gifts").setView(scroll)
            .setNegativeButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean busy = GiftBatchSettings.running();
            stickers.setChecked(Control.giftStickers());
            SettingsUi.enabled(stickers, !busy);
            SettingsUi.enabled(fullBag, !busy);
            SettingsUi.enabled(pin, !busy);
            start.setEnabled(!busy);
            stop.setEnabled(busy && !GiftBatchSettings.stopPending());
            status.setText(GiftBatchSettings.status());
        };
        stickers.setOnClickListener(v -> Control.setGiftStickers(stickers.isChecked()));
        fullBag.setOnCheckedChangeListener((b, checked) -> GiftBatchSettings.setChoices(checked, pin.isChecked()));
        pin.setOnCheckedChangeListener((b, checked) -> GiftBatchSettings.setChoices(fullBag.isChecked(), checked));
        Runnable refresh = new Runnable() {
            public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } }
        };
        start.setOnClickListener(v -> {
            try { GiftBatchSettings.start(fullBag.isChecked(), pin.isChecked()); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { GiftBatchSettings.stop(); update.run(); });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            // The quick menu's panel look (Feeds, Autowalk): centred title with a short rule, rounded card, pill buttons.
            Theme.applyPanelMinimumWidth(dialog);
            Theme.style(body); Theme.buttons(body); Theme.chrome(dialog);
            handler.post(refresh);
        });
        dialog.show();
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null || message.isEmpty() ? "Could not start." : message,
            Toast.LENGTH_SHORT).show();
    }
}
