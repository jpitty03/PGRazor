package dev.pgrazor;

import android.content.Context;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Full-screen Shiny Sniper settings. Only the body scrolls, so Stop stays accessible. */
final class SniperPanel extends LinearLayout {
    final ScrollView scroll;
    final LinearLayout body, sources;
    final TextView action;
    SniperAction displayed = SniperAction.WAIT;
    final MenuIcon close;
    final CheckBox shared;
    final TextView sourceStatus;
    final TextView history;
    private final TextView state, message, sourceCount;
    private final SettingsUi.Dot dot;
    private final LinearLayout stats;
    private final TextView[] counters = new TextView[3];
    private final Context ui;
    private int expanded;

    SniperPanel(Context context, int expanded) {
        super(context);
        ui = context;
        this.expanded = expanded;
        int height = ui.getResources().getConfiguration().screenHeightDp;
        boolean compact = height > 0 && height < 480;
        setOrientation(VERTICAL);
        int gutter = dp(SettingsUi.gutter(ui));
        setPadding(gutter, 0, gutter, 0);

        LinearLayout header = row(52);
        TextView title = label("Shiny Sniper", 21, Theme.ink());
        title.setTypeface(Theme.medium());
        header.addView(title, weighted());
        close = new MenuIcon(ui, MenuIcon.CLOSE);
        close.setPadding(dp(13), dp(13), dp(13), dp(13));
        close.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        close.setContentDescription("Close Shiny Sniper");
        pressable(close);
        header.addView(close, dp(48), dp(48));
        addView(header);

        LinearLayout summary = column();
        summary.setBackground(SettingsUi.cardBackground(ui));
        summary.setPadding(dp(14), dp(4), dp(8), dp(4));
        LinearLayout top = row(52);
        dot = new SettingsUi.Dot(ui, Theme.muted());
        top.addView(dot, dp(9), dp(9));
        state = label("", 16, Theme.ink());
        state.setTypeface(Theme.medium());
        state.setPadding(dp(8), 0, dp(6), 0);
        top.addView(state, weighted());
        action = label("", 15, Theme.ink());
        action.setTypeface(Theme.medium());
        action.setGravity(Gravity.CENTER);
        action.setMinWidth(dp(96));
        action.setMaxWidth(dp(168));
        action.setMinHeight(dp(46));
        action.setPadding(dp(16), dp(6), dp(16), dp(6));
        action.setFocusable(true);
        top.addView(action, new LayoutParams(-2, -2));
        summary.addView(top);
        stats = row(44);
        String[] captions = {"Checked", "Shiny", "Caught"};
        for (int i = 0; i < counters.length; i++) {
            LinearLayout cell = column();
            counters[i] = label("0", 18, Theme.ink());
            counters[i].setTypeface(Theme.medium());
            counters[i].setGravity(Gravity.CENTER);
            cell.addView(counters[i]);
            TextView caption = label(captions[i], 12, Theme.muted());
            caption.setGravity(Gravity.CENTER);
            cell.addView(caption);
            stats.addView(cell, weighted());
        }
        stats.setPadding(0, dp(4), 0, dp(8));
        message = label("", 13, Theme.muted());
        message.setPadding(0, 0, dp(6), dp(8));
        message.setMaxLines(2);
        message.setEllipsize(TextUtils.TruncateAt.END);
        addView(summary);
        body = column();
        body.setPadding(0, 0, 0, dp(18));
        scroll = new ScrollView(ui);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(body);
        addView(scroll, new LayoutParams(-1, 0, 1));
        LinearLayout details = compact ? body : summary;
        details.addView(stats);
        details.addView(message);
        sources = card();
        shared = new CheckBox(ui);
        sourceCount = label("", 13, Theme.muted());
        sourceStatus = note("");
        history = note("");
    }

    int expanded() { return expanded; }

