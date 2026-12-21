package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** The start guide: three short steps. It opens once, the first time the game map shows, and from App settings. */
final class WelcomeDialog {
    private WelcomeDialog() {}
    private static final int STEPS = 3;

    static void show(Activity activity, Runnable changed) {
        Context ui = Theme.wrap(activity);
        new Guide(ui, changed).open();
    }

    private static final class Guide {
        private final Context c; private final Runnable changed;
        private final FrameLayout page;
        private final LinearLayout root, dots;
        private final Button back, next;
        private final TextView title, sub;
        private AlertDialog dialog;
        private int step;

        Guide(Context c, Runnable changed) {
            this.c = c; this.changed = changed;
            root = new LinearLayout(c); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(20), dp(20), dp(20), dp(16));
            dots = new LinearLayout(c); root.addView(dots, new LinearLayout.LayoutParams(-1, dp(4)));
            for (int i = 0; i < STEPS; i++) {
                View dot = new View(c); LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f); if (i > 0) lp.leftMargin = dp(6);
                dots.addView(dot, lp);
            }
            title = SettingsUi.title(c, ""); title.setPadding(0, dp(18), 0, 0); root.addView(title);
            sub = SettingsUi.caption(c, ""); sub.setPadding(0, dp(6), 0, dp(12)); root.addView(sub);
            page = new FrameLayout(c);
            ScrollView scroll = new ScrollView(c); scroll.setVerticalScrollBarEnabled(false); scroll.addView(page);
            root.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1f));
            LinearLayout actions = new LinearLayout(c); LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2); al.topMargin = dp(16); root.addView(actions, al);
            back = action("", false); next = action("", true);
            actions.addView(back, new LinearLayout.LayoutParams(0, dp(Theme.Size.PILL_HEIGHT_DP), 1f));
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, dp(Theme.Size.PILL_HEIGHT_DP), 1.4f); nl.leftMargin = dp(10); actions.addView(next, nl);
            back.setOnClickListener(v -> { if (step == 0) dialog.dismiss(); else go(step - 1); });
            next.setOnClickListener(v -> { if (step == STEPS - 1) dialog.dismiss(); else go(step + 1); });
        }

        void open() {
            dialog = new AlertDialog.Builder(c).setView(root).create();
            dialog.setCanceledOnTouchOutside(false);
            dialog.setOnShowListener(d -> Theme.card(dialog));
            dialog.setOnDismissListener(d -> { RailSettings.setWelcomed(); changed.run(); });
            go(0); dialog.show();
        }

        private void go(int to) {
            step = to;
            for (int i = 0; i < STEPS; i++) dots.getChildAt(i).setBackground(SettingsUi.rounded(c, i <= step ? Theme.accent() : Theme.border(), 2));
            back.setText(step == 0 ? "Skip" : "Back"); next.setText(step == STEPS - 1 ? "Done" : "Next");
            LinearLayout body = new LinearLayout(c); body.setOrientation(LinearLayout.VERTICAL);
            if (step == 0) meet(body); else if (step == 1) play(body); else buttons(body);
            page.removeAllViews(); page.addView(body, new FrameLayout.LayoutParams(-1, -2));
            body.setAlpha(0); body.animate().alpha(1).setDuration(160).start();
        }

        private void meet(LinearLayout body) {
            title.setText("Meet the R button"); sub.setText("Everything starts from the round R on the map.");
            info(body, "play", Hue.AUTO, "Tap", "Shows or hides the map buttons.");
            info(body, "grid", Hue.MOVE, "Hold", "Opens the dock: what runs now, quick switches and settings.");
            info(body, "curve", Hue.EXPLORE, "Drag", "Moves R. The buttons follow it.");
            info(body, "more", Hue.CATCH, "Hold any other button", "Shows its options.");
        }

        private void play(LinearLayout body) {
            title.setText("What should it do for you?"); sub.setText("You can change all of this later.");
            flip(body, "ball", Hue.CATCH, "Auto throw", "Throws the ball when an encounter opens.", Control.autoThrow(), on -> Control.setAutoThrow(on));
            flip(body, "spin", Hue.EXPLORE, "Autopilot", "Spins stops and catches on the map as you move.", Control.vgpEnabled(), on -> { if (on != Control.vgpEnabled()) Control.toggleAutopilot(); });
            flip(body, "sword", Hue.BATTLE, "Auto battle", "Picks counters and dodges in battles.", Control.smartBattle(), on -> Control.setSmartBattle(on));
            flip(body, "moon", Hue.APP, "Dark theme", "Dark buttons and pages.", Theme.dark(), on -> { Control.setDarkTheme(on); repaint(); });
        }

        private void buttons(LinearLayout body) {
            title.setText("Choose your buttons"); sub.setText("Tap a button to hide or show it. Hidden ones stay in the dock.");
            LinearLayout line = null;
            for (int id = 0; id < RailSettings.COUNT; id++) {
                if (id % 4 == 0) { line = new LinearLayout(c); line.setPadding(0, 0, 0, dp(8)); body.addView(line); }
                line.addView(tile(id), new LinearLayout.LayoutParams(0, -2, 1f));
            }
            for (int i = RailSettings.COUNT % 4; i > 0 && i < 4; i++) line.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
            flip(body, "clipboard", Hue.APP, "Show names", "A name next to each button. Turn it off when you know the icons.", RailSettings.labels(), on -> { RailSettings.setLabels(on); changed.run(); });
        }

        private View tile(int id) {
            LinearLayout t = new LinearLayout(c); t.setOrientation(LinearLayout.VERTICAL); t.setGravity(Gravity.CENTER_HORIZONTAL);
            t.setPadding(dp(2), dp(8), dp(2), dp(8)); t.setBackground(Theme.rowRipple(c)); t.setClickable(true); t.setFocusable(true);
            View icon = new View(c); t.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(44)));
            TextView name = SettingsUi.text(c, RailSettings.NAMES[id], 12, Theme.ink()); name.setGravity(Gravity.CENTER_HORIZONTAL); name.setPadding(0, dp(6), 0, 0); t.addView(name);
            Runnable paint = () -> {
                boolean on = RailSettings.visible(id);
                IconTile look = new IconTile(c, RailSettings.ICONS[id], RailSettings.HUES[id], 44).round(); if (on) look.solid();
                icon.setBackground(look); t.setAlpha(on ? 1f : .45f);
                t.setContentDescription(RailSettings.NAMES[id] + (on ? ", shown" : ", hidden"));
            };
            paint.run();
            t.setOnClickListener(v -> { RailSettings.setVisible(id, !RailSettings.visible(id)); paint.run(); changed.run(); });
            return t;
        }

        private void repaint() { Theme.card(dialog); title.setTextColor(Theme.ink()); sub.setTextColor(Theme.muted()); paint(back, false); paint(next, true); changed.run(); go(step); }

        private interface Set { void to(boolean on); }
        private void flip(LinearLayout body, String icon, Hue hue, String name, String text, boolean now, Set set) {
            LinearLayout row = info(body, icon, hue, name, text);
            Switch s = new Switch(c); Theme.styleSwitch(s); s.setChecked(now); s.setContentDescription(name);
            row.addView(s, new LinearLayout.LayoutParams(-2, -2));
            row.setBackground(Theme.rowRipple(c)); row.setOnClickListener(v -> s.toggle());
            s.setOnCheckedChangeListener((v, on) -> set.to(on));
        }
        private LinearLayout info(LinearLayout body, String icon, Hue hue, String name, String text) {
            LinearLayout row = new LinearLayout(c); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(0, dp(9), 0, dp(9));
            row.addView(IconTile.view(c, new IconTile(c, icon, hue, 40)), new LinearLayout.LayoutParams(dp(40), dp(40)));
            LinearLayout words = new LinearLayout(c); words.setOrientation(LinearLayout.VERTICAL); words.setPadding(dp(14), 0, dp(10), 0);
            TextView head = SettingsUi.text(c, name, (int) Theme.TYPE_BODY, Theme.ink()); head.setTypeface(Theme.medium()); words.addView(head);
            words.addView(SettingsUi.caption(c, text)); row.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
            body.addView(row, new LinearLayout.LayoutParams(-1, -2)); return row;
        }
        private Button action(String text, boolean primary) { Button b = new Button(c); b.setText(text); b.setAllCaps(false); b.setStateListAnimator(null); paint(b, primary); return b; }
        private void paint(Button b, boolean primary) {
            b.setBackground(primary ? Theme.primaryPill(c) : Theme.secondaryPill(c)); b.setTextColor(primary ? Theme.accentInk() : Theme.ink()); b.setTypeface(Theme.medium()); b.setTextSize(Theme.TYPE_BODY);
        }
        private int dp(float x) { return Theme.dp(c, x); }
    }
}
