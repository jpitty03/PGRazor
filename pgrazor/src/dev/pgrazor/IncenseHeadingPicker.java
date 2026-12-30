package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared by Daily Incense Session and the last step of EZ Button Dailies. */
final class IncenseHeadingPicker {
    private IncenseHeadingPicker() {}

    private static final int[] COMPASS = {
        315,   0,  45,
        270, EzDailies.CURRENT_HEADING, 90,
        225, 180, 135
    };
    private static final String[] POINTS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    static Button button(Activity activity, Context ui) {
        Button row = new Button(ui);
        row.setAllCaps(false);
        row.setOnClickListener(v -> edit(activity, row));
        refresh(row, true);
        return row;
    }

    static void refresh(Button row, boolean enabled) {
        int angle = EzDailies.displayedHeading();
        String heading = angle == EzDailies.CURRENT_HEADING ? "Auto (current direction)"
            : angle + "° " + POINTS[((angle + 22) / 45) % 8];
        String label = "Heading · " + heading;
        if (!label.contentEquals(row.getText())) row.setText(label);
        SettingsUi.enabled(row, enabled);
    }

    private static int parse(EditText field) {
        String text = field.getText().toString().trim();
        if (text.isEmpty()) return EzDailies.CURRENT_HEADING;
        if (!text.matches("[0-9]{1,3}")) return 360;
        return Integer.parseInt(text);
    }

    private static void edit(Activity activity, Button row) {
        Context ui = row.getContext();
        LinearLayout body = new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16);
        body.setPadding(pad, 0, pad, pad);
        TextView help = new TextView(ui);
        help.setText("Auto uses your direction when the incense walk starts. Both Daily Incense Session and EZ Button Dailies use this setting.");
        help.setPadding(0, 0, 0, Theme.dp(ui, 8));
        body.addView(help);

        EditText field = new EditText(ui);
        field.setSingleLine(true);
        field.setRawInputType(InputType.TYPE_CLASS_NUMBER);
        field.setHint("Auto");
        field.setSelectAllOnFocus(true);
        int saved = EzDailies.incenseHeading();
        if (saved != EzDailies.CURRENT_HEADING) field.setText(Integer.toString(saved));

        Button[] choices = new Button[COMPASS.length];
        for (int i = 0; i < COMPASS.length; i++) {
            int angle = COMPASS[i];
            Button choice = choices[i] = new Button(ui);
            boolean auto = angle == EzDailies.CURRENT_HEADING;
            choice.setText(auto ? "Auto" : POINTS[angle / 45]);
            choice.setContentDescription(auto ? "Auto, current direction" : choice.getText() + ", " + angle + "°");
            choice.setOnClickListener(v -> {
                field.setText(auto ? "" : Integer.toString(angle));
                field.selectAll();
            });
            if (i % 3 == 2) body.addView(Theme.actionRow(ui, choices[i - 2], choices[i - 1], choice));
        }
        TextView label = new TextView(ui);
        label.setText("Degrees clockwise from north (0–359)");
        label.setPadding(0, Theme.dp(ui, 8), 0, 0);
        field.setId(android.view.View.generateViewId());
        label.setLabelFor(field.getId());
        body.addView(label);
        body.addView(field);

        Runnable highlight = () -> {
            int angle = parse(field);
            for (int i = 0; i < choices.length; i++) {
                choices[i].setSelected(angle == COMPASS[i]);
                Theme.selected(choices[i], angle == COMPASS[i]);
            }
        };
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { field.setError(null); highlight.run(); }
        });
        AlertDialog dialog = Theme.builder(ui).setTitle("Daily Incense heading")
            .setView(Theme.scrollable(body)).setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog); Theme.card(dialog);
            highlight.run();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                int angle = parse(field);
                if (angle >= 360) { field.setError("Enter a whole number from 0 to 359."); return; }
                if (row.isEnabled()) {
                    EzDailies.setIncenseHeading(angle);
                    refresh(row, true);
                }
                dialog.dismiss();
            });
        });
        dialog.show();
    }
}
