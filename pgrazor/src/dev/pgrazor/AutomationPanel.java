package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PorterDuff;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Automation hub (Shiny Sniper and one-shot tasks), opened from the quick menu and mirrored in the settings panel's
 * "Automation" section. Shiny Sniper runs until stopped; every other task runs once when the user starts it, with no recurring
 * toggles. The Daily Incense Session and Remote Gym Feeding dialogs drive the coordinator-owned
 * {@link OneShotAutomation} runtime; Mass Evolve reuses the existing {@link BatchEvolutionSettings}.
 * Chrome follows {@link Theme}; polling and dialogs stay scoped through {@link DialogLifecycle}.
 */
public final class AutomationPanel {
    private AutomationPanel() {}

    private enum Display { SHARED, DEDICATED, TRADE }

    private static final class Task {
        final Display display;
        final String group,icon,name,about;
        final boolean tint,travel;
        final BooleanSupplier running;
        final Supplier<String> status;
        final Consumer<Activity> open;
        Task(String group,String icon,boolean tint,boolean travel,String name,String about,
             BooleanSupplier running,Supplier<String> status,Consumer<Activity> open){
            this(group,icon,tint,travel,name,about,running,status,open,Display.SHARED);
        }
        Task(String group,String icon,boolean tint,boolean travel,String name,String about,
             BooleanSupplier running,Supplier<String> status,Consumer<Activity> open,Display display){
            this.display=display;
            this.group=group;this.icon=icon;this.tint=tint;this.travel=travel;this.name=name;this.about=about;
            this.running=running;this.status=status;this.open=open;
        }
        boolean blocked(){return travel&&!Control.desiredEnabled()&&!running.getAsBoolean();}
    }

    private static final Task[] TASKS={
        new Task("Daily","auto-dailies.png",false,false,"EZ Button Dailies","Runs your daily tasks in one go",
            ()->EzDailies.running()&&!EzDailies.standaloneIncenseRunning()||MultiAccount.running(MultiAccount.Kind.DAILIES),()->MultiAccount.running(MultiAccount.Kind.DAILIES)?MultiAccount.overlayStatus():EzDailies.overlayStatus(),EzDailiesDialog::show),
        new Task("Daily","auto-incense.png",false,true,"Daily Incense Session","Walk nearby Routes or follow a heading",
            EzDailies::standaloneIncenseRunning,AutomationPanel::incenseStatus,AutomationPanel::showIncense),
        new Task("Catching","auto-shundo.png",true,true,"Shiny Sniper","Experimental · teleports to spawns and catches the shiny ones",
            ShundoSniper::active,ShundoSniper::overlayStep,ShundoSniper::show,Display.DEDICATED),
        new Task("Catching","auto-shiny-scan.png",true,false,"Shiny Scanner","Experimental · checks wild Pokémon within 80 m for shinies",
            ShinyScanner::enabled,ShinyScanner::status,ShinyScanner::show,Display.DEDICATED),
        new Task("Battles","auto-raid.png",false,true,"Auto-Raid","Joins nearby raids of the tiers and bosses you pick",
            ()->AutoRaid.running()||MultiAccount.running(MultiAccount.Kind.RAID),()->MultiAccount.running(MultiAccount.Kind.RAID)?MultiAccount.overlayStatus():AutoRaid.status(),AutoRaidDialog::show),
        new Task("Battles","auto-rocket.png",false,true,"Auto Rocket","Battles Team GO Rocket at nearby PokéStops",
            ()->AutoRocket.running()||MultiAccount.running(MultiAccount.Kind.ROCKET),()->MultiAccount.running(MultiAccount.Kind.ROCKET)?MultiAccount.overlayStatus():AutoRocket.status(),AutoRocketDialog::show),
        new Task("Battles","auto-max.png",false,true,"Auto Max","Joins Max Battles at nearby Power Spots",
            ()->AutoMax.running()||MultiAccount.running(MultiAccount.Kind.MAX),()->MultiAccount.running(MultiAccount.Kind.MAX)?MultiAccount.overlayStatus():AutoMax.status(),AutoMaxDialog::show),
        new Task("Battles","gym.png",false,true,"Auto Gym","Battles gyms in an area and places defenders",
            ()->AutoGym.running()||MultiAccount.running(MultiAccount.Kind.GYM),()->MultiAccount.running(MultiAccount.Kind.GYM)?MultiAccount.overlayStatus():AutoGym.status(),AutoGymDialog::show),
        new Task("Exploring","auto-tour.png",false,true,"PokéStop Tour","Follows a GPX route to collect stamps at PokéStops and Gyms or spin PokéStops",
            StampRally::running,StampRally::status,StampRallyDialog::show),
        new Task("Gyms, Friends & Pokémon","auto-gym-feed.png",false,false,"Remote Gym Feeding","Feeds the gyms you defend with surplus berries",
            OneShotAutomation::remoteFeedRunning,OneShotAutomation::remoteFeedStatus,AutomationPanel::showRemoteFeed),
        new Task("Gyms, Friends & Pokémon","auto-gifts.png",false,false,"Send & Open Gifts","Sends gifts to friends, then opens the ones you received",
            GiftBatchSettings::running,GiftBatchSettings::status,GiftBatchDialog::show),
        new Task("Gyms, Friends & Pokémon","auto-friends.png",false,false,"Friends","Add or prune friends",
            Friends::running,Friends::status,FriendsDialog::show),
        new Task("Gyms, Friends & Pokémon","auto-trade.png",false,false,"Trade","Trades tagged Pokémon between your accounts",
            Trade::running,Trade::status,TradeDialog::show,Display.TRADE),
        new Task("Gyms, Friends & Pokémon","auto-evolve.png",false,false,"Mass Evolve","Evolves a tagged group of Pokémon",
            BatchEvolutionSettings::running,BatchEvolutionSettings::progress,BatchEvolutionSettings::show)
    };

