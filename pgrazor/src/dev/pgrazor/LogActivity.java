package dev.pgrazor;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Private activity declared in the host APK for user-selected log export. */
public final class LogActivity extends Activity {
    private TextView text;
    private TextView saveStatus;
    private Button bundle,export,back;
    private boolean saving;
    private SettingsBackup settingsBackup;
    /**
     * The log picked for export. Android may end the game while the file picker is open; the new
     * process then writes a new log, and the save must still use the one the user was looking at.
     */
    private File exportFile;
    private File pendingExport(){return LogExport.pending(exportFile,Control.currentLog());}
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        if(exportFile!=null)state.putString("exportFile",exportFile.getAbsolutePath());
    }
    /**
     * Opens the run log. The patched APK starts this private activity; PGRazor Root has no manifest
     * entry for it in the untouched game APK, so it shows the same content as an in-game dialog.
     */
    public static void open(Activity activity){
        if(activity==null) return;
        if(PgAssets.rooted()){ RootedLogDialog.show(activity); return; }
        activity.startActivity(new Intent(activity,LogActivity.class));
    }
    @Override public void onBackPressed(){
        if(saving || (settingsBackup!=null&&settingsBackup.isBusy()))return;
        super.onBackPressed();
    }
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String saved=state==null?null:state.getString("exportFile");
        if(saved!=null)exportFile=new File(saved);
        if(getIntent().getBooleanExtra("settingsBackup",false)){
            settingsBackup=new SettingsBackup(this);settingsBackup.show();return;
        }
        LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); layout.setPadding(20,48,20,20);
        TextView heading = new TextView(this); heading.setText("PGRazor · current run"); heading.setTextSize(22); layout.addView(heading);
        ScrollView scroll = new ScrollView(this); text = new TextView(this); text.setTextIsSelectable(true); scroll.addView(text); layout.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        Button refresh = new Button(this); refresh.setText("Refresh log"); refresh.setOnClickListener(v -> refresh()); layout.addView(refresh);
        TextView detail=new TextView(this);detail.setText("ZIP includes this log, feature settings and the latest multi-account raid history by account number. The settings exclude login tokens, account data and saved locations.");layout.addView(detail);
        bundle=new Button(this);bundle.setText("Save log + settings (.zip)");layout.addView(bundle);
        bundle.setOnClickListener(v -> choose(true));
        export = new Button(this); export.setText("Save .txt file"); layout.addView(export);
        export.setOnClickListener(v -> choose(false));
        saveStatus=new TextView(this);layout.addView(saveStatus);
        back = new Button(this); back.setText("Back to controls"); back.setOnClickListener(v -> finish()); layout.addView(back);
        setContentView(layout); refresh();
    }
    private void refresh() {
        File file = Control.currentLog();
        if(file == null) { text.setText("No log file is available. Android logcat may contain startup errors."); return; }
        try (RandomAccessFile input = new RandomAccessFile(file,"r")) {
            long start = Math.max(0,input.length()-65536); input.seek(start);
            byte[] bytes = new byte[(int)(input.length()-start)]; input.readFully(bytes);
            text.setText((start>0 ? "Showing latest 64 KiB. Export saves this run's whole log.\n" : "") + new String(bytes,StandardCharsets.UTF_8));
        } catch(IOException error) { text.setText("Cannot read log: "+error.getMessage()); }
    }
    private static String name(File file,boolean zip) {
        return zip?file.getName().replaceFirst("\\.txt$","")+".zip":file.getName();
    }
    private void choose(boolean zip) {
        File file=Control.currentLog();
        if(file==null){saveStatus.setText("No log is available.");return;}
        exportFile=file;
        DocumentExport.choose(this,zip?41:40,name(file,zip),zip?"application/zip":"text/plain",
            ()->save(null,zip));
    }
    private void save(Uri uri,boolean zip) {
        File file=pendingExport();exportFile=null;
        if(saving)return;
        saving=true;bundle.setEnabled(false);export.setEnabled(false);back.setEnabled(false);
        saveStatus.setText("Saving and verifying…");
        new Thread(()->{
            String message;
            try {
                if(uri==null){
                    if(file==null)throw new IOException("No log is available.");
                    String filename=name(file,zip);
                    LogExport.save(this,DocumentExport.downloads(this,filename,zip?"application/zip":"text/plain"),file,zip);
                    // MediaStore may append a suffix when the same run is exported twice.
                    message=zip?"Log and settings verified in Downloads/PGRazor.":"Log verified in Downloads/PGRazor.";
                }else{
                    LogExport.save(this,uri,file,zip);
                    message=zip?"Log and settings saved and verified.":"Log saved and verified.";
                }
            }catch(IOException e){message=DocumentExport.failure(e,uri!=null);}
            final String result=message;
            runOnUiThread(()->{
                saving=false;
                if(isFinishing()||isDestroyed())return;
                saveStatus.setText(result);
                bundle.setEnabled(true);export.setEnabled(true);back.setEnabled(true);
            });
        },"pgrazor-log-export").start();
    }
    protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(settingsBackup!=null){settingsBackup.result(request,result,data);return;}
        if(request!=40&&request!=41)return;
        if(result!=RESULT_OK || data==null || data.getData()==null){exportFile=null;return;}
        save(data.getData(),request==41);
    }
}
