package dev.pgrazor;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.Date;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Shared stop details. Keep travel actions outside the scrollable area on short screens. */
final class RocketStopView extends ScrollView {
    private final LinearLayout content, grid;
    private final TextView opponent, timer, legend, notice, retrieved, location;
    private final LiveFeedIcons icons;
    private RocketLineups.Snapshot snapshot;
    private RocketCatches catches;
    private String opponentKey;
    private int columns = 3;

    RocketStopView(Context context) {
        super(context);
        icons = new LiveFeedIcons(context);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(4), dp(10), dp(4), dp(6));
        addView(content, MATCH_PARENT, WRAP_CONTENT);

        LinearLayout heading = row();
        opponent = label("", 17, Theme.ink());
        opponent.setTypeface(Theme.medium());
        opponent.setPadding(0, 0, dp(8), 0);
        heading.addView(opponent, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        timer = label("", 13, Theme.accent());
        timer.setTypeface(Theme.medium());
        timer.setBackground(Theme.shape(context, Theme.accentSoft(), 0, 16));
        timer.setPadding(dp(10), dp(5), dp(10), dp(5));
        heading.addView(timer);

        LinearLayout caption = row();
        caption.setPadding(0, dp(14), 0, dp(4));
        TextView title = label("Possible catches", 14, Theme.ink());
        title.setTypeface(Theme.medium());
        title.setPadding(0, 0, dp(6), 0);
        caption.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        legend = label("✨ Can be shiny", 13, Theme.muted());
        caption.addView(legend);
        notice = label("", 14, Theme.warn());
        notice.setPadding(0, dp(4), 0, dp(6));
        content.addView(notice);
        grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        content.addView(grid, MATCH_PARENT, WRAP_CONTENT);
        View divider = new View(context);
        divider.setBackgroundColor(Theme.border());
        LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(MATCH_PARENT, dp(1));
        rule.setMargins(0, dp(12), 0, dp(10));
        content.addView(divider, rule);
        location = label("", 13, Theme.muted());
        location.setLineSpacing(dp(2), 1);
        content.addView(location);
        retrieved = label("", 12, Theme.muted());
        retrieved.setGravity(Gravity.END);
        retrieved.setPadding(0, dp(6), 0, 0);
        content.addView(retrieved, MATCH_PARENT, WRAP_CONTENT);
    }

    private int dp(int value) { return Theme.dp(getContext(), value); }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(row, MATCH_PARENT, WRAP_CONTENT);
        return row;
    }

    private TextView label(String value, int size, int color) {
        TextView text = new TextView(getContext());
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setIncludeFontPadding(false);
        return text;
    }

    // The timer ticks every second. Rebind sprites only when the opponent or the lineup changes.
    void update(String key, String fallback, long until, long now, String place) {
        RocketLineups lineups = RocketLineups.SHARED;
        lineups.refresh(getContext().getCacheDir());
        RocketLineups.Snapshot list = lineups.snapshot();
        boolean offline = lineups.failing();
        boolean stale = list != null && !list.current(now);
        if (catches == null || snapshot != list || !key.equals(opponentKey)
                || offline != catches.offline || stale != catches.stale) {
            snapshot = list;
            opponentKey = key;
            catches = new RocketCatches(list, offline, key, now);
            String note = catches.message;
            if (stale) note = "Lineup may be out of date" + (note.isEmpty() ? "" : "\n" + note);
            notice.setText(note);
            notice.setVisibility(note.isEmpty() ? GONE : VISIBLE);
            retrieved.setVisibility(list == null ? GONE : VISIBLE);
            if (list != null) {
                String date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(catches.checked));
                retrieved.setText((offline ? "Offline · " : "") + "Last retrieved: " + date);
            }
            renderGrid();
        }
        String name = catches.opponent.isEmpty() ? fallback : catches.opponent;
        if (!name.equals(opponent.getContentDescription())) {
            opponent.setContentDescription(name);
            opponent.setText(name.replace("-type Female Grunt", " Grunt\u00a0♀").replace("-type Male Grunt", " Grunt\u00a0♂"));
        }
        timer.setText("Ends in " + NearbyFeeds.countdown(until - now));
        if (!place.contentEquals(location.getText())) location.setText(place);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        int minWidth = Theme.dp(getContext(), 94 * getResources().getConfiguration().fontScale);
        int count = Math.max(1, Math.min(3, (w - dp(8)) / Math.max(1, minWidth)));
        if (count != columns) {
            columns = count;
            post(this::renderGrid);
        }
    }

    private void renderGrid() {
        grid.removeAllViews();
        if (catches == null) return;
        boolean shiny = false;
        int count = catches.entries.size();
        int across = count == 4 ? Math.min(2, columns) : columns;
        for (int start = 0; start < count; start += across) {
            LinearLayout row = new LinearLayout(getContext());
            grid.addView(row, MATCH_PARENT, WRAP_CONTENT);
            for (int i = start; i < Math.min(count, start + across); i++) {
                RocketCatches.Entry entry = catches.entries.get(i);
                shiny |= entry.shiny;
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, MATCH_PARENT, 1);
                slot.setMargins(i == start ? 0 : dp(8), dp(6), 0, 0);
                row.addView(tile(entry, count == 1 || across == 1), slot);
            }
        }
        legend.setVisibility(shiny ? VISIBLE : GONE);
    }

    private View tile(RocketCatches.Entry entry, boolean horizontal) {
        Context c = getContext();
        LinearLayout tile = new LinearLayout(c);
        tile.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(5), dp(7), dp(5), dp(9));
        tile.setBackground(Theme.shape(c, Theme.raised(), Theme.border(), 14));
        tile.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        tile.setContentDescription(entry.name + (entry.shiny ? ", can be shiny" : ""));
        FrameLayout picture = new FrameLayout(c);
        Bitmap sprite = icons.pokemon(entry.dex);
        if (sprite != null) {
            ImageView image = new ImageView(c);
            image.setImageBitmap(NearbyFeeds.trim(sprite));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            picture.addView(image, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
        } else {
            TextView initial = label(entry.name.substring(0, 1), 24, Theme.accent());
            initial.setGravity(Gravity.CENTER);
            picture.addView(initial, MATCH_PARENT, MATCH_PARENT);
        }
        if (entry.shiny) {
            TextView star = label("✨", 15, Theme.ink());
            star.setGravity(Gravity.CENTER);
            star.setBackground(Theme.shape(c, Theme.dark() ? 0xff41351f : 0xfffff2ce, 0, 12));
            picture.addView(star, new FrameLayout.LayoutParams(dp(23), dp(23), Gravity.TOP | Gravity.END));
        }
        picture.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        tile.addView(picture, dp(78), dp(62));
        TextView name = label(entry.name, 14, Theme.ink());
        name.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        name.setTypeface(Theme.medium());
        name.setGravity(Gravity.CENTER);
        name.setPadding(horizontal ? dp(10) : 0, horizontal ? 0 : dp(3), 0, 0);
        tile.addView(name);
        return tile;
    }
}