    static int runningCount(){
        int count=0;
        for(Task task:TASKS)if(task.running.getAsBoolean())count++;
        return count;
    }

    static String runningNames(){
        StringBuilder names=new StringBuilder();
        for(Task task:TASKS)if(task.running.getAsBoolean()){
            if(names.length()>0)names.append(", ");
            names.append(task.name);
        }
        return names.toString();
    }

    public static void show(Activity activity){show(activity,false);}
    static void showActive(Activity activity){show(activity,true);}

    private static void show(Activity activity,boolean activeOnly){
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Modules.checkExpiry();
        Context ui = Theme.wrap(activity);
        int pad = Theme.dp(ui, 16);
        LinearLayout panel = new LinearLayout(ui); panel.setOrientation(LinearLayout.VERTICAL);
        CheckBox filter = new CheckBox(ui); filter.setChecked(activeOnly); filter.setMinHeight(Theme.dp(ui, 48));
        LinearLayout.LayoutParams filterParams = new LinearLayout.LayoutParams(-1, -2); filterParams.leftMargin = pad;
        panel.addView(filter, filterParams);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad, 0, pad, pad);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog.Builder builder = Theme.builder(ui).setTitle("Automation").setView(panel)
            .setPositiveButton("Close", null);
        if (Modules.available()) builder.setNeutralButton("Modules", (d, i) -> Modules.browse(activity));
        AlertDialog dialog = builder.create();
        Modules.trackPvpWindow(dialog);
        final List<Runnable> recolor = new ArrayList<>();
        final List<TextView> headings = new ArrayList<>();
        final List<BooleanSupplier> updates = new ArrayList<>();
        final List<LinearLayout> gridRows = new ArrayList<>();
        final List<View> group = new ArrayList<>();
        String last = null;
        List<Task> visible = new ArrayList<>(java.util.Arrays.asList(TASKS));
        if (Modules.hasPvp()) {
            int index = 0;
            while (index < visible.size() && !visible.get(index).group.equals("Battles")) index++;
            visible.add(index, new Task("Battles","type-2.png",false,false,"Auto PvP (Preview)",
                "Check a team against league limits and shared weaknesses",()->false,()->"",Modules::openPvp));
        }
        for (Task task : visible) {
            if (!task.group.equals(last)) {
                flush(ui, body, group, gridRows);
                TextView heading = new TextView(ui); heading.setText(task.group); heading.setTextSize(13); heading.setTypeface(Theme.medium());
                heading.setPadding(Theme.dp(ui, 4), last == null ? Theme.dp(ui, 4) : Theme.dp(ui, 16), 0, Theme.dp(ui, 6));
                body.addView(heading); headings.add(heading);
                recolor.add(() -> heading.setTextColor(Theme.accent()));
                last = task.group;
            }
            updates.add(taskRow(activity, ui, group, dialog, recolor, task, filter));
        }
        flush(ui, body, group, gridRows);
        TextView empty = SettingsUi.caption(ui, "Nothing is running. Clear the filter to see all tasks.");
        empty.setPadding(0, pad, 0, pad); body.addView(empty);
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable refresh = new Runnable() {
            public void run() {
                handler.removeCallbacks(this);
                if (!dialog.isShowing()) return;
                boolean only = filter.isChecked();
                int count = 0;
                for (TextView heading : headings) heading.setVisibility(only ? View.GONE : View.VISIBLE);
                for (BooleanSupplier update : updates) if (update.getAsBoolean()) count++;
                for (LinearLayout row : gridRows) {
                    boolean visible = false;
                    for (int i = 0; i < row.getChildCount(); i++) {
                        View cell = row.getChildAt(i);
                        if (cell.getTag() instanceof TextView) visible |= cell.getVisibility() == View.VISIBLE;
                        else cell.setVisibility(only ? View.GONE : View.VISIBLE);
                    }
                    row.setVisibility(visible ? View.VISIBLE : View.GONE);
                }
                String text = "Running only (" + count + ")";
                if (!text.contentEquals(filter.getText())) filter.setText(text);
                empty.setVisibility(only && count == 0 ? View.VISIBLE : View.GONE);
                handler.postDelayed(this, 1000);
            }
        };
        filter.setOnCheckedChangeListener((v, on) -> { scroll.scrollTo(0, 0); refresh.run(); });
        DialogNavigation.bind(activity, dialog, DialogNavigation.Page.AUTOMATION, scroll, null, null,
                () -> handler.removeCallbacks(refresh), filter::isChecked);
        dialog.setOnShowListener(d -> {
            Theme.style(panel);
            for (TextView heading : headings) heading.setTextColor(Theme.accent());
            for (Runnable r : recolor) r.run();
            refresh.run();
            fitWidth(dialog, body);
            Theme.chrome(dialog);
            Theme.card(dialog);
        });
        dialog.show();
    }

    /** Narrows the window to two tiles as wide as the longest task name needs (never wider than the screen). */
    private static void fitWidth(AlertDialog dialog, LinearLayout body) {
        android.view.Window w = dialog.getWindow();
        if (w == null) return;
        Context c = dialog.getContext();
        float longest = 0;
        java.util.ArrayDeque<View> todo = new java.util.ArrayDeque<>(); todo.add(body);
        while (!todo.isEmpty()) {
            View v = todo.poll();
            if (v.getTag() instanceof TextView) {
                TextView t = (TextView) v.getTag();
                longest = Math.max(longest, android.text.Layout.getDesiredWidth(t.getText(), t.getPaint()));
            }
            if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) todo.add(((android.view.ViewGroup) v).getChildAt(i));
        }
        if (longest <= 0) return;
        // Tile: padding 8 + icon 36 + gap 8 + name + padding 6, plus a little slack; then the 6dp gap between
        // tiles, the body padding (16 a side) and the card's content inset (16 a side).
        int tile = Math.round(longest) + Theme.dp(c, 8 + 36 + 8 + 6 + 12);
        int want = 2 * tile + Theme.dp(c, 6 + 32 + 32);
        int screen = c.getResources().getDisplayMetrics().widthPixels - Theme.dp(c, 24);
        w.setLayout(Math.min(want, screen), w.getAttributes().height);
    }

    /** Lays out a category's tiles two to a row; an odd last tile keeps its half width. */
    private static void flush(Context ui, LinearLayout body, List<View> group, List<LinearLayout> gridRows) {
        int gap = Theme.dp(ui, 3);
        for (int i = 0; i < group.size(); i += 2) {
            LinearLayout row = new LinearLayout(ui); row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < i + 2; j++) {
                View cell = j < group.size() ? group.get(j) : new View(ui);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                lp.leftMargin = j == i ? 0 : gap; lp.rightMargin = j == i ? gap : 0;
                row.addView(cell, lp);
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = Theme.dp(ui, 6); body.addView(row, params);
            gridRows.add(row);
        }
        group.clear();
    }

    /** One task tile: icon, name, and a status line while it runs or is blocked; tapping opens its dialog. */
    private static BooleanSupplier taskRow(Activity activity, Context ui, List<View> group, AlertDialog dialog,
                                           List<Runnable> recolor, Task task, CheckBox filter) {
        final String name = task.name, icon = task.icon;
        LinearLayout row = new LinearLayout(ui); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Theme.dp(ui, 60)); row.setPadding(Theme.dp(ui, 8), Theme.dp(ui, 8), Theme.dp(ui, 6), Theme.dp(ui, 8));
        row.setClickable(true); row.setFocusable(true);
        LinearLayout tile = new LinearLayout(ui); tile.setGravity(Gravity.CENTER);
        ImageView image = new ImageView(ui); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap bitmap = null;
        try (java.io.InputStream in = PgAssets.open(ui, "pgrazor/map-icons/" + icon)) { bitmap = BitmapFactory.decodeStream(in); }
        catch (Exception missing) { }
        if (bitmap != null) {
            image.setImageBitmap(bitmap); tile.addView(image, new LinearLayout.LayoutParams(Theme.dp(ui, 28), Theme.dp(ui, 28)));
            if (task.tint) recolor.add(() -> image.setColorFilter(Theme.accent(), PorterDuff.Mode.SRC_IN));  // white art: theme accent
        } else {
            MenuIcon glyph = new MenuIcon(ui, MenuIcon.AUTOMATION); glyph.accent = true;
            tile.addView(glyph, new LinearLayout.LayoutParams(Theme.dp(ui, 20), Theme.dp(ui, 20)));
        }
        row.addView(tile, new LinearLayout.LayoutParams(Theme.dp(ui, 36), Theme.dp(ui, 36)));
        LinearLayout texts = new LinearLayout(ui); texts.setOrientation(LinearLayout.VERTICAL); texts.setPadding(Theme.dp(ui, 8), 0, 0, 0);
        TextView title = new TextView(ui); title.setText(titleText(name, false)); title.setTextSize(14); title.setTypeface(Theme.medium()); title.setMaxLines(2); texts.addView(title);
        TextView line = new TextView(ui); line.setTextSize(11); line.setMaxLines(1);
        line.setEllipsize(android.text.TextUtils.TruncateAt.END); texts.addView(line);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.setTag(title);  // fitWidth() sizes the window to the longest name
        group.add(row);
        recolor.add(() -> {
            row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(ui)));
            tile.setBackground(SettingsUi.rounded(ui, Theme.accentSoft(), 10));
        });
        row.setOnClickListener(v -> {
            if (task.blocked()) { toast(activity, Control.NEEDS_SPOOFING); return; }
            dialog.dismiss(); task.open.accept(activity);
        });
        return () -> {
            boolean active = task.running.getAsBoolean();
            boolean blocked = !active && task.travel && !Control.desiredEnabled();
            row.setVisibility(!filter.isChecked() || active ? View.VISIBLE : View.GONE);
            if (row.getVisibility() == View.GONE) return active;
            String detail = active ? task.status.get() : blocked ? "Needs Location spoofing" : task.about;
            if (active && (detail == null || detail.isEmpty())) detail = "Running";
            if (!detail.contentEquals(line.getText())) line.setText(detail);
            line.setVisibility(active || blocked ? View.VISIBLE : View.GONE);
            if (title.isActivated() != active) {
                title.setActivated(active); title.setText(titleText(name, active));
            }
            String description = (active ? name + " · Running" : name) + ", " + detail;
            if (!android.text.TextUtils.equals(description,row.getContentDescription())) row.setContentDescription(description);
            int color = active ? Theme.accent() : Theme.muted();
            if (line.getCurrentTextColor() != color) line.setTextColor(color);
            row.setAlpha(blocked ? .65f : 1f);
            return active;
        };
    }

    private static CharSequence titleText(String name, boolean active) {
        String label = active ? name + " · Running" : name;
        return NewFeatures.matches(name) ? NewFeatures.withChip(label) : label;
    }

    /** Keep the tap target with the text that was actually shown, including a just-finished task. */
    static final class Status {
        final String text;
        private final Consumer<Activity> action;
        Status(String text,Consumer<Activity> action){this.text=text;this.action=action;}
        void open(Activity activity){
            if(!activity.isFinishing()&&!activity.isDestroyed())action.accept(activity);
        }
    }

    static Status overlay(){
        if(MultiAccount.overlayVisible()){
            MultiAccount.Kind kind=MultiAccount.kind();
            Consumer<Activity> open=AutomationPanel::show;
            if(kind==MultiAccount.Kind.RAID)open=AutoRaidDialog::show;
            else if(kind==MultiAccount.Kind.GYM)open=AutoGymDialog::show;
            else if(kind==MultiAccount.Kind.ROCKET)open=AutoRocketDialog::show;
            else if(kind==MultiAccount.Kind.MAX)open=AutoMaxDialog::show;
            else if(kind==MultiAccount.Kind.DAILIES)open=EzDailiesDialog::show;
            return new Status(MultiAccount.overlayStatus(),open);
        }
        Task first=null,recent=null;
        int count=0;
        for(Task task:TASKS){
            if(task.running.getAsBoolean()){
                count++;
                if(first==null && task.display!=Display.DEDICATED)first=task;
            }else if(task.display==Display.TRADE && Trade.overlayVisible())recent=task;
        }
        if(first==null){
            if(recent==null){
                // The incense walk now runs inside EZ Button Dailies; keep the overlay for its hold after one.
                if(OneShotAutomation.overlayVisible())return new Status("Daily Incense · "+OneShotAutomation.overlayStatus(),AutomationPanel::showIncense);
                return null;
            }
            first=recent;
        }
        String detail=first.display==Display.TRADE?Trade.overlayStatus():first.status.get();
        String title=first.name;
        if(detail!=null&&!detail.trim().isEmpty())title+=" · "+detail;
        if(count>1 && first!=recent)return new Status(count+" running · View all\n"+title,AutomationPanel::showActive);
        return new Status(title,first.open);
    }

    // A skipped incense step never starts a walk, so its result lives in the dailies controller.
    private static String incenseStatus() {
        if (OneShotAutomation.incenseRunning()) return OneShotAutomation.incenseStatus();
        if (EzDailies.running()) return EzDailies.status();
        String result = EzDailies.result(EzDailies.Step.INCENSE);
        return result.isEmpty() ? OneShotAutomation.incenseStatus() : result;
    }

    public static void showIncense(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView description = new TextView(ui);
        description.setText("Starts or resumes Daily Adventure Incense and walks at 10.5 km/h. "
            + "Finishes the last Route even if the incense ends first. "
            + "Follows your heading while looking for a Route, or for the whole walk if Routes are off.");
        body.addView(description);
        Button heading = IncenseHeadingPicker.button(activity, ui);
        CheckBox routes = IncenseHeadingPicker.routes(ui, heading);
        body.addView(routes);
        body.addView(heading);
        CheckBox birdAuto = new CheckBox(ui); birdAuto.setText("Auto-catch Galarian birds"); birdAuto.setChecked(Control.incenseBirdAuto());
        birdAuto.setOnCheckedChangeListener((button, on) -> Control.setIncenseBirdAuto(on)); body.addView(birdAuto);
        TextView birdHelp = new TextView(ui); birdHelp.setText("The walk pauses for Galarian birds and resumes when the map returns. Auto Throw uses the best standard ball, an Excellent curveball and a Golden Razz or Razz if available."); body.addView(birdHelp);
        TextView status = new TextView(ui); status.setText(incenseStatus()); body.addView(status);
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start session"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop session"); body.addView(stop);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("Daily Incense Session").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean standalone = EzDailies.standaloneIncenseRunning();
            boolean dailies = MultiAccount.running(MultiAccount.Kind.DAILIES) || (EzDailies.running() && !standalone);
            boolean running = dailies || standalone || OneShotAutomation.incenseRunning();
            IncenseHeadingPicker.refresh(routes, heading, !running);
            SettingsUi.enabled(birdAuto, !running);
            start.setEnabled(!running);
            stop.setEnabled(!dailies && (running || OneShotAutomation.idleBlocked()));
            status.setText(dailies ? "EZ Button Dailies is running." : incenseStatus());
        };
        Runnable refresh = new Runnable() { public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } } };
        start.setOnClickListener(v -> {
            // Starts the incense, or picks up the one running, and walks for the time it has left (EZ Dailies' step).
            try { EzDailies.startIncense(); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> {
            if (EzDailies.standaloneIncenseRunning()) EzDailies.stop();
            if (!EzDailies.running() && OneShotAutomation.idleBlocked()) OneShotAutomation.stopIncense();
            update.run();
        });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog);
            Theme.card(dialog);
            handler.post(refresh);
        });
        dialog.show();
    }

    /** Remote Gym Feeding: one batch across currently defended gyms, using surplus berries. */
    public static void showRemoteFeed(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView description = new TextView(ui);
        description.setText("Feeds the gyms you currently defend once, using surplus berries. Nanab is fed down to its "
            + "reserve, then surplus Razz. Pinap is optional and off by default. A single batch runs now — there is no "
            + "recurring schedule. The game's own server limits still apply, so some feeds may be declined. No dust or "
            + "candy payout is promised.");
        body.addView(description);
        EditText nanab = numberField(ui, "0");
        TextView nanabLabel = new TextView(ui); nanabLabel.setText("Nanab Berry reserve (0–1000)"); body.addView(nanabLabel); body.addView(nanab);
        EditText razz = numberField(ui, "20");
        TextView razzLabel = new TextView(ui); razzLabel.setText("Razz Berry reserve (0–1000)"); body.addView(razzLabel); body.addView(razz);
        CheckBox pinap = new CheckBox(ui); pinap.setText("Also feed surplus Pinap berries"); pinap.setChecked(false); body.addView(pinap);
        EditText pinapReserve = numberField(ui, "50");
        TextView pinapLabel = new TextView(ui); pinapLabel.setText("Pinap Berry reserve (0–1000)"); body.addView(pinapLabel); body.addView(pinapReserve);
        TextView status = new TextView(ui); status.setText(OneShotAutomation.remoteFeedStatus()); body.addView(status);
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start feed"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop feed"); body.addView(stop);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("Remote Gym Feeding").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean running = OneShotAutomation.remoteFeedRunning();
            SettingsUi.enabled(nanab, !running); SettingsUi.enabled(razz, !running); pinap.setEnabled(!running);
            SettingsUi.enabled(pinapReserve, !running && pinap.isChecked());
            start.setEnabled(!running); stop.setEnabled(running);
            status.setText(OneShotAutomation.remoteFeedStatus());
        };
        Runnable refresh = new Runnable() { public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } } };
        pinap.setOnCheckedChangeListener((v, on) -> update.run());
        start.setOnClickListener(v -> {
            int nanabReserve, razzReserve;
            try { nanabReserve = parseReserve(nanab.getText().toString()); }
            catch (IllegalArgumentException invalid) { nanab.setError(invalid.getMessage()); return; }
            try { razzReserve = parseReserve(razz.getText().toString()); }
            catch (IllegalArgumentException invalid) { razz.setError(invalid.getMessage()); return; }
            boolean feedPinap = pinap.isChecked();
            int pinapReserveValue;
            if (feedPinap) {
                try { pinapReserveValue = parseReserve(pinapReserve.getText().toString()); }
                catch (IllegalArgumentException invalid) { pinapReserve.setError(invalid.getMessage()); return; }
            } else {
                pinapReserveValue = reserveOr(pinapReserve.getText().toString(), 50);
            }
            try { OneShotAutomation.startRemoteFeed(nanabReserve, razzReserve, feedPinap, pinapReserveValue); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { OneShotAutomation.stopRemoteFeed(); update.run(); });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog);
            Theme.card(dialog);
            handler.post(refresh);
        });
        dialog.show();
    }

    private static EditText numberField(Context ui, String initial) {
        EditText field = new EditText(ui); field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER); field.setText(initial); return field;
    }

    private static int parseReserve(String value) {
        try { int n = Integer.parseInt(value.trim()); if (n >= 0 && n <= 1000) return n; }
        catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException("Enter a whole number from 0 to 1000.");
    }

    private static int reserveOr(String value, int fallback) {
        try { int n = Integer.parseInt(value.trim()); if (n >= 0 && n <= 1000) return n; }
        catch (NumberFormatException ignored) {}
        return fallback;
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null || message.isEmpty() ? "Could not start." : message, Toast.LENGTH_SHORT).show();
    }
}
