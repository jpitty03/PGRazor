package dev.pgrazor;

import android.app.AlertDialog;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

final class CollectionDialog extends BaseAdapter {
    private final Context ui;
    private final NearbyFeeds feeds;
    private final Hunt.Inventory bag;
    private final List<Integer> all;
    private final List<Integer> shown=new ArrayList<>();
    private final TreeSet<Integer> wanted=new TreeSet<>();
    private final TextView summary;
    private final CheckBox targets;
    private final EditText query;

    static void show(Context ui,NearbyFeeds feeds,List<AlertDialog> children,Hunt.Inventory bag,String ids){
        new CollectionDialog(ui,feeds,bag,ids,children);
    }

    private CollectionDialog(Context ui,NearbyFeeds feeds,Hunt.Inventory bag,String ids,List<AlertDialog> children){
        this.ui=ui;this.feeds=feeds;this.bag=bag;
        if(!ids.isEmpty())for(String id:ids.split(","))try{wanted.add(Integer.parseInt(id));}catch(NumberFormatException ignored){}
        TreeSet<Integer> union=new TreeSet<>(bag.ids());union.addAll(wanted);
        all=new ArrayList<>(union);
        Collections.sort(all,(a,b)->Boolean.compare(bag.get(a)!=null,bag.get(b)!=null));
        LinearLayout panel=new LinearLayout(ui);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16),dp(8),dp(16),dp(8));
        panel.addView(SettingsUi.caption(ui,bag.total+" stored · "+bag.shiny+" shiny · "+bag.perfect+" perfect\nCounts include known traits only. This snapshot excludes eggs."));
        query=new EditText(ui);query.setHint("Species or # number");query.setSingleLine(true);
        query.setPadding(dp(12),0,dp(12),0);panel.addView(query,-1,dp(48));
        targets=new CheckBox(ui);targets.setText("Saved targets only");targets.setVisibility(wanted.isEmpty()?View.GONE:View.VISIBLE);
        panel.addView(targets,-1,dp(48));
        summary=SettingsUi.caption(ui,"");panel.addView(summary);
        ListView list=new ListView(ui);list.setAdapter(this);panel.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        query.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable text){filter();}
        });
        targets.setOnCheckedChangeListener((v,on)->filter());
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Collection").setView(panel).setPositiveButton("Close",null).create();
        dialog.setOnShowListener(d->{
            MapTheme.fullScreen(dialog);MapTheme.style(panel);MapTheme.styleButtons(dialog);
            query.setBackground(SettingsUi.fieldBackground(ui));filter();
        });
        NearbyDetails.track(children,dialog);dialog.show();
    }

    private void filter(){
        String text=query.getText().toString().trim().toLowerCase(Locale.ROOT);
        String number=text.startsWith("#")?text.substring(1):text;
        shown.clear();int missing=0;
        for(int id:all){
            if(targets.isChecked()&&!wanted.contains(id))continue;
            if(!text.isEmpty()&&!Integer.toString(id).equals(number)&&!feeds.speciesName(id).toLowerCase(Locale.ROOT).contains(text))continue;
            shown.add(id);if(bag.get(id)==null)missing++;
        }
        summary.setText(shown.isEmpty()?"No matching species":shown.size()+" species · "+missing+" targets absent");
        notifyDataSetChanged();
    }

    public int getCount(){return shown.size();}
    public Integer getItem(int index){return shown.get(index);}
    public long getItemId(int index){return getItem(index);}
    public boolean isEnabled(int index){return false;}
    public boolean areAllItemsEnabled(){return false;}
    public View getView(int index,View recycled,ViewGroup parent){
        TextView view=recycled==null?SettingsUi.text(ui,"",15,MapTheme.ink()):(TextView)recycled;
        int id=getItem(index);
        Hunt.Owned owned=bag.get(id);
        StringBuilder row=new StringBuilder(feeds.speciesName(id)).append("  #").append(id);
        if(owned==null)row.append("\nAbsent from storage");
        else{
            row.append("  ×").append(owned.count).append("\nBest IV ").append(owned.best).append("/45");
            String forms=owned.formsText();
            if(!forms.isEmpty())row.append("\nForms: ").append(forms);
            count(row,"shiny",owned.shiny);count(row,"perfect",owned.perfect);
            count(row,"XXS",owned.xxs);count(row,"XXL",owned.xxl);
            count(row,"costume",owned.costume);count(row,"background",owned.background);
        }
        view.setPadding(dp(4),dp(10),dp(4),dp(10));view.setText(row);
        view.setTextColor(owned==null?MapTheme.accent():MapTheme.ink());return view;
    }
    private static void count(StringBuilder text,String label,int count){
        if(count>0)text.append(" · ").append(count).append(' ').append(label);
    }
    private int dp(int value){return MapTheme.dp(ui,value);}
}
