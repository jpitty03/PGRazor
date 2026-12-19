package dev.pgrazor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;

/** The map's compact battle view. Reuse all views across the one-second refreshes. */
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
    private final class HealthBar extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int color;
        private float fraction=-1f;
        HealthBar(int color){
            super(BattlePanel.this.getContext());
            this.color=color;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void update(float next){
            if(next==fraction)return;
            fraction=next;
            invalidate();
        }
        @Override protected void onDraw(Canvas canvas){
            float w=getWidth(),h=getHeight(),r=h/2f;
            paint.setColor(0xff272a2e);
            canvas.drawRoundRect(0,0,w,h,r,r,paint);
            if(fraction>0){
                paint.setColor(color);
                canvas.drawRoundRect(0,0,Math.max(1f,w*fraction),h,r,r,paint);
            }
        }
    }
    private final class Fighter {
        final HealthBar bar;
        final TextView name,hp,stats,move,team;
        Fighter(LinearLayout parent,String player,int color,int gravity){
            LinearLayout col=column();col.setGravity(gravity);
            parent.addView(col,new LinearLayout.LayoutParams(0,-2,1));
            label(col,11,color,true).setText(player);
            name=label(col,18,WHITE,true);
            name.setSingleLine(true);
            bar=new HealthBar(color);
            LinearLayout.LayoutParams track=new LinearLayout.LayoutParams(-1,dp(5));
            track.setMargins(0,dp(5),0,dp(3));
            col.addView(bar,track);
            hp=label(col,12,color,true);
            stats=label(col,12,MUTED,false);
            move=label(col,13,WHITE,false);
            team=label(col,12,MUTED,false);
            for(TextView t:new TextView[]{name,hp,stats,move,team})t.setGravity(gravity);
        }
        void show(JSONObject side,boolean percent){
            int dex=side==null?0:side.optInt("dex");
            text(name,dex>0?map.name(dex):"—");
            int max=side==null?0:side.optInt("maxHp"), value=side==null?-1:side.optInt("hp",-1);
            float fraction=BattleFeed.hpFraction(value,max);
            bar.setVisibility(fraction<0?GONE:VISIBLE);
            bar.update(fraction);
            int current=Math.min(value,max);
            text(hp,fraction<0?"":percent?current+"% HP":current+" / "+max+" HP");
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
        text(title,f.gym?BattleFeed.gymTitle(AutoGym.completedRounds()):f.title);text(time,f.elapsed);
        text(progress,f.gym?AutoGym.battleProgress():"");
        left.show(f.me,false);right.show(f.foe,f.bossPercent);
        String info=f.balls>=0?"Bag · "+f.balls+" Poké, Great & Ultra Balls":"";
        if(info.isEmpty())info=f.message;
        text(summary,info);
        for(int i=0;i<log.length;i++)text(log[i],i<f.log.length?f.log[i]:
                i==0&&f.me==null?"Waiting for battle details…":"");
    }
}
