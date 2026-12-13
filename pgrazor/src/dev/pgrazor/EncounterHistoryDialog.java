package dev.pgrazor;

import android.app.AlertDialog;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The signed-in account's private confirmed-encounter history: listed and filterable, never shared. */
final class EncounterHistoryDialog extends BaseAdapter {
    private final Context ui;
    private final NearbyFeeds feeds;
    private final List<EncounterHistory.Entry> shown = new ArrayList<>();
    private final TextView summary;
    private final CheckBox shinyOnly;
    private final EditText query;
    private Button clearButton;
    private boolean armed;

    static void show(Context ui,NearbyFeeds feeds,List<AlertDialog> children){
        new EncounterHistoryDialog(ui,feeds,children);
    }

    private EncounterHistoryDialog(Context ui,NearbyFeeds feeds,List<AlertDialog> children){
        this.ui=ui;this.feeds=feeds;
        LinearLayout panel=new LinearLayout(ui);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16),dp(8),dp(16),dp(8));
        panel.addView(SettingsUi.caption(ui,"Your confirmed encounters on this account, kept privately for 30 days. Only encounters the game itself confirmed: nothing here comes from a feed, and places are never used to guess nests."));
        query=new EditText(ui);query.setHint("Species or # number");query.setSingleLine(true);
        query.setPadding(dp(12),0,dp(12),0);panel.addView(query,-1,dp(48));
        shinyOnly=new CheckBox(ui);shinyOnly.setText("Shiny only");
        panel.addView(shinyOnly,-1,dp(48));
        summary=SettingsUi.caption(ui,"");panel.addView(summary);
        ListView list=new ListView(ui);list.setAdapter(this);panel.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        clearButton=new Button(ui);clearButton.setText("Clear history");clearButton.setAllCaps(false);clearButton.setTextSize(14);
        clearButton.setMinHeight(dp(48));panel.addView(clearButton,-1,-2);
        clearButton.setOnClickListener(v->{
            if(!armed){armed=true;clearButton.setText("Tap again to clear all history");return;}
            EncounterHistoryStore.clear();
            armed=false;clearButton.setText("Clear history");
            Toast.makeText(ui,"Encounter history cleared",Toast.LENGTH_SHORT).show();
            filter();
        });
        query.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable text){filter();}
        });
        shinyOnly.setOnCheckedChangeListener((v,on)->filter());
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Encounter history").setView(panel).setPositiveButton("Close",null).create();
        dialog.setOnShowListener(d->{
            MapTheme.fullScreen(dialog);MapTheme.style(panel);MapTheme.styleButtons(dialog);
            query.setBackground(SettingsUi.fieldBackground(ui));filter();
        });
        NearbyDetails.track(children,dialog);dialog.show();
    }

    private void filter(){
        String text=query.getText().toString().trim().toLowerCase(Locale.ROOT);
        String number=text.startsWith("#")?text.substring(1):text;
        shown.clear();
        List<EncounterHistory.Entry> all=EncounterHistoryStore.entries();
        for(int i=all.size()-1;i>=0;i--){
            EncounterHistory.Entry e=all.get(i);
            if(shinyOnly.isChecked()&&!Boolean.TRUE.equals(e.shiny))continue;
            if(!text.isEmpty()&&!Integer.toString(e.dex).equals(number)
                &&!feeds.speciesName(e.dex).toLowerCase(Locale.ROOT).contains(text))continue;
            shown.add(e);
        }
        summary.setText(shown.isEmpty()?"No matching encounters":shown.size()+" encounters");
        notifyDataSetChanged();
    }

    public int getCount(){return shown.size();}
    public EncounterHistory.Entry getItem(int index){return shown.get(index);}
    public long getItemId(int index){return index;}
    public boolean isEnabled(int index){return false;}
    public boolean areAllItemsEnabled(){return false;}

    public View getView(int index,View recycled,ViewGroup parent){
        TextView view=recycled==null?SettingsUi.text(ui,"",15,MapTheme.ink()):(TextView)recycled;
        EncounterHistory.Entry e=getItem(index);
        StringBuilder row=new StringBuilder(feeds.speciesName(e.dex)).append("  #").append(e.dex);
        if(Boolean.TRUE.equals(e.shiny))row.append(" - shiny");
        else if(e.shiny==null)row.append(" - shiny unknown");
        row.append("\n");
        if(e.atk>=0&&e.def>=0&&e.sta>=0)row.append(e.atk).append("/").append(e.def).append("/").append(e.sta);
        else row.append("IVs unknown");
        if(e.cp>0)row.append(" - CP ").append(e.cp);
        if(e.levelHalf>0)row.append(" - Lv ").append(e.levelHalf/2).append(e.levelHalf%2==0?"":".5");
        if(!e.kind.isEmpty())row.append(" - ").append(e.kind);
        row.append("\n").append(new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).format(new Date(e.atMs)));
        if(Double.isNaN(e.lat))row.append(" - place unknown");
        else row.append(" - ").append(String.format(Locale.US,"%.5f, %.5f",e.lat,e.lon));
        view.setPadding(dp(4),dp(10),dp(4),dp(10));view.setText(row);
        view.setTextColor(Boolean.TRUE.equals(e.shiny)?MapTheme.accent():MapTheme.ink());return view;
    }

    private int dp(int value){return MapTheme.dp(ui,value);}
}
