package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.regex.Pattern;

/** Shared by Daily Incense Session and the last step of EZ Button Dailies. */
final class IncenseHeadingPicker {
    private static final Pattern DEGREES = Pattern.compile("[0-9]{1,3}");

    private IncenseHeadingPicker() {}

    static CheckBox routes(Context ui, Button heading) {
        CheckBox box = new CheckBox(ui);
        box.setText("Walk nearby Routes");
        box.setChecked(EzDailies.displayedRoutes());
        box.setOnClickListener(v -> {
            EzDailies.setIncenseRoutes(box.isChecked());
            refresh(heading, true);
        });
        return box;
    }

    static void refresh(CheckBox routes, Button heading, boolean enabled) {
        routes.setChecked(EzDailies.displayedRoutes());
        SettingsUi.enabled(routes, enabled);
        refresh(heading, enabled);
    }

    static Button button(Activity activity, Context ui) {
        Button row = new Button(ui);
        row.setAllCaps(false);
        row.setOnClickListener(v -> edit(activity, row));
        refresh(row, true);
        return row;
    }

    private static void refresh(Button row, boolean enabled) {
        int angle = EzDailies.displayedHeading();
        String heading = angle == EzDailies.CURRENT_HEADING ? "Auto (current direction)"
            : angle + "° " + CompassHeading.point(angle);
        String label = (EzDailies.displayedRoutes() ? "Fallback heading · " : "Heading · ") + heading;
        if (!label.contentEquals(row.getText())) row.setText(label);
        SettingsUi.enabled(row, enabled);
    }

    private static int parse(EditText field) {
        String text = field.getText().toString().trim();
        if (text.isEmpty()) return EzDailies.CURRENT_HEADING;
        if (!DEGREES.matcher(text).matches()) return 360;
        return Integer.parseInt(text);
    }

    private static void choose(EditText field, int angle, boolean finished) {
        // Hiding the keyboard mid-drag would move the center of the dial under the finger.
        if (finished && field.hasFocus()) {
            field.clearFocus();
            field.getContext().getSystemService(InputMethodManager.class).hideSoftInputFromWindow(field.getWindowToken(), 0);
        }
        String value = angle == EzDailies.CURRENT_HEADING ? "" : Integer.toString(angle);
        if (!value.contentEquals(field.getText())) field.setText(value);
    }

    private static Button zoomButton(FrameLayout frame, boolean closer) {
        Context ui = frame.getContext();
        Button button = new Button(ui);
        button.setText(closer ? "+" : "−");
        button.setContentDescription(closer ? "Zoom map in" : "Zoom map out");
        button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
        button.setIncludeFontPadding(false);
        button.setPadding(0, 0, 0, 0);
        int size = Theme.dp(ui, 44);
        frame.addView(button, new FrameLayout.LayoutParams(size, size,
            Gravity.BOTTOM | (closer ? Gravity.END : Gravity.START)));
        return button;
    }

