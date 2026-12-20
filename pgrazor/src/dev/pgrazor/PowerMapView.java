package dev.pgrazor;

import android.content.Context;
import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import java.util.ArrayList;
import java.util.List;

/** North-up, read-only view of loaded objects. Never requests external tiles. */
final class PowerMapView extends View {
    private float dp;
    private int metres=250;
    private final JSONObject names;
    private String selection="";
    private long selectionAt;
    private float tapX,tapY;
    String name(int id){return names==null?"#"+id:names.optString(""+id,"#"+id);}
    String battle(){
        String mode=AutoRocket.running()?AutoRocket.status():AutoGym.running()?AutoGym.status():
            AutoRaid.running()?AutoRaid.status():AutoMax.running()?AutoMax.status():"";
        return mode.isEmpty()?"":"\n"+mode;
    }
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final java.util.Map<double[],String> gymIds=new java.util.IdentityHashMap<>();
    private final List<double[]> forts=new ArrayList<>();
    private List<NearbyData.NativeRow> wild=new ArrayList<>();
    private final java.util.ArrayDeque<double[]> trail=new java.util.ArrayDeque<>();
    private String previous="";
    private double lat,lon;
    private float cx,cy,scale;

    PowerMapView(Context context){
        super(context);
        dp=getResources().getDisplayMetrics().density;
        names=PokemonSpeciesDialog.readNames(context);
        setOnClickListener(v->inspect());
        paint.setStrokeWidth(1.4f*dp);
        setContentDescription("Nearby map, north up, tap a marker or use minus and plus to zoom");
    }

    void refresh(){
        lat=Control.engine.latitude;lon=Control.engine.longitude;
        double[] last=trail.peekLast();
        double moved=last==null?0:NearbyData.distanceMeters(last[0],last[1],lat,lon);
        if(moved>500){trail.clear();last=null;}
        if(NearbyData.validPosition(lat,lon)&&(last==null||moved>=1)){
            trail.addLast(new double[]{lat,lon});
            if(trail.size()>90)trail.removeFirst();
        }
        Control.leaseMapPoi();
        Control.nearby.touch();
        Control.nearby.observe(AccountProfiles.currentId(),lat,lon);
        wild=Control.nearby.nativeRows();
        String raw=Control.mapPoiSnapshot();
        if(!previous.equals(raw)){
            previous=raw;forts.clear();gymIds.clear();
            if(!raw.isEmpty())try{
                JSONArray points=new JSONObject(raw).optJSONArray("points");
                for(int i=0;points!=null&&i<points.length();i++){
                    JSONObject point=points.optJSONObject(i);
                    if(point==null)continue;
                    String kind=point.optString("kind");
                    double a=point.optDouble("lat"),b=point.optDouble("lon");
                    if(("gym".equals(kind)||"stop".equals(kind))&&NearbyData.validPosition(a,b))
                        {
                            String team=NearbyItem.normalizeTeam(point.optString("team"));
                            int color="Valor".equals(team)?0xffff505b:"Instinct".equals(team)?0xffffd44a:
                                "Mystic".equals(team)?0xff3899ff:0xffa9afb8;
                            int incident=point.optInt("incident");
                            double[] marker=new double[]{a,b,"gym".equals(kind)?1:0,color,
                                incident>=1&&incident<=4?point.optLong("incidentEnd"):0};
                            forts.add(marker);
                            if(marker[2]==1)gymIds.put(marker,point.optString("id",""));
                        }
                }
            }catch(JSONException ignored){forts.clear();gymIds.clear();}
        }
        invalidate();
    }
    private float x(double longitude){
        return cx+(float)(Math.IEEEremainder(longitude-lon,360)*111320*Math.cos(Math.toRadians(lat))*scale);
    }
    private float y(double latitude){return cy-(float)((latitude-lat)*111320*scale);}

