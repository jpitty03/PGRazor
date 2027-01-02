package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import static dev.pgrazor.ModuleCatalog.Id;

/** The Settings page and the single destination for module shortcuts. */
final class ModulePanel extends LinearLayout {
    private final Activity activity;
    private final Context ui;
    private final ModuleCatalog.Session<?> session;
    private int account, generation, selected;
    private boolean rendered, loading, downloading, feeds, pvp, coinBag;
    private DiscordState discord;

    ModulePanel(Activity activity, Context ui, ModuleCatalog.Session<?> session) {
        super(ui);
        this.activity = activity;
        this.ui = ui;
        this.session = session;
        setOrientation(VERTICAL);
    }

    void enter() {
        account = SniperAccess.identity();
        Modules.checkCatalog(activity, false);
        rendered = false;
        refresh();
    }

    void resetStyle() { rendered = false; }

    // Settings ticks every 100 ms. Don't rebind shortcuts, lose focus or request the catalog on a tick.
    void refresh() {
        if (account != SniperAccess.identity()) { enter(); return; }
        DiscordState state = SniperAccess.discordState(activity);
        if (rendered && discord == state && generation == session.generation() && selected == session.selected()
                && loading == session.loading() && downloading == session.downloading()
                && feeds == Modules.hasFeeds() && pvp == Modules.hasPvp() && coinBag == Modules.hasCoinBag()) return;
        generation = session.generation();
        selected = session.selected();
        loading = session.loading();
        downloading = session.downloading();
        feeds = Modules.hasFeeds();
        pvp = Modules.hasPvp();
        coinBag = Modules.hasCoinBag();
        rendered = true;
        removeAllViews();
        discord = state;
        if (state != DiscordState.SIGNED_IN) {
            LinearLayout welcome = card("Optional features");
            String message = state == DiscordState.SIGNED_OUT ? "Sign in to see your available modules."
                : SniperAccess.discordHint(state);
            TextView hint = SettingsUi.text(ui, message, 15, Theme.ink());
            hint.setPadding(dp(16), dp(16), dp(16), dp(state == DiscordState.WAITING ? 16 : 4));
            welcome.addView(hint);
            if (state != DiscordState.WAITING)
                welcome.addView(action(state.action, () -> SniperAccess.signIn(activity)));
            return;
        }

        boolean busy = loading || downloading;
        LinearLayout bar = row(48);
        String status = loading ? "Checking access…" : downloading ? "Downloading Auto PvP…"
            : feeds || pvp || coinBag ? Modules.summary() : selected != 0 ? "Waiting for access" : "Available modules";
        TextView summary = SettingsUi.text(ui, status, 15, Theme.muted());
        summary.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        bar.addView(summary, new LayoutParams(0, -2, 1));
        if (!busy) {
            LinearLayout refresh = row(48);
            MenuIcon icon = new MenuIcon(ui, MenuIcon.REFRESH);
            icon.accent = true;
            refresh.addView(icon, dp(17), dp(17));
            TextView label = SettingsUi.text(ui, "Refresh", 14, Theme.accent());
            label.setTypeface(Theme.medium());
            label.setPadding(dp(6), 0, dp(4), 0);
            refresh.addView(label);
            clickable(refresh, () -> Modules.checkCatalog(activity, true));
            bar.addView(refresh, new LayoutParams(-2, -2));
        }
        addView(bar);

        boolean showFeeds = Modules.offered(Id.FEEDS) || session.wants(Id.FEEDS);
        boolean showPvp = Modules.offered(Id.PVP) || session.wants(Id.PVP);
        boolean showCoinBag = Modules.offered(Id.COINBAG) || session.wants(Id.COINBAG);
        if (Modules.catalogProblem() != null) note(Modules.catalogProblem());
        else if (!busy && !showFeeds && !showPvp && !showCoinBag) note("No modules are available for this account and app version.");
        if (showFeeds) {
            LinearLayout card = card("Feeds");
            module(card, Id.FEEDS, "Live feeds", MenuIcon.FEEDS, feeds, "Pokémon, raids and places");
            if (feeds) {
                FeedModule source = Modules.feeds();
                source.menu(activity, (label, open) -> shortcut(card, label, () -> {
                    Modules.checkExpiry();
                    if (source == Modules.feeds()) open.run();
                }));
            }
        }
        if (showPvp) {
            LinearLayout card = card("Automation");
            module(card, Id.PVP, "Auto PvP", MenuIcon.BATTLE, pvp, "Team analyzer preview");
        }
        if (showCoinBag) {
            LinearLayout card = card("Items");
            module(card, Id.COINBAG, "Coin Bag", MenuIcon.BAG, coinBag, "Postcards without a Switch");
            if (coinBag) steps(card, "How to use",
                "In Pokémon GO, open Settings → Connected devices → Nintendo Switch and pair. You only do this once.",
                "Open Items → Postcard Book, choose a postcard and send it. The Coin Bag arrives in your bag.");
        }
    }

