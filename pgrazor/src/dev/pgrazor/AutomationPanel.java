package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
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
 * Chrome follows {@link MapTheme}; polling and dialogs stay scoped through {@link DialogLifecycle}.
 */
public final class AutomationPanel {
    private AutomationPanel() {}

    private enum Display { SHARED, DEDICATED, TRADE, INCENSE }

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
            EzDailies::running,EzDailies::status,EzDailiesDialog::show),
        new Task("Catching","auto-shundo.png",true,true,"Shiny Sniper","Experimental · teleports to spawns and catches the shiny ones",
            ShundoSniper::active,ShundoSniper::overlayStep,ShundoSniper::show,Display.DEDICATED),
        new Task("Catching","auto-shiny-scan.png",true,false,"Shiny Scanner","Experimental · checks wild Pokémon within 80 m for shinies",
            ShinyScanner::enabled,ShinyScanner::status,ShinyScanner::show,Display.DEDICATED),
        new Task("Battles","auto-raid.png",false,true,"Auto-Raid","Joins nearby raids of the tiers and bosses you pick",
            AutoRaid::running,AutoRaid::status,AutoRaidDialog::show),
        new Task("Battles","auto-rocket.png",false,true,"Auto Rocket","Battles Team GO Rocket at nearby PokéStops",
            AutoRocket::running,AutoRocket::status,AutoRocketDialog::show),
        new Task("Battles","auto-max.png",false,true,"Auto Max","Joins Max Battles at nearby Power Spots",
            AutoMax::running,AutoMax::status,AutoMaxDialog::show),
        new Task("Battles","gym.png",false,true,"Auto Gym","Battles gyms in an area and places defenders",
            AutoGym::running,AutoGym::status,AutoGymDialog::show),
        new Task("Exploring","auto-tour.png",false,true,"PokéStop Tour","Visits a GPX list of PokéStops to stamp or spin them",
            StampRally::running,StampRally::status,StampRallyDialog::show),
        new Task("Exploring","auto-incense.png",false,true,"Daily Incense Session","Walks a straight line while Daily Adventure Incense is active",
            OneShotAutomation::incenseRunning,OneShotAutomation::incenseStatus,AutomationPanel::showIncense,Display.INCENSE),
        new Task("Gyms, Friends & Pokémon","gym.png",false,false,"My gym defenders","Placement timers, estimated coins and battle requests",
            ()->false,()->"",DefenderPanel::show),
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
        Context ui=MapTheme.wrap(activity);
        int pad=MapTheme.dp(ui,16);
        LinearLayout panel=new LinearLayout(ui);panel.setOrientation(LinearLayout.VERTICAL);
        CheckBox filter=new CheckBox(ui);filter.setChecked(activeOnly);filter.setMinHeight(MapTheme.dp(ui,48));
        LinearLayout.LayoutParams filterParams=new LinearLayout.LayoutParams(-1,-2);filterParams.leftMargin=pad;
        panel.addView(filter,filterParams);
        LinearLayout body=new LinearLayout(ui);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad,0,pad,pad);
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Automation").setView(panel)
            .setPositiveButton("Close",null).create();
        List<Runnable> recolor=new ArrayList<>();
        List<TextView> headings=new ArrayList<>();
        List<BooleanSupplier> updates=new ArrayList<>();
        String last=null;
        for(Task task:TASKS){
            if(!task.group.equals(last)){
                TextView heading=SettingsUi.sectionLabel(ui,task.group);
                heading.setPadding(MapTheme.dp(ui,4),last==null?0:MapTheme.dp(ui,12),0,MapTheme.dp(ui,6));
                body.addView(heading);headings.add(heading);last=task.group;
            }
            updates.add(taskRow(activity,ui,body,dialog,recolor,task,filter));
        }
        TextView empty=SettingsUi.caption(ui,"Nothing is running. Clear the filter to see all tasks.");
        empty.setPadding(0,pad,0,pad);body.addView(empty);
        Handler handler=new Handler(Looper.getMainLooper());
        Runnable refresh=new Runnable(){
            public void run(){
                handler.removeCallbacks(this);
                if(!dialog.isShowing())return;
                boolean only=filter.isChecked();
                int count=0;
                for(TextView heading:headings)heading.setVisibility(only?View.GONE:View.VISIBLE);
                for(BooleanSupplier update:updates)if(update.getAsBoolean())count++;
                String text="Running only ("+count+")";
                if(!text.contentEquals(filter.getText()))filter.setText(text);
                empty.setVisibility(only&&count==0?View.VISIBLE:View.GONE);
                handler.postDelayed(this,1000);
            }
        };
        filter.setOnCheckedChangeListener((v,on)->{scroll.scrollTo(0,0);refresh.run();});
        DialogLifecycle.bind(activity,dialog,()->handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d->{
            MapTheme.style(panel);MapTheme.styleButtons(dialog);
            for(TextView heading:headings)heading.setTextColor(SettingsUi.accent());
            for(Runnable r:recolor)r.run();
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
            refresh.run();
        });
        dialog.show();
    }

    private static BooleanSupplier taskRow(Activity activity,Context ui,LinearLayout body,AlertDialog dialog,
                                    List<Runnable> recolor,Task task,CheckBox filter){
        String name=task.name,icon=task.icon;
        LinearLayout row = new LinearLayout(ui); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(MapTheme.dp(ui, 60)); row.setPadding(MapTheme.dp(ui, 10), MapTheme.dp(ui, 8), MapTheme.dp(ui, 8), MapTheme.dp(ui, 8));
        row.setClickable(true); row.setFocusable(true); row.setContentDescription(name);
        LinearLayout tile = new LinearLayout(ui); tile.setGravity(Gravity.CENTER);
        ImageView image = new ImageView(ui); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Bitmap bitmap = null;
        try (java.io.InputStream in = PgAssets.open(ui, "pgrazor/map-icons/" + icon)) { bitmap = BitmapFactory.decodeStream(in); }
        catch (Exception missing) { }
        if (bitmap != null) {
            image.setImageBitmap(bitmap); tile.addView(image, new LinearLayout.LayoutParams(MapTheme.dp(ui, 28), MapTheme.dp(ui, 28)));
            if (task.tint) recolor.add(() -> image.setColorFilter(SettingsUi.accent(), PorterDuff.Mode.SRC_IN));  // white art: theme accent
        } else {
            MenuIcon glyph = new MenuIcon(ui, MenuIcon.AUTOMATION); glyph.accent = true;
            tile.addView(glyph, new LinearLayout.LayoutParams(MapTheme.dp(ui, 20), MapTheme.dp(ui, 20)));
        }
        row.addView(tile, new LinearLayout.LayoutParams(MapTheme.dp(ui, 40), MapTheme.dp(ui, 40)));
        LinearLayout texts = new LinearLayout(ui); texts.setOrientation(LinearLayout.VERTICAL); texts.setPadding(MapTheme.dp(ui, 12), 0, 0, 0);
        TextView title = new TextView(ui); title.setText(name); title.setTextSize(15); title.setTypeface(SettingsUi.medium()); texts.addView(title);
        TextView line = new TextView(ui); line.setTextSize(12); line.setMaxLines(2);
        line.setEllipsize(android.text.TextUtils.TruncateAt.END); texts.addView(line);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(new SettingsUi.Chevron(ui), new LinearLayout.LayoutParams(MapTheme.dp(ui, 24), MapTheme.dp(ui, 24)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = MapTheme.dp(ui, 6); body.addView(row, params);
        recolor.add(() -> {
            row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(ui)));
            tile.setBackground(SettingsUi.rounded(ui, SettingsUi.accentSoft(), 10));
        });
        row.setOnClickListener(v->{
            if(task.blocked()){toast(activity,Control.NEEDS_SPOOFING);return;}
            dialog.dismiss();task.open.accept(activity);
        });
        return ()->{
            boolean active=task.running.getAsBoolean();
            boolean blocked=!active&&task.travel&&!Control.desiredEnabled();
            row.setVisibility(!filter.isChecked()||active?View.VISIBLE:View.GONE);
            if(row.getVisibility()==View.GONE)return active;
            String detail=active?task.status.get():blocked?"Needs Location spoofing":task.about;
            if(active&&(detail==null||detail.isEmpty()))detail="Running";
            if(!detail.contentEquals(line.getText())){
                line.setText(detail);
            }
            if(title.isActivated()!=active){
                title.setActivated(active);title.setText(active?name+" · Running":name);
            }
            String description=title.getText()+", "+detail;
            if(!description.contentEquals(row.getContentDescription()))row.setContentDescription(description);
            int color=active?SettingsUi.accent():SettingsUi.muted();
            if(line.getCurrentTextColor()!=color)line.setTextColor(color);
            row.setAlpha(blocked?.65f:1f);
            return active;
        };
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
        Task first=null,recent=null;
        int count=0;
        for(Task task:TASKS){
            if(task.running.getAsBoolean()){
                count++;
                if(first==null && task.display!=Display.DEDICATED)first=task;
            }else if(task.display==Display.TRADE && Trade.overlayVisible())recent=task;
            else if(task.display==Display.INCENSE && OneShotAutomation.idleBlocked())recent=task;
        }
        if(first==null){
            if(Control.recorder.active()&&recent==null)
                return new Status("Recording · "+RouteStart.distance(Control.recorder.distance())+"\nTap to mark a stop or finish",WalkRecorderDialog::show);
            if(Control.engine.walking){
                MotionEngine.RouteProgress walk=Control.engine.routeProgress();
                if(walk.userWalk)return new Status(AutoWalkDialog.progressText(walk),AutoWalkDialog::show);
            }
            if(recent==null)return null;
            first=recent;
        }
        String detail=first.display==Display.TRADE?Trade.overlayStatus():
            first.display==Display.INCENSE?OneShotAutomation.overlayStatus():first.status.get();
        String title=first.name;
        if(detail!=null&&!detail.trim().isEmpty())title+=" · "+detail;
        if(count>1 && first!=recent)return new Status(count+" running · View all\n"+title,AutomationPanel::showActive);
        return new Status(title,first.open);
    }

    public static void showIncense(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = MapTheme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView description = new TextView(ui);
        description.setText("Activate Daily Adventure Incense in the game first. This steers a straight line at 10.5 km/h "
            + "for up to 15 minutes, or 30 when an event doubles the incense. Stop any time. "
            + "Galarian birds open automatically for you to handle. Walking and VGP stop. Move the joystick to resume idle walking.");
        body.addView(description);
        TextView headingLabel = new TextView(ui); headingLabel.setText("Heading (0–359°)"); body.addView(headingLabel);
        EditText headingInput = new EditText(ui); headingInput.setSingleLine(true);
        headingInput.setInputType(InputType.TYPE_CLASS_NUMBER); headingInput.setText(defaultHeading());
        body.addView(headingInput);
        CheckBox longSession = new CheckBox(ui); longSession.setText("30-minute session"); body.addView(longSession);
        TextView status = new TextView(ui); status.setText(OneShotAutomation.incenseStatus()); body.addView(status);
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start session"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop session"); body.addView(stop);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Daily Incense Session").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean running = OneShotAutomation.incenseRunning();
            SettingsUi.enabled(headingInput, !running); longSession.setEnabled(!running);
            start.setEnabled(!running); stop.setEnabled(running||OneShotAutomation.idleBlocked());
            status.setText(OneShotAutomation.incenseStatus());
        };
        Runnable refresh = new Runnable() { public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } } };
        start.setOnClickListener(v -> {
            int heading;
            try { heading = parseHeading(headingInput.getText().toString()); }
            catch (IllegalArgumentException invalid) { headingInput.setError(invalid.getMessage()); return; }
            try { OneShotAutomation.startIncense(heading, longSession.isChecked() ? 30 : 15); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { OneShotAutomation.stopIncense(); update.run(); });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            MapTheme.style(body); MapTheme.styleButtons(dialog);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
            handler.post(refresh);
        });
        dialog.show();
    }

    /** Remote Gym Feeding: one batch across currently defended gyms, using surplus berries. */
    public static void showRemoteFeed(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = MapTheme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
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
        Button read = new Button(ui); read.setText("Refresh defenders only"); read.setAllCaps(false); body.addView(read);
        read.setOnClickListener(v->{try{OneShotAutomation.readDefenders();}catch(IllegalStateException e){toast(activity,e.getMessage());}});
        Button defenders=new Button(ui);defenders.setAllCaps(false);defenders.setText("My gym defenders");body.addView(defenders);
        defenders.setOnClickListener(v->DefenderPanel.show(activity));
        Button slotter=new Button(ui);slotter.setAllCaps(false);slotter.setText("Nearby feeding & auto-placement settings");body.addView(slotter);
        slotter.setOnClickListener(v->GymAutomationSettings.show(activity));
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start feed"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop feed"); body.addView(stop);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Remote Gym Feeding").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean running = OneShotAutomation.remoteFeedRunning();
            read.setEnabled(!running);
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
            MapTheme.style(body); MapTheme.styleButtons(dialog);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
            handler.post(refresh);
        });
        dialog.show();
    }

    private static EditText numberField(Context ui, String initial) {
        EditText field = new EditText(ui); field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER); field.setText(initial); return field;
    }

    /** The current engine bearing is the sensible default, falling back to due north if non-finite. */
    private static String defaultHeading() {
        double bearing = Control.engine.bearing;
        if (!Double.isFinite(bearing)) return "0";
        int heading = (((int) Math.round(bearing)) % 360 + 360) % 360;
        return String.valueOf(heading);
    }

    private static int parseHeading(String value) {
        try { int n = Integer.parseInt(value.trim()); if (n >= 0 && n <= 359) return n; }
        catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException("Enter a heading from 0 to 359.");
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
