package dev.pgrazor;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.location.Location;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.*;

/**
 * Standalone preview of the PGRazor control surface: the same design tokens as the in-game panel,
 * plus a live synthetic-location probe. It never changes device GPS and never talks to the game.
 */
public final class PreviewActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView consumer, statusText, modeText;
    private SettingsUi.Dot statusDot;
    private int samples;
    private PreviewScreen reader;
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        Control.begin(getApplication());
        if (getIntent().hasExtra("dark")) Control.setDarkTheme(getIntent().getBooleanExtra("dark", true));
        // Shows the groups that wait for the game to report support.
        if (getIntent().getBooleanExtra("allGroups", false)) { Control.configureQuickSummary(true); Control.configureQuickBall(true); }
        applyWindowTheme();
        reader = PreviewScreen.register(this);
        PreviewGame.start(this, handler);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true); scroll.setBackgroundColor(Theme.bg()); scroll.setVerticalScrollBarEnabled(false);
        LinearLayout screen = new LinearLayout(this); screen.setOrientation(LinearLayout.VERTICAL);
        int pad = SettingsUi.dp(this, Math.max(16, SettingsUi.gutter(this)));
        screen.setPadding(pad, SettingsUi.dp(this, 24), pad, SettingsUi.dp(this, 24));
        scroll.addView(screen, new ScrollView.LayoutParams(-1, -2));

        // Masthead: a quiet monogram tile, the product name, and one honest line about the probe.
        LinearLayout brand = new LinearLayout(this); brand.setOrientation(LinearLayout.HORIZONTAL); brand.setGravity(Gravity.CENTER_VERTICAL);
        TextView mark = SettingsUi.text(this, "P", 16, Theme.accent()); mark.setGravity(Gravity.CENTER);
        mark.setTypeface(Theme.medium()); mark.setBackground(SettingsUi.accentPill(this));
        brand.addView(mark, new LinearLayout.LayoutParams(SettingsUi.dp(this, 36), SettingsUi.dp(this, 36)));
        TextView name = SettingsUi.text(this, BuildVersion.NAME, (int) Theme.TYPE_MICRO, Theme.faint());
        name.setTypeface(Theme.mono()); name.setPadding(SettingsUi.dp(this, 10), 0, 0, 0);
        brand.addView(name);
        screen.addView(brand);

        TextView heading = SettingsUi.text(this, "Control preview", (int) Theme.TYPE_TITLE, Theme.ink());
        heading.setTypeface(Theme.medium());
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2); headingParams.topMargin = SettingsUi.dp(this, 18);
        screen.addView(heading, headingParams);
        TextView description = SettingsUi.text(this,
            "Joystick and coordinate controls, drawn with the same tokens as the in-game panel.\n"
            + "This preview does not change device GPS or connect to Pokémon GO. Movement pauses when you leave the app.",
            (int) Theme.TYPE_BODY, Theme.muted());
        description.setLineSpacing(0, 1.35f);
        LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(-1, -2); descriptionParams.topMargin = SettingsUi.dp(this, 6);
        screen.addView(description, descriptionParams);

        // Window metrics make it obvious which size class and font scale a screenshot came from.
        android.content.res.Configuration config = getResources().getConfiguration();
        TextView metrics = SettingsUi.text(this, config.screenWidthDp + " × " + config.screenHeightDp + " dp · "
            + SettingsUi.width(this) + " · " + config.densityDpi + " dpi · font " + config.fontScale,
            (int) Theme.TYPE_MICRO, Theme.faint());
        metrics.setTypeface(Theme.mono()); metrics.setMaxLines(2);
        LinearLayout.LayoutParams metricsParams = new LinearLayout.LayoutParams(-1, -2); metricsParams.topMargin = SettingsUi.dp(this, 8);
        screen.addView(metrics, metricsParams);

        // Live probe card: status dot, synthetic coordinates, and the PASS/MISMATCH verdict.
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(SettingsUi.cardBackground(this)); card.setPadding(SettingsUi.dp(this, 16), SettingsUi.dp(this, 14), SettingsUi.dp(this, 16), SettingsUi.dp(this, 14));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2); cardParams.topMargin = SettingsUi.dp(this, 24);
        screen.addView(card, cardParams);
        LinearLayout statusRow = new LinearLayout(this); statusRow.setOrientation(LinearLayout.HORIZONTAL); statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = new SettingsUi.Dot(this, Theme.faint());
        statusRow.addView(statusDot, new LinearLayout.LayoutParams(SettingsUi.dp(this, 8), SettingsUi.dp(this, 8)));
        statusText = SettingsUi.text(this, "Waiting for the first sample", (int) Theme.TYPE_META, Theme.muted());
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0, -2, 1f); statusParams.leftMargin = SettingsUi.dp(this, 8);
        statusRow.addView(statusText, statusParams);
        TextView label = SettingsUi.text(this, "SYNTHETIC CONSUMER", (int) Theme.TYPE_MICRO, Theme.faint());
        label.setTypeface(Theme.mono()); statusRow.addView(label);
        card.addView(statusRow);
        consumer = SettingsUi.text(this, "—", (int) Theme.TYPE_READOUT, Theme.ink());
        consumer.setTypeface(Theme.mono()); consumer.setSingleLine(true);
        LinearLayout.LayoutParams consumerParams = new LinearLayout.LayoutParams(-1, -2); consumerParams.topMargin = SettingsUi.dp(this, 12);
        card.addView(consumer, consumerParams);
        modeText = SettingsUi.text(this, "Reads the synthetic provider; the device location is untouched.", (int) Theme.TYPE_MICRO, Theme.faint());
        modeText.setTypeface(Theme.mono());
        LinearLayout.LayoutParams modeParams = new LinearLayout.LayoutParams(-1, -2); modeParams.topMargin = SettingsUi.dp(this, 10);
        card.addView(modeText, modeParams);

        Button openSettings = SettingsUi.button(this, "Open settings panel");
        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(-1, -2); openParams.topMargin = SettingsUi.dp(this, 28);
        screen.addView(openSettings, openParams);
        openSettings.setOnClickListener(v -> Control.openSettings());

        Button export = SettingsUi.button(this, "Export this run's log (.txt)");
        LinearLayout.LayoutParams exportParams = new LinearLayout.LayoutParams(-1, -2); exportParams.topMargin = SettingsUi.dp(this, 24);
        screen.addView(export, exportParams);
        export.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_TITLE, Control.currentLog()==null?"pgrazor-log.txt":Control.currentLog().getName()); startActivityForResult(intent,40);
        });
        TextView exportNote = SettingsUi.text(this, "Writes a text file you choose. Nothing is uploaded.", (int) Theme.TYPE_MICRO, Theme.faint());
        exportNote.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(-1, -2); noteParams.topMargin = SettingsUi.dp(this, 8);
        screen.addView(exportNote, noteParams);

        setContentView(scroll);

        // Dev harness shortcut: open the in-game settings panel after the overlay has attached.
        if (getIntent().getBooleanExtra("openSettings", false)) {
            handler.postDelayed(() -> Control.openSettings(), 700);
        }
        // Acts as if a game menu covers the map.
        Control.previewCovered = getIntent().getBooleanExtra("covered", false);
        // Opens one screen directly, for example --es screen map, so that its look can be checked without the game.
        String screenName = getIntent().getStringExtra("screen");
        if (screenName != null) handler.postDelayed(() -> openScreen(screenName), 900);
    }

    private void openScreen(String name) {
        switch (name) {
            case "welcome": WelcomeDialog.show(this, () -> {}); break;
            case "map": WorldMapDialog.show(this, 40.7580, -73.9855, (lat, lon) -> true, (lat, lon) -> true, (points, loop) -> true); break;
            case "raid": AutoRaidDialog.show(this); break;
            case "gym": AutoGymDialog.show(this); break;
            case "max": AutoMaxDialog.show(this); break;
            case "training": TrainingDialog.show(this); break;
            case "rocket": AutoRocketDialog.show(this); break;
            case "dailies": EzDailiesDialog.show(this); break;
            case "tour": StampRallyDialog.show(this); break;
            case "nearby": NearbyDialog.show(this); break;
            case "walk": AutoWalkDialog.show(this); break;
            case "routes": GameRoutesDialog.show(this); break;
            case "rename": RenameDialog.show(this); break;
            case "cleanup": CleanupDialog.show(this); break;
            case "medals": MedalsDialog.show(this); break;
            case "hunter": HunterDialog.show(this); break;
            case "plan": DayPlanDialog.show(this); break;
            case "history": TaskHistoryDialog.show(this); break;
            case "profiles": ProfilesDialog.show(this); break;
            case "accounts": AccountsDialog.show(this); break;
            case "friends": FriendsDialog.show(this); break;
            case "gifts": GiftBatchDialog.show(this); break;
            case "trade": TradeDialog.show(this); break;
            case "evolve": BatchEvolutionSettings.show(this); break;
            case "gymplan": GymAutomationSettings.show(this); break;
            case "incense": AutomationPanel.showIncense(this); break;
            case "feeding": AutomationPanel.showRemoteFeed(this); break;
            case "tasks": AutomationPanel.show(this); break;
            case "running": AutomationPanel.showRunning(this); break;
            case "research": ResearchSettings.show(this); break;
            case "buddy": BuddyEmotionSettings.show(this); break;
            case "catch": SmartCatchSettings.show(this); break;
            case "sniper": ShundoSniper.show(this); break;
            case "scanner": ShinyScanner.show(this); break;
            case "feeds": FeedChooser.show(this); break;
            case "hotspots": HotspotsDialog.showQuick(this, (lat, lon) -> true, (lat, lon) -> true); break;
            case "events": dev.pgrazor.events.EventPanel.showSelector(this, Control.darkTheme()); break;
            case "cooldown": Cooldown.show(this); break;
            case "teleport": QuickLocationDialogs.showTeleport(this, (lat, lon) -> true, (lat, lon) -> true); break;
            default:
        }
    }
    private void applyWindowTheme() {
        getWindow().setStatusBarColor(Theme.bg());
        getWindow().setNavigationBarColor(Theme.bg());
        int flags = Theme.dark() ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }
    private final Runnable sample = new Runnable() {
        public void run() {
            Location value = new Location("pgrazor-synthetic-probe"); value.setLatitude(12.5); value.setLongitude(45.25); value.setSpeed(2); value.setBearing(30);
            double latitude = value.getLatitude(), longitude = value.getLongitude();
            boolean active = Control.active();
            boolean match = active ? Math.abs(latitude-Control.engine.latitude)<1e-8 && Math.abs(longitude-Control.engine.longitude)<1e-8 : latitude==12.5 && longitude==45.25;
            consumer.setText(latitude+", "+longitude);
            statusText.setText(match ? "Synthetic consumer passing" : "Synthetic consumer mismatch");
            statusDot.setColor(match ? Theme.success() : Theme.danger());
            String verdict=active?"override":"original values";
            modeText.setText((match?"PASS · ":"MISMATCH · ")+verdict);
            if(samples++ % 5 == 0) Control.event("probe-consumer", "active="+active+" match="+match+" latitude="+latitude+" longitude="+longitude);
            handler.postDelayed(this,1000);
        }
    };
    protected void onResume() { super.onResume(); handler.post(sample); }
    protected void onDestroy() { handler.removeCallbacksAndMessages(null); if (reader != null) unregisterReceiver(reader); super.onDestroy(); }
    protected void onPause() { handler.removeCallbacks(sample); super.onPause(); }
    protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=40 || result!=RESULT_OK || data==null || data.getData()==null || Control.currentLog()==null) return;
        try {
            LogExport.save(this,data.getData(),Control.currentLog());
            Toast.makeText(this,"Log exported",Toast.LENGTH_SHORT).show();
        } catch(IOException error) { Toast.makeText(this,"Export failed: "+error.getMessage(),Toast.LENGTH_LONG).show(); }
    }
}
