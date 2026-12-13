package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Walking plans for the open Nearby session. The parent owns the feeds and all child windows. */
final class FieldGuide extends BaseAdapter {
    private final Activity activity;
    private final Context ui;
    private final List<AlertDialog> children;
    private final NearbyFeeds feeds;
    private final NearbyResults search;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Button> budgets = new ArrayList<>();
    private AlertDialog dialog;
    private ListView list;
    private TextView summary, help, empty;
    private Button dust, review;
    private int minutes = 10;
    private boolean bonus;
    private SightingWalk plan;
    private long plannedAt;

    FieldGuide(Activity activity, Context ui, List<AlertDialog> children, NearbyFeeds feeds, NearbyResults search) {
        this.activity = activity; this.ui = ui; this.children = children; this.feeds = feeds; this.search = search;
    }

    void show() {
        LinearLayout root = column();
        root.setPadding(dp(14), dp(6), dp(14), dp(8));
        LinearLayout title = line();
        title.addView(SettingsUi.title(ui, "Plan walk"), flex());
        button(title, "Back", v -> dialog.dismiss()).setLayoutParams(new LinearLayout.LayoutParams(dp(72), -2));
        root.addView(title);
        LinearLayout options = line();
        root.addView(options);
        for (int n : new int[]{5, 10, 20})
            budgets.add(button(options, n + " min", v -> { minutes = n; replan(false); }));
        dust = button(options, "Nearest", v -> { bonus = !bonus; replan(false); });
        summary = SettingsUi.text(ui, "", 15, MapTheme.ink());
        summary.setTypeface(SettingsUi.medium());
        summary.setPadding(dp(4), dp(10), dp(4), dp(3));
        root.addView(summary);
        help = SettingsUi.caption(ui, "");
        help.setPadding(dp(4), 0, dp(4), dp(10));
        root.addView(help);
        list = new ListView(ui);
        list.setDividerHeight(0); list.setAdapter(this);
        list.setOnItemClickListener((parent, row, position, id) -> {
            SightingWalk.Stop stop = ((Holder) row.getTag()).entry;
            NearbyDetails.show(activity, stop.item, plan.session, children, dialog::dismiss);
        });
        empty = SettingsUi.text(ui, "", 14, MapTheme.muted());
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(14), 0, dp(14), 0);
        list.setEmptyView(empty);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout footer = line();
        button(footer, "Replan", v -> replan(false));
        review = button(footer, "Review route", v -> replan(true));
        root.addView(footer);
        dialog = new AlertDialog.Builder(ui).setView(root).create();
        children.add(dialog);
        dialog.setOnDismissListener(d -> { main.removeCallbacksAndMessages(null); children.remove(dialog); });
        dialog.setOnShowListener(d -> {
            MapTheme.fullScreen(dialog); MapTheme.style(root);
            help.setTextColor(MapTheme.muted()); empty.setTextColor(MapTheme.muted());
            replan(false);
            tick();
        });
        dialog.show();
    }

    private void tick() {
        if (!dialog.isShowing()) return;
        notifyDataSetChanged();
        main.postDelayed(this::tick, 1000);
    }

    private void replan(boolean open) {
        NearbyController.View view = feeds.refresh();
        long now = System.currentTimeMillis();
        List<NearbyItem> rows = search.select(feeds.shown(view), feeds::speciesName, now);
        SightingWalk next = new SightingWalk(view, rows, Control.engine.latitude, Control.engine.longitude,
            Control.engine.speedKmh, minutes, bonus, now);
        boolean unchanged = open && next.sameStops(plan);
        plan = next; plannedAt = now;
        dust.setText(bonus ? "By dust" : "Nearest");
        dust.setContentDescription("Order by " + (bonus ? "estimated Stardust per second" : "nearest") + ". Tap to switch.");
        mark(dust, bonus);
        for (Button b : budgets) mark(b, (minutes + " min").contentEquals(b.getText()));
        int count = plan.stops.size();
        summary.setText(count + (count == 1 ? " stop" : " stops") + "  ·  " + NearbyFeeds.distance(plan.meters)
            + "  ·  " + NearbyFeeds.countdown(plan.seconds * 1000L) + (plan.bonus > 0 ? "  ·  ~+" + plan.bonus + " dust" : ""));
        help.setText(String.format(Locale.US, "%.1f km/h · %ds per stop · straight lines. ", plan.speed, SightingWalk.STOP_SECONDS)
            + "Checks sightings again at route start.");
        empty.setText(plan.speed <= 0 ? "Set a walking speed above zero first."
            : "No matching Pokémon fit.\n" + plan.uncertain + " uncertain  ·  " + plan.late + " expire early  ·  " + plan.distant + " too far");
        review.setEnabled(count > 0);
        review.setAlpha(count > 0 ? 1f : 0.45f);
        notifyDataSetChanged(); list.setSelection(0);
        if (unchanged && count > 0) map();
        else if (open) Toast.makeText(activity,"Sightings or speed changed. Check the new plan.",Toast.LENGTH_SHORT).show();
    }

    private void map() {
        try {
            NearbyDetails.track(children, WorldMapDialog.showGuide(activity, null, plan));
        } catch (RuntimeException failure) { Toast.makeText(activity,"Couldn’t open the map.",Toast.LENGTH_SHORT).show(); }
    }

    public int getCount() { return plan == null ? 0 : plan.stops.size(); }
    public SightingWalk.Stop getItem(int i) { return plan.stops.get(i); }
    public long getItemId(int i) { return i; }

    public View getView(int i, View recycled, ViewGroup parent) {
        Holder h = recycled == null ? new Holder() : (Holder) recycled.getTag();
        h.entry = getItem(i);
        SightingWalk.Stop s = h.entry;
        int dex = s.item.dexId();
        long remaining = s.item.endsAt(plannedAt) - System.currentTimeMillis();
        boolean late = remaining <= (s.arrival + SightingWalk.STOP_SECONDS) * 1000L;
        h.tag.setText(late ? "Too late" : "ETA " + NearbyFeeds.countdown(s.arrival * 1000L));
        h.tag.setTextColor(late ? SettingsUi.warn() : MapTheme.accent());
        h.detail.setText(NearbyFeeds.distance(s.leg) + "  ·  " + (s.item.inGame() ? "Game" : "Feed")
            + (remaining > 0 ? "  ·  leaves in " + NearbyFeeds.countdown(remaining) : "  ·  expired"));
        h.title.setText((i + 1) + ". " + feeds.speciesName(dex));
        h.sprite.setImageBitmap(feeds.sprite(dex));
        h.extra.setVisibility(CatchDust.bonus(dex) > 0 ? View.VISIBLE : View.GONE);
        h.extra.setText(CatchDust.label(dex));
        return h.row;
    }

    private final class Holder {
        final LinearLayout row = line();
        final ImageView sprite = new ImageView(ui);
        final TextView title = SettingsUi.text(ui, "", 16, MapTheme.ink());
        final TextView tag = SettingsUi.text(ui, "", 13, MapTheme.accent());
        final TextView detail = SettingsUi.text(ui, "", 13, MapTheme.muted());
        final TextView extra = SettingsUi.text(ui, "", 13, MapTheme.accent());
        SightingWalk.Stop entry;
        Holder() {
            row.setTag(this); row.setPadding(0, dp(10), dp(4), dp(10));
            row.addView(sprite, dp(46), dp(46));
            LinearLayout body = column(), top = line();
            body.setPadding(dp(10), 0, 0, 0);
            title.setTypeface(SettingsUi.medium()); tag.setTypeface(SettingsUi.medium());
            top.addView(title, flex()); top.addView(tag);
            body.addView(top); body.addView(detail); body.addView(extra);
            row.addView(body, flex());
        }
    }

    private LinearLayout line() { LinearLayout r = new LinearLayout(ui); r.setGravity(Gravity.CENTER_VERTICAL); return r; }
    private LinearLayout column() { LinearLayout c = new LinearLayout(ui); c.setOrientation(LinearLayout.VERTICAL); return c; }
    private LinearLayout.LayoutParams flex() { return new LinearLayout.LayoutParams(0, -2, 1); }
    private int dp(float value) { return MapTheme.dp(ui, value); }
    private Button button(LinearLayout row, String text, View.OnClickListener action) {
        Button b = new Button(ui); b.setText(text); b.setTextSize(13); b.setAllCaps(false);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinimumHeight(dp(48)); b.setPadding(dp(3),0,dp(3),0);
        b.setOnClickListener(action); row.addView(b, flex()); return b;
    }
    private void mark(Button b, boolean on) {
        b.setSelected(on); b.setTextColor(on ? MapTheme.accent() : MapTheme.muted());
        b.setBackground(on ? SettingsUi.accentPill(ui) : MapTheme.buttonBackground(ui));
    }
}
