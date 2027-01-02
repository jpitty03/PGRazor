package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** Keep changes local until Apply or the keyboard's Done action. */
final class WalkingSpeedDialog {
    private WalkingSpeedDialog() {}

    static void show(Activity activity, Runnable refresh) {
        Context ui = Theme.wrap(activity);
        LinearLayout form = new LinearLayout(ui);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 24);
        form.setPadding(pad, Theme.dp(ui, 12), pad, Theme.dp(ui, 8));
        form.setFocusableInTouchMode(true);

        LinearLayout row = new LinearLayout(ui);
        row.setGravity(Gravity.CENTER);
        EditText field = new EditText(ui);
        field.setSingleLine(true);
        field.setKeyListener(DigitsKeyListener.getInstance("0123456789.,-"));
        field.setRawInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setContentDescription("Walking speed in km/h");
        field.setSelectAllOnFocus(true);
        field.setGravity(Gravity.CENTER);
        double current = Control.engine.speedKmh;
        field.setText(Double.toString(current));
        row.addView(field, new LinearLayout.LayoutParams(Theme.dp(ui, 116), -2));
        TextView unit = SettingsUi.text(ui, "km/h", (int) Theme.TYPE_BODY, Theme.muted());
        unit.setPadding(Theme.dp(ui, 10), 0, 0, 0);
        row.addView(unit);
        form.addView(row);

        SeekBar slider = new SeekBar(ui);
        slider.setContentDescription("Walking speed");
        slider.setMax(WalkingSpeed.MAX_PROGRESS);
        slider.setKeyProgressIncrement(1);
        slider.setProgress(WalkingSpeed.progress(current));
        form.addView(slider, new LinearLayout.LayoutParams(-1, Theme.dp(ui, 48)));
        LinearLayout ends = new LinearLayout(ui);
        ends.addView(SettingsUi.caption(ui, "0 · Pause"), new LinearLayout.LayoutParams(0, -2, 1));
        ends.addView(SettingsUi.caption(ui, MotionEngine.MAX_SPEED_KMH + " km/h"));
        form.addView(ends);

        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable text) {
                field.setError(null);
                double speed = WalkingSpeed.parse(text);
                if (!Double.isNaN(speed)) slider.setProgress(WalkingSpeed.progress(speed));
            }
        });
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser) return; // Keep the full precision of typed speeds.
                field.setText(Double.toString(WalkingSpeed.fromProgress(value)));
                field.setSelection(field.length());
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });

        AlertDialog dialog = Theme.builder(ui).setTitle("Walking speed").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Apply", null).create();
        Runnable apply = () -> {
            double speed = WalkingSpeed.parse(field.getText());
            if (Double.isNaN(speed)) {
                field.requestFocus();
                field.setError("Enter 0 to pause or 0.5–" + MotionEngine.MAX_SPEED_KMH + " km/h.");
                return;
            }
            Control.setWalkSpeed(speed);
            refresh.run();
            dialog.dismiss();
        };
        field.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            apply.run();
            return true;
        });
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> {
            SettingsUi.styleTree(ui, form);
            Theme.chrome(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> apply.run());
        });
        dialog.show();
    }
}
