package dev.pgrazor;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Gives finished settings rows their friendly parts: an icon in the page colour, a plain explanation
 * and one kind of on/off pill. Rows are recognised by their control, the same way search finds them,
 * so a new row gets all of this without extra code. Run it once, after the rows have their labels.
 */
final class SettingRows {
    private static final int TILE = 34;
    private final Context c;
    private final String fallback;
    private final Hue hue;
    private final boolean ownHue;
    private final View root;
    private int count;
    /** Inside options that are closed now: they get their look but are not counted. */
    private boolean closed;
    private boolean explain = true;

    private SettingRows(Context c, View root, String fallback, Hue hue, boolean ownHue) {
        this.c = c; this.root = root; this.fallback = fallback; this.hue = hue; this.ownHue = ownHue;
    }

    /** Decorates every row under {@code root} and returns how many there are. */
    static int decorate(Context c, View root, String fallback, Hue hue) {
        SettingRows rows = new SettingRows(c, root, fallback, hue, false); rows.walk(root); return rows.count;
    }
    /** The same, but a row that opens a feature takes that feature's colour. */
    static int decorateTasks(Context c, View root, String fallback, Hue hue) {
        SettingRows rows = new SettingRows(c, root, fallback, hue, true); rows.walk(root); return rows.count;
    }

    /** Decorates one option of a dialog, hidden or not; {@code explain} adds its explanation when it has one. */
    static void option(Context c, TextView view, String fallback, Hue hue, boolean explain) {
        SettingRows rows = new SettingRows(c, view, fallback, hue, false); rows.explain = explain; rows.walk(view);
    }

    private void walk(View view) {
        if (view != root && view.getVisibility() == View.GONE && view.getTag(SettingsUi.TAG_SECTION_HEAD) == null && !closed) {
            int before = count; closed = true; walk(view); closed = false; count = before; return;
        }
        if (view.getTag(SettingsUi.TAG_SEARCH_ROW) instanceof String) {
            count++; mark(firstLabel((ViewGroup) view), true);
            view.setPadding(dp(10), dp(8), dp(12), dp(8));
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            Switch toggle = child(group, Switch.class);
            if (toggle == null) { for (int i = 0; i < group.getChildCount(); i++) walk(group.getChildAt(i)); return; }
            count++;
            boolean extra = child(group, Button.class) != null;
            mark(firstLabel(group), !extra);
            group.setPadding(dp(10), dp(8), dp(12), dp(8));
            // The whole row switches it; a row with a second button keeps its two targets apart.
            if (!extra) { group.setBackground(SettingsUi.pressable(c)); group.setOnClickListener(v -> { if (toggle.isEnabled()) toggle.toggle(); }); }
        } else if (view instanceof CheckBox) {
            count++; pill((CheckBox) view); mark((CheckBox) view, true);
        } else if (view instanceof SettingsUi.RowButton) {
            SettingsUi.RowButton row = (SettingsUi.RowButton) view;
            count++; row.setFlat(true); mark(row, true);
            row.setPadding(dp(10), dp(8), dp(12), dp(8));
            // "Label: value" rows change in place; the others open something.
            if (row.getText().toString().indexOf(": ") < 0) row.setCompoundDrawablesRelativeWithIntrinsicBounds(row.getCompoundDrawablesRelative()[0], null, new IconTile(c, "chev", Hue.APP, 16).bare(), null);
        }
    }

    /** Shows a checkbox as the same pill as a switch, at the end of its row. */
    static void pill(CheckBox box) {
        Context c = box.getContext();
        box.setButtonDrawable(null);
        // Styling again (a theme switch, a dialog that shows) keeps the row's icon.
        box.setCompoundDrawablesRelativeWithIntrinsicBounds(box.getCompoundDrawablesRelative()[0], null, new Toggle(c, true, true), null);
        box.setCompoundDrawablePadding(Theme.dp(c, 12));
        box.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        box.setMinHeight(Theme.dp(c, SettingsUi.rowMinHeight(c)));
        // A sub-option keeps its indent.
        box.setPadding(Math.max(box.getPaddingLeft(), Theme.dp(c, 10)), Theme.dp(c, 8), Theme.dp(c, 12), Theme.dp(c, 8));
        box.setBackground(SettingsUi.pressable(c));
    }

    private void mark(TextView label, boolean explain) {
        if (label == null) return;
        String name = SettingsSearch.cleanName(NewFeatures.plain(label.getText().toString()));
        FeatureIcons.Mark own = ownHue ? FeatureIcons.dialog(name) : null;
        label.setTypeface(Theme.medium()); label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        Object look = label.getTag(SettingsUi.TAG_ICON);
        if (look instanceof Object[]) { IconTile.before(label, new IconTile(c, (String) ((Object[]) look)[0], (Hue) ((Object[]) look)[1], TILE), 12); return; }
        IconTile.before(label, own != null ? new IconTile(c, own.icon, own.hue, TILE) : new IconTile(c, FeatureIcons.row(name, fallback), hue, TILE), 12);
        String hint = explain && this.explain ? SettingsSearch.hint(name) : null;
        if (hint != null) SettingsUi.setHint(label, hint);
    }

    private static <T extends View> T child(ViewGroup group, Class<T> type) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            // A Switch is a Button too; only an exact kind counts as a second button.
            if (type.isInstance(v) && (type != Button.class || !(v instanceof android.widget.CompoundButton))) return type.cast(v);
        }
        return null;
    }
    private static TextView firstLabel(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            if (v instanceof LinearLayout) { TextView inner = firstLabel((ViewGroup) v); if (inner != null) return inner; }
            else if (v instanceof TextView && !(v instanceof Button) && !(v instanceof android.widget.EditText)) return (TextView) v;
        }
        return null;
    }
    private int dp(float x) { return Theme.dp(c, x); }
}