    @Override public boolean onTouchEvent(android.view.MotionEvent e){
        tapX=e.getX();tapY=e.getY();
        return super.onTouchEvent(e);
    }
    private void inspect(){
        if(tapY<55*dp&&tapX>getWidth()-105*dp){
            metres=Math.min(500,Math.max(45,tapX>getWidth()-52*dp?metres/2:metres*2));
            selection="";
        }else{
            double best=22*dp;
            selection="";
            double chosenLat=lat-(tapY-cy)/scale/111320;
            double chosenLon=lon+(tapX-cx)/scale/(111320*Math.cos(Math.toRadians(lat)));
            double[] selectedFort=null;
            for(double[] f:forts){
                double dist=Math.hypot(x(f[1])-tapX,y(f[0])-tapY);
                if(dist<best){selectedFort=f;best=dist;chosenLat=f[0];chosenLon=f[1];selection=(f[2]==0?(f[4]>System.currentTimeMillis()?"Rocket PokéStop":"PokéStop"):"Gym")+"  ·  "+distance(f[0],f[1]);}
            }
            NearbyData.NativeRow selected=null;
            for(NearbyData.NativeRow r:wild){
                double dist=Math.hypot(x(r.lon)-tapX,y(r.lat)-tapY);
                if(dist<best){best=dist;selected=r;}
            }
            if(selected!=null){
                selection=name(selected.speciesId)+"  ·  "+distance(selected.lat,selected.lon);
                selectionAt=0;
                showPokemon(selected);
            }else if(NearbyData.validPosition(chosenLat,chosenLon)&&tapY>=48*dp&&tapY<hBottom()){
                if(selectedFort!=null&&selectedFort[2]==1)showGym(selectedFort);
                else showWalk(chosenLat,chosenLon);
            }
        }
        invalidate();
    }
    private float hBottom(){return getHeight()-36*dp;}
    private void walkHere(double a,double b){
        try{MapWalkDetour.walk(a,b);}
        catch(IllegalArgumentException e){android.widget.Toast.makeText(getContext(),e.getMessage(),android.widget.Toast.LENGTH_SHORT).show();}
        invalidate();
    }
    private void showGym(double[] gym){
        String team=gym[3]==0xffff505b?"Valor":gym[3]==0xffffd44a?"Instinct":
            gym[3]==0xff3899ff?"Mystic":"Neutral or unknown";
        String id=gymIds.get(gym);
        AutoGymPreferences settings=AutoGym.preferences();
        new AlertDialog.Builder(Theme.wrap(getContext())).setTitle("Gym")
            .setMessage(team+" · "+distance(gym[0],gym[1])
                +"\nAuto Gym · "+(settings.walk?"Walk":"Teleport")+" · "+AutoGymPreferences.radiusSummary(settings.radiusM)
                +"\nPlace defender: "+(settings.deploy?"On":"Off")+" · Feed berries: "+(settings.feed?"On":"Off"))
            .setNeutralButton("Auto Gym",(dialog,which)->{
                try{AutoGym.startSelected(id,gym[0],gym[1]);}
                catch(IllegalArgumentException|IllegalStateException e){
                    android.widget.Toast.makeText(getContext(),e.getMessage(),android.widget.Toast.LENGTH_LONG).show();
                }
            })
            .setPositiveButton("Walk to gym",(dialog,which)->walkHere(gym[0],gym[1]))
            .setNegativeButton("Close",null).show();
    }

