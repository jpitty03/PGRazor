package dev.pgrazor;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The look of a task dialog: Start or Stop at the right of the title, a card with the status that stays at the
 * top while the rest scrolls, then options with icons and pills, quiet help text and coloured headings. Call {@link #dress} once, after
 * {@link Theme#style}, when the dialog shows.
 */
final class TaskForm {
    private TaskForm() {}
    /** Tag for a part that a dialog fills and styles itself. */
    static final String OWN = "task-form-own";
    /** In a shorter window the card scrolls with the rest, to leave room for the options. */
    private static final int PIN_MIN_HEIGHT_DP = 420;

    /** {@code title} is the dialog's title: it gives the icon and colour. {@code status} may be null. */
    static void dress(LinearLayout body, String title, TextView status, Button... actions) {
        Context c = body.getContext();
        FeatureIcons.Mark known = FeatureIcons.dialog(title);
        FeatureIcons.Mark mark = known == null ? new FeatureIcons.Mark("play", Hue.AUTO) : known;
        actions = header(c, body, actions);
        if (status != null || actions.length > 0) card(c, body, mark, status, actions);
        children(c, body, mark);
    }

    private static void children(Context c, ViewGroup g, FeatureIcons.Mark mark) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i), next = i + 1 < g.getChildCount() ? g.getChildAt(i + 1) : null;
            boolean explained = v instanceof CheckBox && next != null && next.getClass() == TextView.class && !bold((TextView) next);
            dress(c, v, mark, !explained);
            // Help text after a switch sits under that switch's name.
            if (explained && next.getTag() != OWN) next.setPadding(Theme.dp(c, 52), 0, Theme.dp(c, 60), Theme.dp(c, 10));
        }
    }
    private static boolean bold(TextView t) { return t.getTypeface() != null && t.getTypeface().isBold(); }

    private static void dress(Context c, View v, FeatureIcons.Mark mark, boolean hints) {
        if (v.getTag() == OWN || v instanceof EditText) return;
        if (v instanceof Stepper) {
            Stepper s = (Stepper) v; String name = String.valueOf(s.getTag(SettingsUi.TAG_SEARCH_ROW));
            s.icon(FeatureIcons.row(name, mark.icon), mark.hue); if (hints) s.hint(SettingsSearch.hint(name)); return;
        }
        if (v instanceof CheckBox || v instanceof SettingsUi.RowButton) {
            SettingRows.option(c, (TextView) v, mark.icon, mark.hue, hints);
        } else if (v instanceof Button) {
            if (!(v instanceof CompoundButton)) action((Button) v);
        } else if (v instanceof TextView) {
            TextView t = (TextView) v;
            if (t.getTag(SettingsUi.TAG_TINT) != null) return;
            if (bold(t)) SettingsUi.asSubhead(t, mark.hue);
            else SettingsUi.asNote(t);
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) if (g.getChildAt(i) instanceof android.widget.Switch) { SettingRows.decorate(c, g, mark.icon, mark.hue); return; }
            children(c, g, mark);
        }
    }

    /**
     * Moves Start and Stop to the right of the dialog's title and shows the one that can be used now.
     * Returns the buttons that stay in the card: all of them when the dialog has no platform title.
     */
    private static Button[] header(Context c, LinearLayout body, Button[] actions) {
        int id = c.getResources().getIdentifier("alertTitle", "id", "android");
        View title = id == 0 ? null : body.getRootView().findViewById(id);
        if (title == null || !(title.getParent() instanceof LinearLayout) || !(title.getLayoutParams() instanceof LinearLayout.LayoutParams)) return actions;
        LinearLayout bar = (LinearLayout) title.getParent();
        if (bar.getOrientation() != LinearLayout.HORIZONTAL) return actions;
        java.util.List<Button> rest = new java.util.ArrayList<>();
        Button start = null, stop = null;
        for (Button b : actions) {
            String text = b.getText().toString();
            if (start == null && text.startsWith("Start")) start = b;
            else if (stop == null && text.startsWith("Stop")) stop = b;
            else rest.add(b);
        }
        if (start == null && stop == null) return actions;
        LinearLayout.LayoutParams tp = (LinearLayout.LayoutParams) title.getLayoutParams();
        tp.width = 0; tp.weight = 1f; title.setLayoutParams(tp);
        bar.setBaselineAligned(false); bar.setClipToPadding(false);
        for (Button b : new Button[]{start, stop}) {
            if (b == null) continue;
            ((ViewGroup) b.getParent()).removeView(b); paint(b);
            b.setSingleLine(true); b.setMinWidth(Theme.dp(c, 84)); b.setMinimumWidth(Theme.dp(c, 84));
            b.setMinHeight(0); b.setMinimumHeight(0); b.setPadding(Theme.dp(c, 16), 0, Theme.dp(c, 16), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Theme.dp(c, 40));
            lp.gravity = Gravity.CENTER_VERTICAL; lp.leftMargin = Theme.dp(c, 10); lp.bottomMargin = Theme.dp(c, 4);
            bar.addView(b, lp);
        }
        if (stop != null) {
            // The dialogs only enable and disable their buttons; what shows follows from that.
            final Button go = start, halt = stop;
            Runnable sync = () -> {
                boolean busy = halt.isEnabled();
                int on = busy ? View.VISIBLE : View.GONE, off = busy ? View.GONE : View.VISIBLE;
                if (halt.getVisibility() != on) halt.setVisibility(on);
                if (go != null && go.getVisibility() != off) go.setVisibility(off);
            };
            sync.run();
            bar.getViewTreeObserver().addOnPreDrawListener(() -> { sync.run(); return true; });
        }
        return rest.toArray(new Button[0]);
    }

    /** Moves the status and the actions into one card. It stays above the scrolling part, always in reach. */
    private static void card(Context c, LinearLayout body, FeatureIcons.Mark mark, TextView status, Button[] actions) {
        int at = 0;
        while (at < body.getChildCount() && intro(body.getChildAt(at), status)) at++;
        LinearLayout card = new LinearLayout(c); card.setOrientation(LinearLayout.VERTICAL); card.setTag(OWN);
        int pad = Theme.dp(c, 12); card.setPadding(pad, pad, pad, pad);
        card.setBackground(SettingsUi.cardBackground(c));
        if (status != null) {
            body.removeView(status);
            status.setTextColor(Theme.ink()); status.setTextSize(Theme.TYPE_BODY); status.setPadding(0, 0, 0, 0);
            status.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            IconTile.before(status, new IconTile(c, mark.icon, mark.hue, 34), 12);
            card.addView(status, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout row = null;
        for (Button b : actions) {
            body.removeView(b); paint(b);
            // Two short actions share a line; a longer one gets its own.
            boolean shared = b.getText().length() <= 14;
            if (row == null || !shared) {
                row = new LinearLayout(c); card.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Theme.dp(c, 40), 1f);
            lp.topMargin = card.getChildCount() == 1 ? 0 : Theme.dp(c, 10);  // on the button, so a hidden one takes no room
            if (row.getChildCount() > 0) lp.leftMargin = Theme.dp(c, 8);
            row.addView(b, lp);
            if (!shared) row = null;
        }
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = Theme.dp(c, 6); cp.bottomMargin = Theme.dp(c, 10);
        if (!pin(c, body, card)) body.addView(card, Math.min(at, body.getChildCount()), cp);
    }
    /** Puts the card above the scroll view of {@code body}. False when there is none, or when the window is too short. */
    private static boolean pin(Context c, LinearLayout body, View card) {
        if (!(body.getParent() instanceof ScrollView) || !(body.getParent().getParent() instanceof ViewGroup)) return false;
        if (c.getResources().getConfiguration().screenHeightDp < PIN_MIN_HEIGHT_DP) return false;
        ScrollView scroll = (ScrollView) body.getParent();
        ViewGroup holder = (ViewGroup) scroll.getParent();
        int at = holder.indexOfChild(scroll);
        ViewGroup.LayoutParams place = scroll.getLayoutParams();
        holder.removeView(scroll);
        LinearLayout column = new LinearLayout(c); column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.setMargins(body.getPaddingLeft(), Theme.dp(c, 6), body.getPaddingRight(), Theme.dp(c, 6));
        column.addView(card, cp);
        // The scroll view gives up height first, so the card is never cut.
        column.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1f));
        body.setPadding(body.getPaddingLeft(), Theme.dp(c, 6), body.getPaddingRight(), body.getPaddingBottom());
        scroll.setVerticalFadingEdgeEnabled(true); scroll.setFadingEdgeLength(Theme.dp(c, 18));
        holder.addView(column, at, place);
        return true;
    }
    private static boolean intro(View v, TextView status) {
        if (v == status || v instanceof EditText || v instanceof Button) return false;
        return v instanceof TextView || v.getTag() == null && v instanceof LinearLayout && ((LinearLayout) v).getOrientation() == LinearLayout.HORIZONTAL;
    }

    /** Start in the accent fill, Stop in the warning colour, by the button's own word. */
    static void action(Button b) {
        String text = b.getText().toString();
        if (text.startsWith("Stop") || text.startsWith("Start")) paint(b);
    }
    private static void paint(Button b) {
        String text = b.getText().toString();
        boolean stop = text.startsWith("Stop"), start = text.startsWith("Start");
        if (!stop && !start) {
            GradientDrawable plain = new GradientDrawable(); plain.setCornerRadius(Theme.dp(b.getContext(), Theme.RADIUS_CONTROL)); plain.setColor(Theme.raised());
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()), plain, null)); return;
        }
        Context c = b.getContext();
        int on = start ? Theme.accentFill() : (Theme.danger() & 0x00ffffff) | 0x26000000;
        GradientDrawable fill = new GradientDrawable(); fill.setCornerRadius(Theme.dp(c, Theme.RADIUS_CONTROL));
        fill.setColor(states(Theme.raised(), on));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(start ? Theme.inkRipple() : Theme.rippleColor()), fill, null));
        b.setTextColor(states(Theme.faint(), start ? Theme.accentInk() : Theme.danger()));
    }
    private static ColorStateList states(int disabled, int enabled) {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}}, new int[]{disabled, enabled});
    }
}