    private void module(LinearLayout card, Id id, String name, int glyph, boolean installed, String description) {
        LinearLayout line = row(76);
        line.setPadding(dp(14), dp(10), dp(6), dp(10));
        MenuIcon icon = new MenuIcon(ui, glyph);
        icon.accent = true;
        icon.setBackground(SettingsUi.rounded(ui, Theme.accentSoft(), 12));
        icon.setPadding(dp(9), dp(9), dp(9), dp(9));
        line.addView(icon, dp(40), dp(40));

        boolean saved = session.wants(id);
        String detail = installed && id != Id.PVP ? "Installed" : description;
        if (saved && !installed) {
            if (id == Id.FEEDS && session.loaded() && ShundoSniper.runningOrPending()) detail = "Paused during Shiny Sniper";
            else if (id == Id.PVP && downloading) detail = "Restoring team analyzer…";
            else detail = "Waiting for access";
        }
        if (installed) detail += " · v" + session.version(id);
        line.addView(labels(name, detail, 16), new LayoutParams(0, -2, 1));
        if (installed && id == Id.PVP) {
            line.addView(action("Open", () -> Modules.openPvp(activity)), new LayoutParams(-2, -2));
        } else if (!saved && !loading && !downloading) {
            line.addView(action(id == Id.PVP ? "Download" : "Enable", () -> Modules.install(activity, id)),
                new LayoutParams(-2, -2));
        }
        if (saved) {
            MenuIcon trash = new MenuIcon(ui, MenuIcon.TRASH);
            trash.disabled = true; // Muted ink until the destructive action is confirmed.
            trash.setPadding(dp(14), dp(14), dp(14), dp(14));
            trash.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            trash.setContentDescription("Remove " + name);
            if (android.os.Build.VERSION.SDK_INT >= 26) trash.setTooltipText(trash.getContentDescription());
            clickable(trash, () -> Modules.confirmRemoval(activity, id, name));
            line.addView(trash, dp(48), dp(48));
        }
        card.addView(line);
    }

    private void steps(LinearLayout card, String heading, String... steps) {
        LayoutParams rule = new LayoutParams(-1, dp(1));
        rule.setMargins(dp(16), 0, dp(16), 0);
        card.addView(SettingsUi.divider(ui), rule);
        TextView title = SettingsUi.text(ui, heading, 15, Theme.ink());
        title.setTypeface(Theme.medium());
        title.setPadding(dp(16), dp(12), dp(16), dp(4));
        card.addView(title);
        for (int i = 0; i < steps.length; i++) {
            LinearLayout line = new LinearLayout(ui);
            line.setPadding(dp(16), dp(6), dp(16), i == steps.length - 1 ? dp(14) : dp(6));
            TextView number = SettingsUi.text(ui, String.valueOf(i + 1), 13, Theme.accent());
            number.setTypeface(Theme.medium());
            number.setGravity(Gravity.CENTER);
            number.setBackground(SettingsUi.rounded(ui, Theme.accentSoft(), 12));
            line.addView(number, dp(24), dp(24));
            TextView text = SettingsUi.text(ui, steps[i], 15, Theme.ink());
            text.setPadding(dp(12), dp(2), 0, 0);
            text.setLineSpacing(dp(2), 1f);
            line.addView(text, new LayoutParams(0, -2, 1));
            card.addView(line);
        }
    }

    private void shortcut(LinearLayout card, String label, Runnable open) {
        LayoutParams rule = new LayoutParams(-1, dp(1));
        rule.setMargins(dp(16), 0, dp(16), 0);
        card.addView(SettingsUi.divider(ui), rule);
        LinearLayout line = row(62);
        line.setPadding(dp(4), dp(11), dp(16), dp(11));
        int split = label.indexOf('\n');
        String name = split < 0 ? label : label.substring(0, split);
        String detail = split < 0 ? "" : label.substring(split + 1);
        line.addView(labels(name, detail, 15), new LayoutParams(0, -2, 1));
        line.addView(new SettingsUi.Chevron(ui), dp(24), dp(24));
        clickable(line, open);
        card.addView(line);
    }

    private LinearLayout labels(String name, String detail, int size) {
        LinearLayout column = new LinearLayout(ui);
        column.setOrientation(VERTICAL);
        column.setPadding(dp(12), 0, dp(6), 0);
        TextView title = SettingsUi.text(ui, name, size, Theme.ink());
        title.setTypeface(Theme.medium());
        column.addView(title);
        if (!detail.isEmpty()) {
            TextView subtitle = SettingsUi.caption(ui, detail);
            subtitle.setPadding(0, dp(4), 0, 0);
            column.addView(subtitle);
        }
        return column;
    }

    private LinearLayout card(String heading) {
        TextView title = SettingsUi.sectionLabel(ui, heading);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        title.setPadding(0, dp(14), 0, dp(8));
        addView(title);
        LinearLayout card = new LinearLayout(ui);
        card.setOrientation(VERTICAL);
        card.setBackground(SettingsUi.cardBackground(ui));
        addView(card);
        return card;
    }

    private void note(String message) {
        TextView text = SettingsUi.caption(ui, message);
        text.setPadding(0, dp(6), 0, dp(8));
        addView(text);
    }

    private LinearLayout row(int height) {
        LinearLayout row = new LinearLayout(ui);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(height));
        return row;
    }

    private LinearLayout action(String label, Runnable run) {
        LinearLayout button = row(48);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(6), 0, dp(6), 0);
        TextView text = SettingsUi.text(ui, label, 14, Theme.accent());
        text.setTypeface(Theme.medium());
        text.setPadding(dp(14), dp(8), dp(14), dp(8));
        text.setBackground(SettingsUi.rounded(ui, Theme.accentSoft(), 18));
        button.addView(text);
        clickable(button, run);
        return button;
    }

    private void clickable(View view, Runnable run) {
        view.setFocusable(true);
        view.setBackground(SettingsUi.pressable(ui));
        int identity = account;
        view.setOnClickListener(v -> {
            if (identity == SniperAccess.identity()) run.run();
        });
    }

    private int dp(int value) { return SettingsUi.dp(ui, value); }
}
