package dev.pgrazor;

import android.app.*;
import android.icu.lang.UCharacter;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.Locale;

/** Account chooser; authentication remains in the game's Google/PTC sign-in flow. */
final class AccountsDialog {
    static void show(Activity activity) {
        android.content.Context ui=MapTheme.wrap(activity);
        LinearLayout body=new LinearLayout(ui);body.setOrientation(1);int pad=MapTheme.dp(activity,16);body.setPadding(pad,pad,pad,pad);
        AccountProfileStore store=AccountProfiles.store();
        java.util.List<AccountProfileStore.Profile> profiles=store==null?java.util.Collections.emptyList():store.list();
        boolean searchable=profiles.size()>5;
        // With the keyboard open, only the search bar should compete with the scrolling results.
        LinearLayout details=searchable?new LinearLayout(ui):body;
        if(searchable)details.setOrientation(LinearLayout.VERTICAL);
        TextView status=new TextView(ui);status.setText(AccountProfiles.status());status.setTextSize(16);details.addView(status);
        TextView explanation=new TextView(ui);
        explanation.setText("Each account keeps its settings, location and saved sign-in. Switching restarts the game. Sign in once per account; expired sessions may require sign-in again.");
        explanation.setPadding(0,pad,0,pad);details.addView(explanation);
        // Global settings: every account uses the main account's settings; each keeps its own for later.
        LinearLayout globalRow=new LinearLayout(ui);globalRow.setOrientation(0);globalRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView globalLabel=new TextView(ui);globalLabel.setText("Global settings");globalLabel.setTextSize(16);globalRow.addView(globalLabel,new LinearLayout.LayoutParams(0,-2,1));
        Switch global=new Switch(ui);global.setContentDescription("Global settings");global.setChecked(AccountProfiles.globalSettings());globalRow.addView(global);details.addView(globalRow);
        TextView globalNote=new TextView(ui);globalNote.setText("Every account uses the main account's settings. Each account's own settings come back when this is off.");
        globalNote.setPadding(0,0,0,pad/2);details.addView(globalNote);
        CheckBox syncLocation=new CheckBox(ui);syncLocation.setText("Sync location across accounts");
        syncLocation.setContentDescription("Sync location across accounts");syncLocation.setChecked(AccountProfiles.globalLocation());
        details.addView(syncLocation);
        TextView syncLocationNote=new TextView(ui);syncLocationNote.setText("Every account uses the main account's spoofed location. Each account's own saved location comes back when this is off.");
        syncLocationNote.setPadding(0,0,0,pad/2);details.addView(syncLocationNote);
        ScrollView scroll=new ScrollView(ui);
        LinearLayout rows=new LinearLayout(ui);rows.setOrientation(LinearLayout.VERTICAL);
        LinearLayout content=searchable?new LinearLayout(ui):rows;
        if(searchable)content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        java.util.ArrayList<Button> switches=new java.util.ArrayList<>();
        java.util.LinkedHashMap<Button,String> deletions=new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,TextView> labels=new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,TextView> coordsMap=new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,Button> mains=new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,String> names=new java.util.LinkedHashMap<>();
        ProfileSearch search=searchable?new ProfileSearch(body,content,rows,names):null;
        if(searchable)content.addView(rows);
        body.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        Runnable marks=()->{for(java.util.Map.Entry<String,TextView> e:labels.entrySet())e.getValue().setText(title(e.getKey(),names.get(e.getKey())));
            for(java.util.Map.Entry<String,TextView> e:coordsMap.entrySet())bindCoords(store,e.getKey(),e.getValue());
            for(java.util.Map.Entry<String,Button> e:mains.entrySet())e.getValue().setVisibility(e.getKey().equals(AccountProfiles.mainId())?android.view.View.GONE:android.view.View.VISIBLE);
            if(search!=null)search.refresh();};
        for(AccountProfileStore.Profile profile:profiles){
            LinearLayout row=new LinearLayout(ui);row.setOrientation(1);row.setPadding(0,pad/2,0,pad/2);
            if(search!=null)row.setTag(profile.id);
            TextView label=new TextView(ui);label.setText(title(profile.id,profile.label));label.setTextSize(17);row.addView(label);
            labels.put(profile.id,label);names.put(profile.id,profile.label);
            TextView coords=new TextView(ui);bindCoords(store,profile.id,coords);row.addView(coords);coordsMap.put(profile.id,coords);
            LinearLayout actions=new LinearLayout(ui);actions.setGravity(Gravity.END);row.addView(actions);
            Button rename=new Button(ui);rename.setText("Rename");actions.addView(rename);
            rename.setOnClickListener(v->{EditText name=new EditText(ui);name.setSingleLine(true);name.setText(names.get(profile.id));new AlertDialog.Builder(ui).setTitle("Account name").setView(name).setNegativeButton("Cancel",null).setPositiveButton("Save",(d,w)->{String value=name.getText().toString();AccountProfiles.rename(profile.id,value,()->{names.put(profile.id,value);label.setText(title(profile.id,value));if(search!=null)search.refresh();});}).show();});
            Button makeMain=new Button(ui);makeMain.setText("Make main");actions.addView(makeMain);mains.put(profile.id,makeMain);
            makeMain.setVisibility(profile.id.equals(AccountProfiles.mainId())?android.view.View.GONE:android.view.View.VISIBLE);
            makeMain.setOnClickListener(v->apply(activity,AccountProfiles.globalSettings(),AccountProfiles.globalLocation(),profile.id,names.get(profile.id),marks,null));
            Button change=new Button(ui);change.setText("Switch");change.setEnabled(AccountProfiles.canSwitch()&&!profile.id.equals(AccountProfiles.currentId()));actions.addView(change);
            if(!profile.id.equals(AccountProfiles.currentId()))switches.add(change);
            change.setOnClickListener(v->confirm(activity,profile));rows.addView(row);
            Button delete=new Button(ui);delete.setText("Delete");delete.setEnabled(AccountProfiles.canDelete(profile.id));actions.addView(delete);deletions.put(delete,profile.id);
            delete.setContentDescription(profile.id.equals(AccountProfiles.currentId())?"Switch accounts before deleting the current account":"Delete saved account");
            delete.setOnClickListener(v->new AlertDialog.Builder(ui).setTitle("Delete "+profile.label+"?")
                .setMessage("Remove this saved sign-in, settings, location, favorites and routes from this device? Your Pokémon GO account will not be deleted."
                    +deleteSharedNote(profile.id,names.get(AccountProfiles.currentId())))
                .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w)->AccountProfiles.delete(activity,profile.id,()->{switches.remove(change);deletions.remove(delete);rows.removeView(row);labels.remove(profile.id);coordsMap.remove(profile.id);mains.remove(profile.id);marks.run();})).show());
        }
        if(search!=null)search.refresh();
        global.setOnCheckedChangeListener((v,checked)->{if(checked==AccountProfiles.globalSettings())return;
            String main=AccountProfiles.mainId();apply(activity,checked,AccountProfiles.globalLocation(),main,names.get(main),marks,()->global.setChecked(!checked));});
        syncLocation.setOnCheckedChangeListener((v,checked)->{if(checked==AccountProfiles.globalLocation())return;
            String main=AccountProfiles.mainId();apply(activity,AccountProfiles.globalSettings(),checked,main,names.get(main),marks,()->syncLocation.setChecked(!checked));});
        LinearLayout accountActions=searchable?content:body;
        Button add=new Button(ui);add.setText("Add account");add.setEnabled(AccountProfiles.canSwitch());accountActions.addView(add);
        Button reset=new Button(ui);reset.setText("Reset sign-in choices");accountActions.addView(reset);
        if(searchable)content.addView(details);
        reset.setOnClickListener(v->new AlertDialog.Builder(ui).setTitle("Reset sign-in choices?")
            .setMessage("The game will restart and ask for your date of birth again. Enter your own date of birth to see the sign-in methods available to you.")
            .setNegativeButton("Cancel",null).setPositiveButton("Reset",(d,w)->AccountProfiles.resetSignIn()).show());
        add.setOnClickListener(v->{EditText label=new EditText(ui);label.setSingleLine(true);label.setHint("Account name");new AlertDialog.Builder(ui).setTitle("Add account").setMessage("Create a separate profile, then sign in with Google or PTC.").setView(label).setNegativeButton("Cancel",null).setPositiveButton("Continue",(d,w)->{try{String name=label.getText().toString().trim();AccountProfiles.add(activity,name.isEmpty()?"New account":name);}catch(Exception error){Toast.makeText(activity,"Could not add account",Toast.LENGTH_SHORT).show();}}).show();});
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Accounts").setView(body).setPositiveButton("Close",null).create();
        android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable refresh=new Runnable(){public void run(){
            if(!dialog.isShowing())return;
            status.setText(AccountProfiles.status());
            boolean enabled=AccountProfiles.canSwitch();add.setEnabled(enabled);global.setEnabled(enabled);syncLocation.setEnabled(enabled);
            for(Button button:mains.values())button.setEnabled(enabled);
            reset.setEnabled(AccountProfiles.canResetSignIn());reset.setVisibility(enabled?android.view.View.GONE:android.view.View.VISIBLE);
            for(Button button:switches)button.setEnabled(enabled);
            for(java.util.Map.Entry<Button,String> entry:deletions.entrySet())entry.getKey().setEnabled(AccountProfiles.canDelete(entry.getValue()));
            handler.postDelayed(this,500);
        }};
        dialog.setOnShowListener(d->{MapTheme.fullScreen(dialog);MapTheme.style(body);MapTheme.styleButtons(dialog);handler.post(refresh);});
        DialogLifecycle.bind(activity,dialog,()->handler.removeCallbacksAndMessages(null));dialog.show();
    }
    /** Only changes visibility of existing profile views, never the account store or selection. */
    private static final class ProfileSearch implements TextWatcher {
        private final LinearLayout rows,searchBar;
        private final java.util.Map<String,String> names;
        private final EditText field;
        private final Button clear;
        private final TextView matches;
        private final TextView currentOutsideFilter;
        private final TextView empty;

        ProfileSearch(LinearLayout body, LinearLayout content, LinearLayout rows, java.util.Map<String,String> names) {
            this.rows=rows;
            this.names=names;
            android.content.Context ui=body.getContext();
            searchBar=new LinearLayout(ui);
            searchBar.setOrientation(0);
            searchBar.setGravity(Gravity.CENTER_VERTICAL);
            field=new EditText(ui);
            field.setSingleLine(true);
            field.setHint("Search accounts");
            searchBar.addView(field,new LinearLayout.LayoutParams(0,-2,1));
            clear=new Button(ui);
            clear.setText("Clear search");
            clear.setOnClickListener(v->field.setText(""));
            searchBar.addView(clear);
            body.addView(searchBar);
            matches=new TextView(ui);
            content.addView(matches);
            currentOutsideFilter=new TextView(ui);
            content.addView(currentOutsideFilter);
            empty=new TextView(ui);
            content.addView(empty);
            field.addTextChangedListener(this);
        }

        void refresh() {
            boolean enabled=rows.getChildCount()>5;
            searchBar.setVisibility(enabled?View.VISIBLE:View.GONE);
            String entered=field.getText().toString();
            clear.setVisibility(enabled&&!entered.isEmpty()?View.VISIBLE:View.GONE);
            String query=enabled?normalized(entered):"";
            String current=AccountProfiles.currentId();
            boolean currentVisible=false;
            int shown=0;
            for(int i=0;i<rows.getChildCount();i++) {
                View row=rows.getChildAt(i);
                String id=(String)row.getTag();
                boolean visible=query.isEmpty()||normalized(names.get(id)).contains(query);
                row.setVisibility(visible?View.VISIBLE:View.GONE);
                if(visible) {
                    shown++;
                    if(id.equals(current))currentVisible=true;
                }
            }
            String currentName=names.get(current);
            boolean showCurrent=!query.isEmpty()&&!currentVisible&&currentName!=null;
            currentOutsideFilter.setVisibility(showCurrent?View.VISIBLE:View.GONE);
            if(showCurrent)currentOutsideFilter.setText("Current account: "+currentName);
            boolean showMatches=!query.isEmpty()&&shown>0;
            matches.setVisibility(showMatches?View.VISIBLE:View.GONE);
            if(showMatches)matches.setText(shown+(shown==1?" match":" matches"));
            boolean noMatches=!query.isEmpty()&&shown==0;
            empty.setVisibility(noMatches?View.VISIBLE:View.GONE);
            if(noMatches)empty.setText("No saved accounts match “"+entered.trim()+"”.");
        }

        @Override public void beforeTextChanged(CharSequence text,int start,int count,int after) {}
        @Override public void onTextChanged(CharSequence text,int start,int before,int count) {refresh();}
        @Override public void afterTextChanged(Editable text) {}
    }

    private static String normalized(String value) {
        if(value==null)return "";
        String folded=UCharacter.foldCase(value,true);
        StringBuilder out=new StringBuilder(folded.length());
        boolean space=false;
        for(int i=0;i<folded.length();) {
            int cp=folded.codePointAt(i);
            i+=Character.charCount(cp);
            if(Character.isWhitespace(cp)||Character.isSpaceChar(cp)) {
                space=out.length()>0;
            } else {
                if(space)out.append(' ');
                out.appendCodePoint(cp);
                space=false;
            }
        }
        return out.toString();
    }

    private static String title(String id,String label){
        return label+(id.equals(AccountProfiles.currentId())?" (current)":"")+(id.equals(AccountProfiles.mainId())?" · Main":"");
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
                ?"The game restarts and this account uses "+mainName+"'s settings. This account's own settings are kept for when global settings are off."
                :"The game restarts with this account's own settings.";
        }else{
            title="Restart to sync location?";
            message=syncLocation
                ?"The game restarts and this account uses "+mainName+"'s spoofed location. This account's own saved location is kept for when sync location is off."
                :"The game restarts with this account's own saved location.";
        }
        new AlertDialog.Builder(MapTheme.wrap(activity)).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel",(d,w)->{if(cancelled!=null)cancelled.run();})
            .setOnCancelListener(d->{if(cancelled!=null)cancelled.run();})
            .setPositiveButton("Restart",(d,w)->AccountProfiles.setGlobalSettings(on,syncLocation,main,saved)).show();
    }
    private static void confirm(Activity activity,AccountProfileStore.Profile profile){
        String detail=AccountProfiles.globalLocation()
            ?"Movement and automation will stop. The game will restart with this account's saved sign-in at the synced location. Sign in if this account hasn't been saved yet."
            :"Movement and automation will stop. The game will restart with this account's saved sign-in and location. Sign in if this account hasn't been saved yet.";
        new AlertDialog.Builder(MapTheme.wrap(activity)).setTitle("Switch to "+profile.label+"?")
            .setMessage(detail)
            .setNegativeButton("Cancel",null).setPositiveButton("Switch",(d,w)->AccountProfiles.switchTo(activity,profile.id)).show();
    }
}
