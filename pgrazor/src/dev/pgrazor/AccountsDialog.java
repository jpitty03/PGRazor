package dev.pgrazor;

import android.app.*;
import android.widget.*;
import android.view.Gravity;
import java.util.Locale;

/** Account chooser; authentication remains in the game's Google/PTC sign-in flow. */
final class AccountsDialog {
    static void show(Activity activity) {
        android.content.Context ui=Theme.wrap(activity);
        LinearLayout body=new LinearLayout(ui);body.setOrientation(1);int pad=Theme.dp(ui,16);body.setPadding(pad,pad,pad,pad);
        TextView status=new TextView(ui);status.setText(AccountProfiles.status());status.setTextSize(16);body.addView(status);
        TextView explanation=new TextView(ui);
        explanation.setText("Each account keeps its own settings, location and sign-in. Switching restarts the game.");
        explanation.setPadding(0,pad/2,0,pad/2);body.addView(explanation);
        // Global settings: every account uses the main account's settings; each keeps its own for later.
        LinearLayout globalRow=new LinearLayout(ui);globalRow.setOrientation(0);globalRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView globalLabel=new TextView(ui);globalLabel.setText("Global settings");globalLabel.setTextSize(16);globalRow.addView(globalLabel,new LinearLayout.LayoutParams(0,-2,1));
        Switch global=new Switch(ui);global.setContentDescription("Global settings");global.setChecked(AccountProfiles.globalSettings());globalRow.addView(global);body.addView(globalRow);
        TextView globalNote=new TextView(ui);globalNote.setText("All accounts use the main account's settings.");body.addView(globalNote);
        CheckBox syncLocation=new CheckBox(ui);syncLocation.setText("Sync location across accounts");
        syncLocation.setContentDescription("Sync location across accounts");syncLocation.setChecked(AccountProfiles.globalLocation());
        body.addView(syncLocation);
        TextView syncLocationNote=new TextView(ui);syncLocationNote.setText("All accounts use the main account's location.");
        syncLocationNote.setPadding(0,0,0,pad/2);body.addView(syncLocationNote);
        TextView orderNote=new TextView(ui);orderNote.setText("Drag the handle to change the order.");body.addView(orderNote);
        // Only profiles belong to the reorderable group. The whole form shares one scroll
        // range so the header and account actions cannot squeeze that group down to zero.
        LinearLayout rows=new LinearLayout(ui);rows.setOrientation(1);body.addView(rows);
        AccountProfileStore store=AccountProfiles.store();
        java.util.ArrayList<Button> switches=new java.util.ArrayList<>();
        java.util.LinkedHashMap<String,TextView> labels=new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,TextView> detailsMap=new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,TextView> coordsMap=new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,String> names=new java.util.LinkedHashMap<>();
        java.util.IdentityHashMap<android.view.View,String> rowIds=new java.util.IdentityHashMap<>();
        Runnable marks=()->{for(java.util.Map.Entry<String,TextView> e:labels.entrySet())e.getValue().setText(title(e.getKey(),names.get(e.getKey())));
            for(java.util.Map.Entry<String,TextView> e:coordsMap.entrySet())bindCoords(store,e.getKey(),e.getValue());};
        DragReorder drag=new DragReorder(rows,()->{
            java.util.ArrayList<String> order=new java.util.ArrayList<>();
            for(int i=0;i<rows.getChildCount();i++){String id=rowIds.get(rows.getChildAt(i));if(id!=null)order.add(id);}
            AccountProfiles.reorder(order);});
        if(store!=null)for(AccountProfileStore.Profile profile:store.list()){
            LinearLayout row=new LinearLayout(ui);row.setOrientation(0);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(0,pad/4,0,pad/4);
            rowIds.put(row,profile.id);
            DragReorder.Grip grip=new DragReorder.Grip(ui,profile.label);row.addView(grip,new LinearLayout.LayoutParams(Theme.dp(activity,36),Theme.dp(activity,48)));
            LinearLayout info=new LinearLayout(ui);info.setOrientation(1);row.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView label=new TextView(ui);label.setText(title(profile.id,profile.label));label.setTextSize(17);info.addView(label);
            labels.put(profile.id,label);names.put(profile.id,profile.label);
            TextView detail=new TextView(ui);bindDetail(profile,detail);info.addView(detail);detailsMap.put(profile.id,detail);
            TextView coords=new TextView(ui);bindCoords(store,profile.id,coords);info.addView(coords);coordsMap.put(profile.id,coords);
            Button change=new Button(ui);change.setText("Switch");row.addView(change);
            boolean current=profile.id.equals(AccountProfiles.currentId());
            change.setVisibility(current?android.view.View.INVISIBLE:android.view.View.VISIBLE);
            change.setEnabled(AccountProfiles.canSwitch()&&!current);
            if(!current)switches.add(change);
            change.setOnClickListener(v->confirm(activity,profile));
            Button more=new Button(ui);more.setText("⋯");more.setMinWidth(0);more.setMinimumWidth(0);more.setContentDescription("More for "+profile.label);
            row.addView(more,new LinearLayout.LayoutParams(Theme.dp(activity,52),-2));
            more.setOnClickListener(v->{
                java.util.ArrayList<String> options=new java.util.ArrayList<>();java.util.ArrayList<Runnable> actions=new java.util.ArrayList<>();
                options.add("Rename");actions.add(()->{EditText name=new EditText(ui);name.setSingleLine(true);name.setText(names.get(profile.id));editor(activity,Theme.builder(ui).setTitle("Account name").setView(name).setNegativeButton("Cancel",null).setPositiveButton("Save",(d,w)->{String value=name.getText().toString();AccountProfiles.rename(profile.id,value,()->{names.put(profile.id,value);label.setText(title(profile.id,value));});}).create());});
                if(PtcImport.imported(profile.id)){
                    options.add("Update saved PTC password");
                    actions.add(()->editPtcPassword(activity,profile.id));
                    boolean browser=PtcImport.browserSignIn(activity,profile.id);
                    options.add(browser?"Use saved PTC login next time":"Use browser for PTC sign-in");
                    actions.add(()->{
                        PtcImport.setBrowserSignIn(activity,profile.id,!browser);
                        Toast.makeText(activity,browser?"Next sign-in uses the saved login":"Next sign-in opens in your browser",Toast.LENGTH_SHORT).show();
                    });
                }
                if(!profile.id.equals(AccountProfiles.mainId())&&AccountProfiles.canSwitch()){
                    options.add("Make main\nShares its settings and location");
                    actions.add(()->apply(activity,AccountProfiles.globalSettings(),AccountProfiles.globalLocation(),profile.id,names.get(profile.id),marks,null));
                }
                if(AccountProfiles.canDelete(profile.id)){
                    options.add("Delete\nRemoves it from this device only");
                    actions.add(()->confirmation(activity,Theme.builder(ui).setTitle("Delete "+names.get(profile.id)+"?")
                        .setMessage("Remove this saved sign-in, settings, location, favorites and routes from this device? Your Pokémon GO account will not be deleted."
                            +deleteSharedNote(profile.id,names.get(AccountProfiles.currentId())))
                        .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w)->AccountProfiles.delete(activity,profile.id,()->{switches.remove(change);rows.removeView(row);rowIds.remove(row);labels.remove(profile.id);detailsMap.remove(profile.id);coordsMap.remove(profile.id);marks.run();})).create()));
                }
                choose(activity,names.get(profile.id),options.toArray(new String[0]),i->actions.get(i).run());
            });
            rows.addView(row);drag.grip(row,grip);
        }
        global.setOnCheckedChangeListener((v,checked)->{if(checked==AccountProfiles.globalSettings())return;
            String main=AccountProfiles.mainId();apply(activity,checked,AccountProfiles.globalLocation(),main,names.get(main),marks,()->global.setChecked(!checked));});
        syncLocation.setOnCheckedChangeListener((v,checked)->{if(checked==AccountProfiles.globalLocation())return;
            String main=AccountProfiles.mainId();apply(activity,AccountProfiles.globalSettings(),checked,main,names.get(main),marks,()->syncLocation.setChecked(!checked));});
        Button add=new Button(ui);add.setText("Add account");add.setEnabled(AccountProfiles.canSwitch());body.addView(add);
        Button importCsv=new Button(ui);importCsv.setText(NewFeatures.label("Import PTC accounts (CSV)"));importCsv.setEnabled(AccountProfiles.canSwitch());body.addView(importCsv);
        importCsv.setOnClickListener(v->{
            if(PtcImport.running()){PtcImport.stop();return;}
            CheckBox setup=new CheckBox(ui);setup.setText(NewFeatures.label("Set up new accounts"));
            TextView note=new TextView(ui);note.setText("Accepts the game's terms, picks a look and a starter, and sets the trainer name (the trainerName column, or a generated one).");
            LinearLayout options=new LinearLayout(ui);options.setOrientation(LinearLayout.VERTICAL);int optionPad=Theme.dp(ui,20);options.setPadding(optionPad,0,optionPad,0);options.addView(setup);options.addView(note);
            editor(activity,Theme.builder(ui).setTitle("Import PTC accounts").setMessage("Pick a CSV file with a username,password header. Each account is signed in once, then the game returns to this account.")
                .setView(options).setNegativeButton("Cancel",null).setPositiveButton("Pick file",(d,w)->PtcImport.pick(activity,setup.isChecked())).create());
        });
        Button reset=new Button(ui);reset.setText("Reset sign-in choices");body.addView(reset);
        reset.setOnClickListener(v->confirmation(activity,Theme.builder(ui).setTitle("Reset sign-in choices?")
            .setMessage("The game will restart and ask for your date of birth again. Enter your own date of birth to see the sign-in methods available to you.")
            .setNegativeButton("Cancel",null).setPositiveButton("Reset",(d,w)->AccountProfiles.resetSignIn()).create()));
        add.setOnClickListener(v->{
            EditText label=new EditText(ui);label.setSingleLine(true);label.setHint("Account name");
            editor(activity,Theme.builder(ui).setTitle("Add account")
                .setMessage("Create a separate profile, then sign in with Google or PTC.").setView(label)
                .setNegativeButton("Cancel",null).setPositiveButton("Continue",(d,w)->{
                    try{
                        String name=label.getText().toString().trim();
                        AccountProfiles.add(activity,name.isEmpty()?"New account":name);
                    }catch(Exception error){Toast.makeText(activity,"Could not add account",Toast.LENGTH_SHORT).show();}
                }).create());
        });
        AlertDialog dialog=Theme.builder(ui).setTitle("Accounts").setView(Theme.scrollable(body)).setPositiveButton("Close",null).create();
        android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        // This dialog belongs to the activity, not the disposable Pad. Keep the same rows
        // and scroll position beneath an open editor, even across repeated app switches.
        class Refresh implements Runnable {
            boolean paused;
            void pause(){paused=true;handler.removeCallbacks(this);}
            void resume(){paused=false;handler.removeCallbacks(this);handler.post(this);}
            public void run(){
                if(paused || !dialog.isShowing())return;
                status.setText(PtcImport.running()?PtcImport.status():AccountProfiles.status());
                NewFeatures.setLabel(importCsv,PtcImport.running()?"Stop import":"Import PTC accounts (CSV)");importCsv.setEnabled(PtcImport.running()||AccountProfiles.canSwitch());
                boolean enabled=AccountProfiles.canSwitch();add.setEnabled(enabled);global.setEnabled(enabled);syncLocation.setEnabled(enabled);
                reset.setEnabled(AccountProfiles.canResetSignIn());reset.setVisibility(enabled?android.view.View.GONE:android.view.View.VISIBLE);
                for(Button button:switches)button.setEnabled(enabled);
                if(store!=null)for(java.util.Map.Entry<String,TextView> entry:detailsMap.entrySet()){AccountProfileStore.Profile p=store.get(entry.getKey());if(p!=null)bindDetail(p,entry.getValue());}
                handler.postDelayed(this,500);
            }
        }
        Refresh refresh=new Refresh();
        dialog.setOnShowListener(d->{
            Theme.fullScreen(dialog);Theme.style(body);Theme.chrome(dialog);
            if(!refresh.paused)refresh.resume();
        });
        DialogLifecycle.bindRetained(activity,dialog,refresh::pause,()->{
            refresh.resume();
            Control.event("dialog-restored","ACCOUNTS");
        });
        dialog.show();
    }

    private static void editPtcPassword(Activity activity,String profileId){
        String username=PtcLogins.username(profileId);
        if(username==null)return;
        android.content.Context ui=Theme.wrap(activity);
        EditText password=new EditText(ui);
        password.setSingleLine(true);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setHint("PTC password");
        password.setSaveEnabled(false);
        AlertDialog dialog=Theme.builder(ui).setTitle("Update saved PTC password")
            .setMessage("Enter the password for "+username+". It will be used the next time sign-in opens.")
            .setView(password).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=password.getText().toString();
            if(!PtcLogins.valid(username,value)){password.setError("Enter a password of 1 to 256 characters");return;}
            PtcImport.updatePassword(activity,profileId,username,value);
            dialog.dismiss();
        }));
        editor(activity,dialog);
    }

    private static void editor(Activity activity,AlertDialog dialog){
        DialogLifecycle.bindRetained(activity,dialog,()->{},()->{});
        dialog.show();
    }

    // Returning to Accounts must never bring back a pending Switch, Delete, Reset or Restart.
    private static void confirmation(Activity activity,AlertDialog dialog){
        // Cancel also rolls back the pending global settings toggle via its OnCancelListener.
        DialogLifecycle.bind(activity,dialog,null,()->true,dialog::cancel,()->{});
        dialog.show();
    }
    private static String title(String id,String label){
        return label+(id.equals(AccountProfiles.currentId())?" (current)":"")+(id.equals(AccountProfiles.mainId())?" · Main":"");
    }
    /** The in-game trainer name and level, once seen. */
    private static void bindDetail(AccountProfileStore.Profile profile,TextView detail){
        StringBuilder text=new StringBuilder();
        if(!profile.trainer.isEmpty())text.append(profile.trainer);
        if(profile.level>0)text.append(text.length()>0?" · ":"").append("Level ").append(profile.level);
        if(text.length()==0&&!profile.bound())text.append("Not signed in yet");
        String value=text.toString();
        if(!value.contentEquals(detail.getText()))detail.setText(value);
        detail.setVisibility(value.isEmpty()?android.view.View.GONE:android.view.View.VISIBLE);
    }
    private static void choose(Activity activity,String title,String[] options,java.util.function.IntConsumer pick){
        AlertDialog d=Theme.builder(Theme.wrap(activity)).setTitle(title).setNegativeButton("Cancel",null).create();
        ChoiceList.attach(d,options,pick);
        d.setOnShowListener(x->{Theme.chrome(d);Theme.card(d);});
        editor(activity,d);
    }
    private static void bindCoords(AccountProfileStore store,String profileId,TextView coords){
        if(store==null){coords.setVisibility(android.view.View.GONE);return;}
        try{
            String owner=store.locationOwner(profileId);
            android.util.AtomicFile f=new android.util.AtomicFile(store.dataFile(owner,AccountProfiles.LOCATION_FILE));
            LocationState location=LocationState.decode(new String(f.readFully(),java.nio.charset.StandardCharsets.UTF_8));
            String suffix=AccountProfiles.globalLocation()&&!owner.equals(profileId)?" (synced)":"";
            coords.setText(String.format(Locale.US,"%.5f, %.5f%s",location.latitude,location.longitude,suffix));
            coords.setVisibility(android.view.View.VISIBLE);
        }catch(Exception ignored){coords.setVisibility(android.view.View.GONE);}
    }
    private static String deleteSharedNote(String profileId,String currentName){
        boolean settings=AccountProfiles.deleteTakesSettings(profileId),location=AccountProfiles.deleteTakesLocation(profileId);
        if(!settings&&!location)return "";
        String what=settings&&location?"global settings and synced location":settings?"global settings":"synced location";
        String own=settings&&location?"saved settings and location":settings?"saved settings":"saved location";
        return "\n\n"+currentName+" becomes the main account and keeps the "+what+" in use now, replacing its own "+own+".";
    }
    /** Saves the global-settings/location choice, asking first when it means restarting with other files. */
    private static void apply(Activity activity,boolean on,boolean syncLocation,String main,String mainName,Runnable saved,Runnable cancelled){
        boolean settingsChange=AccountProfiles.settingsOwnerChanges(on,main);
        boolean locationChange=AccountProfiles.locationOwnerChanges(syncLocation,main);
        if(!settingsChange&&!locationChange){AccountProfiles.setGlobalSettings(on,syncLocation,main,saved);return;}
        String title,message;
        if(settingsChange&&locationChange){
            title="Restart to apply changes?";
            boolean usingMain=on&&syncLocation;
            message=usingMain
                ?"The game restarts and this account uses "+mainName+"'s settings and spoofed location. This account's own settings and location are kept for when global options are off."
                :"The game restarts to load this account's updated settings and spoofed location.";
        }else if(settingsChange){
            title="Restart to load settings?";
            message=on
                ?"The game restarts and this account uses "+mainName+"'s settings and GPX routes. Its own settings are kept for when global settings are off; its GPX routes join the shared list."
                :"The game restarts with this account's own settings.";
        }else{
            title="Restart to sync location?";
            message=syncLocation
                ?"The game restarts and this account uses "+mainName+"'s spoofed location. This account's own saved location is kept for when sync location is off."
                :"The game restarts with this account's own saved location.";
        }
        confirmation(activity,Theme.builder(Theme.wrap(activity)).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel",(d,w)->{if(cancelled!=null)cancelled.run();})
            .setOnCancelListener(d->{if(cancelled!=null)cancelled.run();})
            .setPositiveButton("Restart",(d,w)->AccountProfiles.setGlobalSettings(on,syncLocation,main,saved)).create());
    }
    private static void confirm(Activity activity,AccountProfileStore.Profile profile){
        String detail=AccountProfiles.globalLocation()
            ?"Movement and automation will stop. The game will restart with this account's saved sign-in at the synced location. Sign in if this account hasn't been saved yet."
            :"Movement and automation will stop. The game will restart with this account's saved sign-in and location. Sign in if this account hasn't been saved yet.";
        confirmation(activity,Theme.builder(Theme.wrap(activity)).setTitle("Switch to "+profile.label+"?")
            .setMessage(detail)
            .setNegativeButton("Cancel",null).setPositiveButton("Switch",(d,w)->AccountProfiles.switchTo(activity,profile.id)).create());
    }
}
