package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.app.AlertDialog;
import android.view.View;
import static dev.pgrazor.BackupReview.SCOPES;
import static dev.pgrazor.BackupReview.KEYS;
import android.view.Gravity;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** User-selected, bounded backups. Never enumerates account or game storage. */
final class SettingsBackup {
    private static final int EXPORT=71, IMPORT=72;
    private final Activity activity;
    private TextView status;
    private Button export,restore,back;
    private boolean busy;
    private android.app.AlertDialog dialog;
    SettingsBackup(Activity activity){this.activity=activity;}
    void show(){
        Context ui=Theme.wrap(activity);
        LinearLayout root=new LinearLayout(ui);root.setOrientation(LinearLayout.VERTICAL);
        int p=Theme.dp(ui,20);root.setPadding(p,p*3,p,p*2);
        root.addView(SettingsUi.title(ui,"Settings backup"));
        TextView detail=SettingsUi.caption(ui,"Save a copy outside the app before reinstalling. Backups include Favorites, saved GPX routes and gym list coordinates. Keep the file private.");
        detail.setPadding(0,p,0,p);root.addView(detail);
        export=SettingsUi.button(ui,"Export settings");root.addView(export);
        TextView explain=SettingsUi.caption(ui,"Review changes before restoring. Keep your Favorites, add new places or replace the list.");
        explain.setPadding(0,p,0,p);root.addView(explain);
        restore=SettingsUi.button(ui,"Import settings");root.addView(restore);
        status=SettingsUi.caption(ui,"Login details, current location, cooldown history and routes are excluded.");
        status.setPadding(0,p,0,p);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);root.addView(status);
        back=SettingsUi.button(ui,"Back to game");
        back.setOnClickListener(v->{if(dialog!=null)dialog.dismiss();else activity.finish();});root.addView(back);
        export.setOnClickListener(v->pick(EXPORT));restore.setOnClickListener(v->pick(IMPORT));
        ScrollView scroll=new ScrollView(activity);scroll.addView(root);Theme.style(scroll);
        // The standalone activity can have a light window behind the dark PGRazor theme.
        scroll.setBackgroundColor(Theme.surface());
        if(PgAssets.rooted()){
            detail.append("\n\nRoot uses a fixed file in the game's external files folder. Copy it elsewhere before uninstalling the game; to import, place your backup at this path:\n"+rootedFile());
            dialog=Theme.builder(Theme.wrap(activity)).setView(scroll).create();
            dialog.setCancelable(false);dialog.setOnShowListener(d->Theme.chrome(dialog));dialog.show();
        }else{
            // The page draws from the top of the window: drop the bare app-name bar and keep the content below the status bar.
            if(activity.getActionBar()!=null)activity.getActionBar().hide();
            scroll.setOnApplyWindowInsetsListener((v,in)->{v.setPadding(0,in.getSystemWindowInsetTop(),0,in.getSystemWindowInsetBottom());return in;});
            activity.setContentView(scroll);
        }
    }
    private File rootedFile(){File dir=activity.getExternalFilesDir(null);return dir==null?null:new File(dir,"PGRazor-settings.json");}
    private void pick(int code){
        if(PgAssets.rooted()){
            File file=rootedFile();
            if(file==null){status.setText("External storage is unavailable.");return;}
            new android.app.AlertDialog.Builder(Theme.wrap(activity))
                .setMessage(code==EXPORT?"Replace the settings backup at "+file+"?":"Review the backup at "+file+"?")
                .setNegativeButton("Cancel",null).setPositiveButton("Continue",(d,w)->result(code,Activity.RESULT_OK,new Intent().setData(Uri.fromFile(file)))).show();
            return;
        }
        if(code==EXPORT){
            DocumentExport.choose(activity, EXPORT, "PGRazor-settings.json", "application/json", ()->run(EXPORT,null));
            return;
        }
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        DocumentExport.startInDownloads(i);
        try{activity.startActivityForResult(i,code);}catch(android.content.ActivityNotFoundException | SecurityException e){status.setText("Cannot open the file picker.");}
    }
    private void working(boolean active,String text){
        busy=active;status.setText(text);
        export.setEnabled(!active);restore.setEnabled(!active);back.setEnabled(!active);
    }
    private boolean alive(){return !activity.isFinishing()&&!activity.isDestroyed();}
    private void finish(String message){
        activity.runOnUiThread(()->{if(alive())working(false,message);});
    }
    private void failed(Exception error){
        Control.event("settings-backup","failed: "+error.getClass().getSimpleName());
        String message=error instanceof JSONException?"Invalid or incomplete settings backup.":error.getMessage();
        if(error.getSuppressed().length!=0)message="Could not undo every change. Check your settings before retrying.";
        finish(message==null?"Backup failed. Check the file and available storage.":message);
    }
    void result(int request,int result,Intent data){
        if(busy||(request!=EXPORT&&request!=IMPORT)||result!=Activity.RESULT_OK||data==null||data.getData()==null)return;
        run(request,data.getData());
    }
    private void run(int request,Uri uri){
        if(busy)return;
        working(true,request==EXPORT?"Saving backup…":"Checking backup…");
        new Thread(()->{
            try{
                if(request==EXPORT){finish(exportFile(uri));return;}
                JSONObject document;
                try(InputStream in=activity.getContentResolver().openInputStream(uri)){document=BackupReview.read(in);}
                Modules.adapters().migrate(document.getJSONObject("settings"));
                SettingsBackupRules.validate(document);
                BackupReview preview=new BackupReview(snapshot(activity,false),document);
                activity.runOnUiThread(()->{if(alive())review(preview);});
            }catch(Exception error){if(request==EXPORT&&error instanceof IOException)finish(DocumentExport.failure((IOException)error,uri!=null&&!PgAssets.rooted()));else failed(error);}
        },"pgrazor-settings-backup").start();
    }
    private String exportFile(Uri uri)throws Exception{
        String message;

        String name="PGRazor-settings-"+new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",Locale.US).format(new Date())+".json";
        VerifiedExport.Destination dest;
        if(PgAssets.rooted()){
            File target=rootedFile();
            if(target==null||!Uri.fromFile(target).equals(uri))throw new IOException("External storage is unavailable.");
            dest=VerifiedExport.local(target);
        }else if(uri==null) dest=DocumentExport.downloads(activity,name,"application/json");
        else dest=DocumentExport.picked(activity,uri);
        List<String> skipped=new ArrayList<>(),routes=new ArrayList<>(),unreadable=new ArrayList<>();
        long bytes=VerifiedExport.save(dest, out->{
            try {
                JSONObject backup=snapshot(activity,true);
                routes.addAll(SettingsBackupRules.putRoutes(backup,new GpxStore(activity).all(unreadable)));
                writeBackup(backup,out,skipped);
            }
            catch(IOException e){throw e;}
            catch(Exception e){throw new IOException("Could not prepare settings.",e);}
        });
        message=uri==null?"Saved to Downloads/PGRazor/"+name:"Settings exported and verified.";
        if(!skipped.isEmpty())message+="\nSkipped settings: "+String.join(", ",skipped);
        if(!routes.isEmpty())message+="\nSkipped GPX routes: "+String.join(", ",routes);
        if(!unreadable.isEmpty())message+="\nSkipped damaged GPX route files: "+unreadable.size();
        Control.event("settings-backup","verifiedBytes="+bytes+" skipped="+String.join(",",skipped)
            +" skippedRoutes="+routes.size()+" damagedRoutes="+unreadable.size()); // Counts only: a route name can describe a place.
        return message;
    }
    static void writeBackup(JSONObject backup,OutputStream out,List<String> skipped)throws IOException,JSONException {
        skipped.addAll(SettingsBackupRules.removeInvalid(backup));
        SettingsBackupRules.validate(backup);
        byte[] bytes=backup.toString(2).getBytes(StandardCharsets.UTF_8);
        if(bytes.length>BackupReview.LIMIT)throw new IOException("Backup is too large.");
        out.write(bytes);
    }
    private static String section(String key){
        switch(key){
            case SettingsBackupRules.ROUTES:return "Saved GPX routes (replace matching names)";
            case BackupReview.SETTINGS:return "Feature settings";
            case BackupReview.SPEED:return "Walking speed";
            case "pgrazor-map":return "Map layers";
            case "pgrazor-overlays":return "Overlay positions";
            case "gym-itinerary-v1":return "Gym list";
            default:return "Feed preferences";
        }
    }
    private void review(BackupReview preview){
        if(preview.changes.isEmpty()&&!preview.hasFavorites()){
            working(false,"No changes. Your settings already match the supported values in this backup.");return;
        }
        Context ui=Theme.wrap(activity);
        int pad=Theme.dp(ui,16);
        LinearLayout panel=new LinearLayout(ui);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(pad,pad,pad,pad);
        panel.addView(SettingsUi.title(ui,"Review backup"));
        TextView intro=SettingsUi.caption(ui,"Choose what to restore. Values missing from the file stay as they are.");
        intro.setPadding(0,pad/2,0,pad);panel.addView(intro);
        LinearLayout content=new LinearLayout(ui);content.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll=new ScrollView(ui);scroll.addView(content);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        Set<String> sections=new LinkedHashSet<>(preview.changes.keySet());
        TextView note=SettingsUi.caption(ui,"");note.setPadding(0,pad/2,0,pad/2);
        LinearLayout actions=new LinearLayout(ui);
        Button cancel=SettingsUi.button(ui,"Cancel"),apply=SettingsUi.button(ui,"Restore");
        for(Button b:new Button[]{cancel,apply}){
            b.setGravity(Gravity.CENTER);
            actions.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        }
        ((LinearLayout.LayoutParams)cancel.getLayoutParams()).setMarginEnd(pad/2);
        panel.addView(note);panel.addView(actions);
        BackupReview.Places[] choice={BackupReview.Places.KEEP};
        Runnable update=()->{
            boolean core=sections.contains(BackupReview.SETTINGS)||sections.contains(BackupReview.SPEED);
            note.setText(core?"Restoring settings or speed stops the current walk and turns VGP off.":"Your current walk and VGP stay as they are.");
            apply.setEnabled(!sections.isEmpty()||choice[0]!=BackupReview.Places.KEEP);
        };
        for(String key:preview.changes.keySet()){
            int count=preview.changes.get(key);
            CheckBox item=new CheckBox(ui);
            String detail=key.equals(BackupReview.SPEED)?String.format(Locale.US,"%.1f → %.1f km/h",preview.oldSpeed,preview.newSpeed)
                :count+(count==1?" change":" changes");
            item.setText(section(key)+"  ·  "+detail);
            item.setMinHeight(Theme.dp(ui,48));item.setChecked(true);
            item.setOnCheckedChangeListener((v,on)->{if(on)sections.add(key);else sections.remove(key);update.run();});
            content.addView(item);
            if(key.equals(BackupReview.SETTINGS)){
                Button expand=SettingsUi.button(ui,"Show feature changes");
                TextView details=SettingsUi.caption(ui,String.join("\n",preview.features));
                details.setVisibility(View.GONE);details.setPadding(pad,pad/2,pad,pad/2);
                expand.setOnClickListener(v->{
                    boolean show=details.getVisibility()!=View.VISIBLE;
                    details.setVisibility(show?View.VISIBLE:View.GONE);
                    expand.setText(show?"Hide feature changes":"Show feature changes");
                });
                content.addView(expand);content.addView(details);
            }
        }
        if(preview.hasFavorites()){
            TextView heading=SettingsUi.sectionLabel(ui,"Favorites");heading.setPadding(0,pad,0,pad/2);content.addView(heading);
            String counts=preview.damaged?"Current list is damaged":preview.saved+" on device";
            content.addView(SettingsUi.caption(ui,counts+" · "+preview.offered+" in backup"));
            RadioGroup options=new RadioGroup(ui);
            for(BackupReview.Places value:BackupReview.Places.values()){
                if(value==BackupReview.Places.MERGE&&preview.added==0)continue;
                RadioButton option=new RadioButton(ui);option.setId(View.generateViewId());
                option.setMinHeight(Theme.dp(ui,48));
                option.setText(value==BackupReview.Places.KEEP?"Keep my Favorites":value==BackupReview.Places.MERGE?
                    "Add "+preview.added+" new "+(preview.added==1?"place":"places"):"Replace all Favorites");
                options.addView(option);
                if(value==BackupReview.Places.KEEP)option.setChecked(true);
                option.setOnCheckedChangeListener((v,on)->{if(on){choice[0]=value;update.run();}});
            }
            content.addView(options);
            if(preview.duplicates>0||preview.overflow>0){
                String summary=preview.duplicates==0?"":preview.duplicates+(preview.duplicates==1?" duplicate":" duplicates");
                if(preview.overflow>0)summary+=(summary.isEmpty()?"":" · ")+preview.overflow+" over the limit";
                content.addView(SettingsUi.caption(ui,"Adding skips "+summary));
            }
        }

        AlertDialog review=new AlertDialog.Builder(ui).setView(panel).create();
        boolean[] confirmed={false};
        Runnable commit=()->{
            if(!alive()||confirmed[0]||!review.isShowing())return;
            confirmed[0]=true;review.dismiss();working(true,"Restoring selected items…");
            Set<String> selection=new HashSet<>(sections);
            BackupReview.Places mode=choice[0];
            new Thread(()->{
                try{
                    boolean core=restore(activity,preview,selection,mode);
                    finish(core?"Settings restored. VGP is off.":"Selected items restored.");
                }catch(Exception error){failed(error);}
            },"pgrazor-settings-restore").start();
        };
        cancel.setOnClickListener(v->review.dismiss());
        apply.setOnClickListener(v->{
            if(choice[0]!=BackupReview.Places.REPLACE){commit.run();return;}
            new AlertDialog.Builder(ui).setTitle("Replace all Favorites?")
                .setMessage(preview.offered==0?"This backup is empty. Restoring it removes every saved place.":
                    "Only the "+preview.offered+" places in the backup will remain.")
                .setNegativeButton("Cancel",null).setPositiveButton("Replace",(d,i)->commit.run()).show();
        });
        review.setOnDismissListener(d->{if(!confirmed[0]&&alive())working(false,"Canceled. Nothing changed.");});
        review.setOnShowListener(d->{Theme.fullScreen(review);Theme.style(panel);update.run();});
        review.show();
    }
    boolean isBusy(){return busy;}
    /** The current settings as they are, unchecked: an import also uses this to undo itself. */
    private static synchronized JSONObject snapshot(Context context,boolean flush)throws Exception{
        JSONObject result=new JSONObject();result.put("format","PGRazor settings");result.put("version",1);result.put("speedKmh",Control.engine.speedKmh);
        JSONObject settings=new JSONObject();Properties p=flush?Control.exportSettings():Control.previewSettings();
        for(String key:SettingsBackupRules.SETTINGS)if(p.containsKey(key))settings.put(key,p.getProperty(key));result.put("settings",settings);
        JSONObject prefs=new JSONObject();for(int i=0;i<SCOPES.length;i++){
            Map<String,?> all=AccountProfiles.preferences(context,SCOPES[i]).getAll();JSONObject group=new JSONObject();
            for(String key:KEYS[i])if(all.containsKey(key))group.put(key,all.get(key));prefs.put(SCOPES[i],group);
        }result.put("preferences",prefs);return result;
    }
    private static void writeGroup(Context c,String scope,JSONObject data,JSONObject touched,String[] keys)throws Exception{
        SharedPreferences.Editor edit=AccountProfiles.preferences(c,scope).edit();
        for(String key:keys)if(touched.has(key)){
            if(!data.has(key)){edit.remove(key);continue;}
            Object value=data.get(key);
            if(value instanceof Boolean)edit.putBoolean(key,(Boolean)value);
            else if(value instanceof Number){if(scope.equals("pgrazor-overlays"))edit.putFloat(key,((Number)value).floatValue());else edit.putInt(key,((Number)value).intValue());}
            else edit.putString(key,(String)value);
        }
        if(!edit.commit())throw new IOException("Could not save settings");
    }
    static synchronized boolean restore(Context context,BackupReview review,Set<String> sections,BackupReview.Places places)throws Exception{
        synchronized(SavedPlaces.LOCK){
            JSONObject previous=snapshot(context,false);
            JSONObject document=review.selected(previous,sections,places);
            JSONObject prefs=document.getJSONObject("preferences"),settings=document.getJSONObject("settings");
            Properties props=new Properties();
            for(String key:SettingsBackupRules.SETTINGS)if(settings.has(key))props.setProperty(key,settings.getString(key));
            boolean core=!props.isEmpty()||sections.contains(BackupReview.SPEED);
            List<Integer> touched=new ArrayList<>();
            List<GpxRoute> routes=SettingsBackupRules.routes(document);
            GpxStore.Restore restored=routes.isEmpty()?null:new GpxStore(context).restore(routes);
            try{
                for(int i=0;i<SCOPES.length;i++)if(prefs.has(SCOPES[i])){
                    JSONObject group=prefs.getJSONObject(SCOPES[i]);
                    touched.add(i);
                    writeGroup(context,SCOPES[i],group,group,KEYS[i]);
                }
                if(core)Control.importSettings((android.app.Application)context.getApplicationContext(),props,document.getDouble("speedKmh"));
                if(prefs.has("gym-itinerary-v1"))AccountProfiles.preferences(context,"gym-itinerary-v1").edit().remove("next").remove("due").remove("shown").apply();
            }catch(Exception error){
                if(restored!=null)try{restored.rollback();}catch(Exception rollback){error.addSuppressed(rollback);}
                JSONObject old=previous.getJSONObject("preferences");
                for(int i:touched)try{
                    writeGroup(context,SCOPES[i],old.getJSONObject(SCOPES[i]),prefs.getJSONObject(SCOPES[i]),KEYS[i]);
                }catch(Exception rollback){error.addSuppressed(rollback);}
                throw error;
            }
            if(restored!=null)restored.commit();
            return core;
        }
    }
}
