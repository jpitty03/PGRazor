package dev.pgrazor;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;

/** The map's text-only replacement. Reuse all views across the one-second refreshes. */
final class BattlePanel extends ScrollView {
    private static final int AMBER=0xffffb640, MINT=0xff64dfbd, WHITE=0xffeef1f5, MUTED=0xffadb3bc;
    private final TextView title,time,summary,progress;
    private final TextView[] log=new TextView[4];
    private final Fighter left,right;
    private final PowerMapView map;
    private final float unit;
    BattlePanel(Context c,PowerMapView map){
        super(c);
        this.map=map;
        unit=c.getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.BLACK);
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        LinearLayout body=column();
        body.setPadding(dp(16),dp(4),dp(16),dp(10));
        body.setGravity(Gravity.CENTER_VERTICAL);
        addView(body,new ScrollView.LayoutParams(-1,-2));
        LinearLayout header=row(body);
        title=label(header,13,AMBER,true);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        time=label(header,13,MUTED,true);
        time.setTypeface(Typeface.MONOSPACE);
        progress=label(body,14,MINT,true);
        LinearLayout sides=row(body);
        sides.setPadding(0,dp(6),0,dp(6));
        left=new Fighter(sides,"YOU",MINT,Gravity.START);
        TextView vs=label(sides,12,MUTED,true);
        vs.setText("  VS  ");
        right=new Fighter(sides,"OPPONENT",AMBER,Gravity.END);
        summary=label(body,12,MUTED,false);
        summary.setGravity(Gravity.CENTER);
        summary.setPadding(0,dp(3),0,dp(6));
        for(int i=0;i<log.length;i++)log[i]=label(body,13,i==0?WHITE:MUTED,false);
    }
    private int dp(int n){return Math.round(n*unit);}
    private LinearLayout column(){
        LinearLayout box=new LinearLayout(getContext());box.setOrientation(LinearLayout.VERTICAL);return box;
    }
    private LinearLayout row(LinearLayout parent){
        LinearLayout r=new LinearLayout(getContext());r.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(r,new LinearLayout.LayoutParams(-1,-2));return r;
    }
    private TextView label(LinearLayout parent,int size,int color,boolean bold){
        TextView t=new TextView(getContext());t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Theme.medium());
        t.setMaxLines(2);t.setEllipsize(TextUtils.TruncateAt.END);
        parent.addView(t);return t;
    }
    private static void text(TextView t,String value){
        t.setVisibility(value.isEmpty()?GONE:VISIBLE);
        if(!value.contentEquals(t.getText()))t.setText(value);
    }
    private final class Fighter {
        final TextView name,hp,stats,move,team;
        Fighter(LinearLayout parent,String player,int color,int gravity){
            LinearLayout col=column();col.setGravity(gravity);
            parent.addView(col,new LinearLayout.LayoutParams(0,-2,1));
            label(col,11,color,true).setText(player);
            name=label(col,18,WHITE,true);
            hp=label(col,16,color,true);
            stats=label(col,12,MUTED,false);
            move=label(col,13,WHITE,false);
            team=label(col,12,MUTED,false);
            for(TextView t:new TextView[]{name,hp,stats,move,team})t.setGravity(gravity);
        }
        void show(JSONObject side,boolean percent){
            int dex=side==null?0:side.optInt("dex");
            text(name,dex>0?map.name(dex):"—");
            int max=side==null?0:side.optInt("maxHp"), value=side==null?-1:side.optInt("hp",-1);
            text(hp,max<=0||value<0?"":percent?value+"% HP":value+" / "+max+" HP");
            int energy=side==null?-1:side.optInt("energy",-1), shields=side==null?-1:side.optInt("shields",-1);
            String info=energy>=0?"Energy "+energy:"";
            if(shields>=0)info+=(info.isEmpty()?"":"  ·  ")+"Shields "+shields;
            text(stats,info);
            text(move,side==null?"":side.optString("attack",""));
            int total=side==null?0:side.optInt("total"),alive=side==null?-1:side.optInt("alive",-1);
            text(team,total>0&&alive>=0?alive+" of "+total+" left":"");
        }
    }
    void render(BattleFeed.Frame f){
        text(title,f.title);text(time,f.elapsed);
        text(progress,f.gym?AutoGym.battleProgress():"");
        left.show(f.me,false);right.show(f.foe,f.bossPercent);
        String info=f.balls>=0?"Bag · "+f.balls+" Poké, Great & Ultra Balls":"";
        if(info.isEmpty())info=f.message;
        text(summary,info);
        for(int i=0;i<log.length;i++)text(log[i],i<f.log.length?f.log[i]:
                i==0&&f.me==null?"Waiting for battle details…":"");
    }
}