    private int dp(int value) { return Theme.dp(ui, value); }
    private LayoutParams weighted() { return new LayoutParams(0, -2, 1f); }
    private TextView label(String text, int size, int color) { return SettingsUi.text(ui, text, size, color); }
    private LinearLayout column() {
        LinearLayout view = new LinearLayout(ui);
        view.setOrientation(VERTICAL);
        return view;
    }
    private LinearLayout row(int height) {
        LinearLayout line = new LinearLayout(ui);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(dp(height));
        return line;
    }
    private void pressable(View view) {
        view.setFocusable(true);
        view.setBackground(SettingsUi.pressable(ui));
    }
    private LinearLayout card() {
        LinearLayout card = column();
        card.setBackground(SettingsUi.cardBackground(ui));
        card.setShowDividers(SHOW_DIVIDER_MIDDLE);
        card.setDividerDrawable(SettingsUi.hairline(ui));
        card.setDividerPadding(dp(14));
        return card;
    }
    private LinearLayout heading(String title) {
        LinearLayout line = row(42);
        line.setPadding(dp(2), dp(12), dp(4), dp(6));
        TextView text = SettingsUi.sectionLabel(ui, title);
        if (android.os.Build.VERSION.SDK_INT >= 28) text.setAccessibilityHeading(true);
        line.addView(text, weighted());
        body.addView(line);
        return line;
    }
    LinearLayout group(String title) {
        heading(title);
        LinearLayout card = card();
        body.addView(card);
        return card;
    }

    LinearLayout fold(String title, int bit) {
        LinearLayout card = card();
        LayoutParams params = new LayoutParams(-1, -2);
        params.topMargin = dp(12);
        body.addView(card, params);
        LinearLayout header = row(50);
        header.setPadding(dp(14), 0, dp(14), 0);
        header.addView(label(title, 15, Theme.ink()), weighted());
        SettingsUi.Chevron chevron = new SettingsUi.Chevron(ui);
        header.addView(chevron, dp(20), dp(20));
        card.addView(header);
        LinearLayout content = column();
        card.addView(content);
        Runnable render = () -> {
            chevron.open = (expanded & bit) != 0;
            chevron.invalidate();
            content.setVisibility(chevron.open ? VISIBLE : GONE);
            header.setContentDescription(title + (chevron.open ? ", expanded" : ", collapsed"));
        };
        pressable(header);
        header.setOnClickListener(v -> {
            expanded ^= bit;
            render.run();
            if (chevron.open) scroll.post(() -> {
                if (!chevron.open) return;
                int overflow = card.getBottom() + dp(12) - scroll.getHeight();
                if (overflow > scroll.getScrollY()) scroll.smoothScrollTo(0, Math.min(card.getTop(), overflow));
            });
        });
        render.run();
        return content;
    }

