package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

/** Preferences and preview stay local to this dialog and do not change IV display settings. */
final class IvCardPreviewDialog {
    private static final String PREFS = "iv_card_preview";
    private static final String ENABLED = "enabled";
    private static final String PRESET = "preset";

    private IvCardPreviewDialog() {}

    static void show(Activity activity) {
        Context ui = MapTheme.wrap(activity);
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Object savedEnabled = prefs.getAll().get(ENABLED);
        Object savedPreset = prefs.getAll().get(PRESET);
        IvCardPreview.Preset initial = IvCardPreview.fromSaved(savedPreset instanceof String ? (String) savedPreset : null);
        IvCardPreview.Preset[] presets = IvCardPreview.Preset.values();

        LinearLayout body = new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(activity, 16);
        body.setPadding(pad, pad, pad, pad);

        TextView note = new TextView(ui);
        note.setText("Fictional sample only. This does not change the in-game IV display.");
        body.addView(note);

        CheckBox customize = new CheckBox(ui);
        customize.setText("Customize sample format");
        customize.setChecked(Boolean.TRUE.equals(savedEnabled));
        body.addView(customize);

        RadioGroup choices = new RadioGroup(ui);
        choices.setOrientation(LinearLayout.VERTICAL);
        for (IvCardPreview.Preset preset : presets) {
            RadioButton option = new RadioButton(ui);
            option.setId(View.generateViewId());
            option.setText(preset.title);
            choices.addView(option);
            if (preset == initial) choices.check(option.getId());
        }
        body.addView(choices);

        TextView sample = new TextView(ui);
        sample.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        sample.setTextSize(18);
        sample.setPadding(0, pad, 0, 0);
        body.addView(sample);

        Runnable refresh = () -> {
            choices.setVisibility(customize.isChecked() ? View.VISIBLE : View.GONE);
            sample.setText(IvCardPreview.render(customize.isChecked(), selection(choices, presets)));
        };
        customize.setOnCheckedChangeListener((v, checked) -> refresh.run());
        choices.setOnCheckedChangeListener((v, checked) -> refresh.run());
        refresh.run();

        ScrollView scroll = new ScrollView(ui);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Card format preview").setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", (d, which) -> prefs.edit().putBoolean(ENABLED, customize.isChecked())
                .putString(PRESET, selection(choices, presets).name()).apply()).create();
        dialog.setOnShowListener(d -> { MapTheme.fullScreen(dialog); MapTheme.style(body); MapTheme.styleButtons(dialog); });
        DialogLifecycle.bind(activity, dialog, null);
        dialog.show();
    }

    private static IvCardPreview.Preset selection(RadioGroup choices, IvCardPreview.Preset[] presets) {
        for (int n = 0; n < presets.length; n++) {
            if (choices.getChildAt(n).getId() == choices.getCheckedRadioButtonId()) return presets[n];
        }
        return IvCardPreview.Preset.STANDARD;
    }
}