    private void showWalk(double a,double b){
        new AlertDialog.Builder(Theme.wrap(getContext())).setTitle(selection.isEmpty()?"Map location":selection)
            .setMessage(distance(a,b)).setNegativeButton("Close",null)
            .setPositiveButton("Walk here",(w,i)->walkHere(a,b)).show();
    }
    private void showPokemon(NearbyData.NativeRow selected){
        if(!(getContext() instanceof Activity))return;
        Activity activity=(Activity)getContext();
        if(activity.isFinishing()||activity.isDestroyed())return;
        Double level=selected.own==null?null:selected.own.preciseLevel;
        NearbyData.Ivs iv=selected.own==null?null:selected.own.ivs;
        String source="";
        for(NearbyData.Row row:Control.nearby.view(lat,lon).rows){
            if(selected.encounterId==null||!selected.encounterId.equals(row.base.encounterId))continue;
            if(level==null&&row.level!=null)level=row.level.doubleValue();
            if(iv==null&&row.ivs!=null){iv=row.ivs;source=row.ivSource==NearbyData.Source.PROVIDER?" (provider)":"";}
            break;
        }
        String details=distance(selected.lat,selected.lon)
            +"\nLevel · "+(level==null?"Unavailable":level==Math.rint(level)?String.valueOf(level.intValue()):level.toString())
            +"\nIV · "+(iv==null?"Unavailable":String.format(java.util.Locale.US,"%.1f%% (%s)%s",iv.percent(),iv,source));
        selection=name(selected.speciesId)+" · "+(level==null?"Lv —":"Lv "+level)+" · "+(iv==null?"IV —":String.format(java.util.Locale.US,"%.1f%%",iv.percent()));
        if(selected.encounterId==null)return;
        final String id=selected.encounterId;
        boolean inspect=level==null||iv==null;
        if(inspect){Control.requestAodInspect(id);details+="\nReading encounter details…";}
        final String initial=details;
        AlertDialog d=new AlertDialog.Builder(Theme.wrap(activity)).setTitle(name(selected.speciesId)).setMessage(details)
            .setPositiveButton("Catch",(w,i)->{Control.requestAodCatch(id,false);selectionAt=android.os.SystemClock.elapsedRealtime();invalidate();})
            .setNegativeButton("Catch & keep",(w,i)->{Control.requestAodCatch(id,true);selectionAt=android.os.SystemClock.elapsedRealtime();invalidate();})
            .setNeutralButton("Walk here",(w,i)->walkHere(selected.lat,selected.lon)).create();
        d.show();
        if(inspect){
            android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
            long started=android.os.SystemClock.elapsedRealtime();
            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            Runnable poll=new Runnable(){public void run(){
                if(!d.isShowing())return;
                Control.AodDetails result=Control.aodDetails(id);
                String status=Control.aodCatchStatus();
                if(result!=null||android.os.SystemClock.elapsedRealtime()-started>25000||
                    status.contains("unavailable")||status.contains("timed out")){
                    String message=result==null?initial.replace("\nReading encounter details…","\nEncounter details unavailable"):
                        distance(selected.lat,selected.lon)
                        +"\nLevel · "+(result.level==null?"Unavailable":result.level)
                        +"\nIV · "+(result.ivs==null?"Unavailable":String.format(java.util.Locale.US,"%.1f%% (%s)",result.ivs.percent(),result.ivs));
                    d.setMessage(message);
                    d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    d.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                    return;
                }
                handler.postDelayed(this,500);
            }};
            d.setOnDismissListener(w->handler.removeCallbacksAndMessages(null));
            handler.post(poll);
        }
    }
    private String distance(double a,double b){return Math.round(Math.hypot(x(b)-cx,y(a)-cy)/scale)+" m";}
    @Override protected void onDraw(Canvas c){
        float w=getWidth(),h=getHeight();
        dp=Math.max(getResources().getDisplayMetrics().density,Math.min(w/400,h/260));
        cx=w/2;cy=h/2;scale=Math.min(cx,cy)/metres;
        paint.setStrokeWidth(1.5f*dp);
        paint.setStyle(Paint.Style.STROKE);paint.setColor(0xff222629);
        for(int i=1;i<=4;i++)c.drawCircle(cx,cy,metres*scale*i/2,paint);
        c.drawLine(0,cy,w,cy,paint);c.drawLine(cx,0,cx,h,paint);
        for(double[] f:forts){
            float a=x(f[1]),b=y(f[0]);
            if(a<0||a>w||b<0||b>h)continue;
            c.save();c.translate(a,b);c.scale(dp,dp);
            paint.setStyle(Paint.Style.FILL);
            if(f[2]==0){
                if(f[4]>System.currentTimeMillis()){
                    paint.setColor(0xffbf5050);c.drawCircle(0,0,8,paint);
                    paint.setColor(0xff000000);c.drawCircle(0,0,6,paint);
                }
                paint.setColor(0xff285766);c.drawCircle(0,0,4.5f,paint);
                paint.setColor(0xff001932);c.drawCircle(0,0,2,paint);
            }else{
                c.rotate(45);
                paint.setColor(0xff000000);c.drawRect(-8,-8,8,8,paint);
                paint.setColor((int)f[3]);c.drawRect(-6,-6,6,6,paint);
            }
            c.restore();
        }
        paint.setStyle(Paint.Style.FILL);
        for(NearbyData.NativeRow r:wild){
            float a=x(r.lon),b=y(r.lat);
            paint.setColor(0xff000000);c.drawCircle(a,b,5*dp,paint);
            paint.setColor(0xfff4f6ff);c.drawCircle(a,b,4*dp,paint);
        }
        paint.setColor(0xff50bcff);
        paint.setStrokeWidth(1.5f*dp);
        double[] previousPoint=null;
        for(double[] point:trail){
            if(previousPoint!=null)
                c.drawLine(x(previousPoint[1]),y(previousPoint[0]),x(point[1]),y(point[0]),paint);
            previousPoint=point;
        }
        if(previousPoint!=null)c.drawLine(x(previousPoint[1]),y(previousPoint[0]),cx,cy,paint);
        if(Control.engine.walking){
            paint.setColor(0xff4fae94);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.5f*dp);
            MotionEngine.RouteSnapshot route=Control.engine.routeSnapshot();
            android.graphics.Path path=new android.graphics.Path();path.moveTo(cx,cy);
            if(route!=null){
                for(int i=route.visited;i<route.points.length;i++)path.lineTo(x(route.points[i][1]),y(route.points[i][0]));
            }else path.lineTo(x(Control.engine.targetLongitude),y(Control.engine.targetLatitude));
            c.drawPath(path,paint);paint.setStyle(Paint.Style.FILL);
        }
        paint.setColor(0xff000000);c.drawCircle(cx,cy,12*dp,paint);
        paint.setColor(0xffffffff);c.drawCircle(cx,cy,9*dp,paint);
        paint.setColor(0xff136655);c.drawCircle(cx,cy,6*dp,paint);
        paint.setColor(0xf0000000);c.drawRect(0,0,w,48*dp,paint);c.drawRect(0,h-36*dp,w,h,paint);
        paint.setColor(0xffeeeeee);paint.setTextSize(15*dp);
        c.drawText("N ↑    "+metres+" m",10*dp,30*dp,paint);
        String status=Control.aodCatchStatus();
        String footer=!status.isEmpty()&&android.os.SystemClock.elapsedRealtime()-selectionAt<8000?status:
            selection.isEmpty()?"●  Pokémon   "+wild.size()+"     Tap the map":selection;
        c.drawText(footer,10*dp,h-10*dp,paint);
        paint.setTextSize(26*dp);
        c.drawText("−",w-86*dp,34*dp,paint);c.drawText("+",w-34*dp,34*dp,paint);
    }
}