    final class Link extends LinearLayout {
        private final TextView value;
        Link(String title) {
            super(ui);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(48));
            setPadding(dp(14), dp(8), dp(12), dp(8));
            addView(label(title, 15, Theme.ink()), new LayoutParams(0, -2, 1f));
            value = label("", 14, Theme.accent());
            value.setGravity(Gravity.END);
            value.setMaxWidth(dp(175));
            value.setPadding(dp(6), 0, dp(4), 0);
            addView(value, new LayoutParams(-2, -2));
            addView(new SettingsUi.Chevron(ui), dp(18), dp(18));
            pressable(this);
        }
        void value(String text) { update(value, text); }
    }
    Link link(LinearLayout parent, String title, String value) {
        Link link = new Link(title);
        link.value(value);
        parent.addView(link);
        return link;
    }

    Switch toggle(LinearLayout parent, String title, boolean checked, Consumer<Boolean> changed) {
        LinearLayout line = row(48);
        line.setPadding(dp(14), dp(4), dp(12), dp(4));
        line.addView(label(title, 15, Theme.ink()), weighted());
        Switch sw = new Switch(ui);
        sw.setContentDescription(title);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((v, on) -> changed.accept(on));
        line.addView(sw, new LayoutParams(-2, -2));
        line.setBackground(SettingsUi.pressable(ui));
        line.setOnClickListener(v -> sw.toggle());
        parent.addView(line);
        return sw;
    }

    void options(LinearLayout parent, String title, String[] labels, int selected, IntConsumer changed) {
        LinearLayout block = column();
        block.setPadding(dp(14), dp(10), dp(14), dp(10));
        block.addView(label(title, 14, Theme.muted()));
        LinearLayout choices = row(46);
        choices.setPadding(dp(3), dp(3), dp(3), dp(3));
        choices.setBackground(SettingsUi.rounded(ui, Theme.raised(), 12));
        LayoutParams params = new LayoutParams(-1, -2);
        params.topMargin = dp(6);
        block.addView(choices, params);
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            TextView button = label(labels[i], 14, Theme.ink());
            button.setGravity(Gravity.CENTER);
            button.setTypeface(Theme.medium());
            button.setContentDescription(title + ", " + labels[i]);
            button.setFocusable(true);
            button.setMinHeight(dp(42));
            button.setOnClickListener(v -> {
                if (button.isSelected()) return;
                select(choices, index);
                changed.accept(index);
            });
            choices.addView(button, weighted());
        }
        select(choices, selected);
        parent.addView(block);
    }

    private void select(LinearLayout choices, int selected) {
        for (int i = 0; i < choices.getChildCount(); i++) {
            TextView option = (TextView) choices.getChildAt(i);
            boolean active = i == selected;
            option.setSelected(active);
            option.setTextColor(active ? Color.WHITE : Theme.ink());
            option.setBackground(active ? Theme.primaryPill(ui) : SettingsUi.pressable(ui));
        }
    }

    TextView note(String text) {
        TextView note = label(text, 13, Theme.muted());
        note.setPadding(dp(14), dp(10), dp(14), dp(10));
        return note;
    }

    void addSources() {
        heading("Sources").addView(sourceCount, new LayoutParams(-2, -2));
        body.addView(sources);
        body.addView(sourceStatus);
    }

    // The module owns the controls, their listeners and the availability of each option.
    void styleSources() {
        for (int i = 0; i < sources.getChildCount(); i++) {
            View child = sources.getChildAt(i);
            if (!(child instanceof TextView)) continue;
            TextView text = (TextView) child;
            text.setTextColor(child instanceof CompoundButton ? Theme.ink() : Theme.muted());
            text.setTextSize(child instanceof CompoundButton ? 15 : 13);
            text.setMinHeight(dp(48));
            text.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            text.setPadding(dp(10), dp(6), dp(12), dp(6));
            if (child instanceof CheckBox) {
                Theme.styleCompound((CheckBox) child);
                if (!child.hasOnClickListeners()) child.setOnClickListener(v -> updateSources());
            } else if (child instanceof Button) {
                text.setTextColor(Theme.accent());
                text.setAllCaps(false);
                text.setStateListAnimator(null);
                text.setElevation(0);
                pressable(text);
            }
        }
        updateSources();
    }

    void updateSources() {
        int count = 0;
        for (int i = 0; i < sources.getChildCount(); i++) {
            View child = sources.getChildAt(i);
            if (child instanceof CompoundButton) {
                if (((CompoundButton) child).isChecked()) count++;
            } else if (child instanceof Button) child.setVisibility(child.isEnabled() ? VISIBLE : GONE);
        }
        update(sourceCount, count + " enabled");
    }

    private static void update(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }
    static void showNote(TextView view, String text) {
        update(view, text);
        view.setVisibility(text.isEmpty() ? GONE : VISIBLE);
    }

    void refresh(boolean running, boolean pending, DiscordState discord, String detail, int checked, int shiny, int caught) {
        displayed = SniperAction.forState(running || pending, discord);
        boolean stop = displayed == SniperAction.STOP;
        boolean signIn = displayed == SniperAction.SIGN_IN || displayed == SniperAction.WAIT;
        String button = stop ? "Stop" : signIn ? discord.action : "Start";
        if (!button.contentEquals(action.getText())) {
            action.setText(button);
            action.setTextColor(stop ? (Theme.dark() ? Color.BLACK : Color.WHITE) : Color.WHITE);
            action.setBackground(stop ? SettingsUi.ripple(SettingsUi.rounded(ui, Theme.danger(), 14)) : Theme.primaryPill(ui));
        }
        action.setEnabled(displayed != SniperAction.WAIT);
        update(state, running ? "Running" : pending ? "Paused" : "Stopped");
        dot.setColor(running ? Theme.success() : pending ? Theme.warn() : Theme.muted());
        stats.setVisibility(stop || checked + shiny + caught > 0 ? VISIBLE : GONE);
        update(counters[0], Integer.toString(checked));
        update(counters[1], Integer.toString(shiny));
        update(counters[2], Integer.toString(caught));
        message.setTextColor(stop || (signIn && discord != DiscordState.RETRY) ? Theme.muted() : Theme.warn());
        showNote(message, detail);
    }
}
