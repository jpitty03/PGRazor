package dev.pgrazor;

import java.util.*;
import org.json.*;

/** Portable automation data. Only keys emitted by the preferences model reach Control. */
final class PresetBackup {
    static final String FORMAT="PGRazor presets";

    static final String LAYOUT="aodCollapsed";
    static JSONObject snapshot(Map<String,?> saved,SpinCooldownPreferences current,int collapsed)throws JSONException{
        Properties draft=new Properties();
        current.write(draft);
        return new JSONObject().put("format",FORMAT).put("version",1)
            .put(LAYOUT,collapsed).put("current",new JSONObject(draft)).put("saved",new JSONObject(saved));
    }

    final Map<String,String> saved=new LinkedHashMap<>();
    final Properties draft;
    final int collapsed;
    final Properties action=new Properties();

    static int layout(JSONObject data)throws JSONException{
        if(data.has(LAYOUT)&&(!(data.get(LAYOUT) instanceof Integer)||data.getInt(LAYOUT)<0||data.getInt(LAYOUT)>127))
            throw new JSONException("Invalid dashboard layout");
        return data.optInt(LAYOUT,-1); // Older backups leave the local layout alone.
    }

    PresetBackup(JSONObject data)throws JSONException{
        if(!FORMAT.equals(data.get("format"))||!Integer.valueOf(1).equals(data.get("version")))
            throw new JSONException("Unsupported preset backup");
        collapsed=layout(data);
        draft=read(data.getJSONObject("current"),null);
        for(String key:draft.stringPropertyNames())action.setProperty("action."+key,draft.getProperty(key));
        JSONObject copies=data.getJSONObject("saved");
        for(Iterator<String> it=copies.keys();it.hasNext();){
            String name=it.next();
            if(!(copies.get(name) instanceof String))throw new JSONException("Invalid saved preset");
            Properties copy=read(new JSONObject(copies.getString(name)),name);
            saved.put(name,new JSONObject(copy).toString());
        }
    }

    static Properties read(JSONObject data,String name)throws JSONException{
        Properties raw=new Properties();
        for(Iterator<String> it=data.keys();it.hasNext();){
            String key=it.next();
            if(!(data.get(key) instanceof String))throw new JSONException("Invalid automation value");
            raw.setProperty(key,data.getString(key));
        }
        SpinCooldownPreferences p=new SpinCooldownPreferences();
        SpinCooldownPreferences.parsePlan(data.getString("spinCooldownPlan"));
        p.read(raw);
        if(!String.valueOf(p.mode).equals(data.getString("spinCooldownMode"))
                ||p.preset.length()>48||(!p.preset.isEmpty()&&(p.preset.trim().isEmpty()
                ||Arrays.asList(SpinCooldownPreferences.MODES).contains(p.preset)))
                ||(name!=null&&(p.mode<0||!name.equals(p.preset.isEmpty()?SpinCooldownPreferences.MODES[p.mode]:p.preset))))
            throw new JSONException("Invalid automation mode or preset name");
        if(p.mode>=0)p.validate();
        if(name==null&&!raw.containsKey("spinCooldownPreset"))throw new JSONException("Incomplete setup");
        Properties clean=new Properties();
        p.write(clean);
        return clean;
    }
}
