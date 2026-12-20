package dev.pgrazor;

import java.util.*;
import org.json.*;

public class PresetBackupTest {
    public static void main(String[] args)throws Exception{
        Map<String,String> copies=new HashMap<>();
        for(int mode=0;mode<4;mode++){
            SpinCooldownPreferences p=SpinCooldownPreferences.defaults(mode);
            if(mode==3)p.preset="Morning ☀";
            p.shinyScanner=true;p.shinyMode=3;
            Properties values=new Properties();
            p.write(values);
            copies.put(mode==3?p.preset:p.MODES[mode],new JSONObject(values).toString());
            JSONObject file=PresetBackup.snapshot(copies,p,213);
            PresetBackup backup=new PresetBackup(new JSONObject(file.toString()));
            if(backup.collapsed!=213)throw new AssertionError();
            if(backup.saved.size()!=copies.size()||!values.equals(backup.draft)
                ||!p.preset.equals(backup.action.getProperty("action.spinCooldownPreset")))throw new AssertionError(mode+" "+backup.draft);
            file.getJSONObject("saved").put("wrong name",new JSONObject(values).toString());
            try{new PresetBackup(file);throw new AssertionError();}catch(JSONException expected){}
        }
        JSONObject file=PresetBackup.snapshot(Collections.emptyMap(),new SpinCooldownPreferences(),0);
        file.remove(PresetBackup.LAYOUT);
        if(new PresetBackup(file).collapsed!=-1)throw new AssertionError();
        file.put(PresetBackup.LAYOUT,256);
        try{new PresetBackup(file);throw new AssertionError();}catch(JSONException expected){}
    }
}