    private static void edit(Activity activity, Button row) {
        Context ui = row.getContext();
        LinearLayout body = new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setFocusableInTouchMode(true);
        body.setDefaultFocusHighlightEnabled(false);
        int gap = Theme.dp(ui, 8);

        // Auto previews the current bearing. Only the walk itself resolves the saved Auto choice.
        int preview = CompassHeading.degrees(Control.engine.bearing);
        EditText field = new EditText(ui);
        field.setSingleLine(true);
        field.setRawInputType(InputType.TYPE_CLASS_NUMBER);
        field.setHint(Integer.toString(preview));
        field.setContentDescription("Degrees clockwise from north, 0 to 359");
        field.setTextSize(Theme.TYPE_READOUT);
        field.setSelectAllOnFocus(true);
        int saved = EzDailies.incenseHeading();
        if (saved != EzDailies.CURRENT_HEADING) field.setText(Integer.toString(saved));

        LinearLayout controls = new LinearLayout(ui);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, gap / 2, 0, gap / 2);
        controls.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        TextView point = new TextView(ui);
        point.setTextSize(Theme.TYPE_READOUT);
        point.setTypeface(Theme.medium());
        point.setPadding(gap / 2, 0, gap, 0);
        point.setMinWidth((int) Math.ceil(point.getPaint().measureText("° NW")) + gap * 2);
        controls.addView(point);
        Button auto = new Button(ui);
        auto.setText("Auto");
        auto.setOnClickListener(v -> choose(field, EzDailies.CURRENT_HEADING, true));
        controls.addView(auto, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(controls, new LinearLayout.LayoutParams(-1, -2));

        IncenseCompass compass = new IncenseCompass(ui, (angle, finished) -> choose(field, angle, finished));
        FrameLayout frame = new FrameLayout(ui);
        body.addView(frame, new LinearLayout.LayoutParams(-1, -2, 1));
        if (compass.hasMap()) {
            Button out = zoomButton(frame, false), in = zoomButton(frame, true);
            Runnable updateZoom = () -> {
                SettingsUi.enabled(out, compass.canZoom(-1));
                SettingsUi.enabled(in, compass.canZoom(1));
            };
            out.setOnClickListener(v -> { compass.zoomBy(-1); updateZoom.run(); });
            in.setOnClickListener(v -> { compass.zoomBy(1); updateZoom.run(); });
            updateZoom.run();

            TextView credit = new TextView(ui);
            credit.setTextSize(Theme.TYPE_MICRO);
            credit.setGravity(Gravity.CENTER);
            credit.setPadding(0, gap / 2, 0, gap / 2);
            MapChrome.setAttribution(credit);
            body.addView(credit);
        }
        // The dial handles the whole circle. Touches in the corners fall through to the zoom buttons.
        frame.addView(compass, new FrameLayout.LayoutParams(-1, -1));
        TextView help = new TextView(ui);
        help.setText("Tap or drag to aim. Auto uses your direction when the walk starts.");
        help.setTextSize(Theme.TYPE_META);
        help.setGravity(Gravity.CENTER);
        help.setPadding(0, gap, 0, 0);
        body.addView(help);

        Runnable update = () -> {
            int angle = parse(field);
            boolean follow = angle == EzDailies.CURRENT_HEADING;
            if (auto.isSelected() != follow) {
                auto.setSelected(follow);
                Theme.selected(auto, follow);
            }
            int shown = follow ? preview : angle;
            String suffix = shown < 360 ? "° " + CompassHeading.point(shown) : "°";
            if (!suffix.contentEquals(point.getText())) point.setText(suffix);
            if (shown < 360) compass.showHeading(shown, follow);
        };
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) { field.setError(null); update.run(); }
        });
        // Shrink only the dial to keep the readout in view. Allow scrolling for the keyboard or large text.
        ScrollView scroll = new ScrollView(ui) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec, heightSpec);
                int overflow = body.getMeasuredHeight() - getMeasuredHeight();
                int shrink = Math.min(overflow, compass.getMeasuredHeight() - Theme.dp(ui, 168));
                if (shrink > 0) {
                    body.measure(MeasureSpec.makeMeasureSpec(body.getMeasuredWidth(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(body.getMeasuredHeight() - shrink, MeasureSpec.EXACTLY));
                }
            }
        };
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        AlertDialog dialog = Theme.builder(ui).setTitle("Daily Incense heading")
            .setView(scroll).setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        DialogLifecycle.bind(activity, dialog, compass::close);
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog);
            if (Theme.translucent() && !Theme.configureAcrylicWindow(dialog.getWindow(), ui)) {
                // Without compositor blur, keep the parent dialog's text out of the dial.
                dialog.findViewById(android.R.id.content).setBackground(Theme.shape(ui, Theme.surface() | 0xff000000, 0, Theme.Size.DIALOG_RADIUS_DP));
            }
            help.setTextColor(Theme.muted());
            point.setTextColor(Theme.accent());
            update.run();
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
