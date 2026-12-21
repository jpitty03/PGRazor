package dev.pgrazor;
import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.location.*;
import android.os.*;
import android.util.AtomicFile;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
public final class Cooldown {
    private static final CooldownState state=new CooldownState();
    private static final ExecutorService io=Executors.newSingleThreadExecutor();
    private static final ExecutorService geo=Executors.newSingleThreadExecutor();
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static final Map<String,String> countries=new ConcurrentHashMap<>();
    private static AtomicFile file; private static long nextId; private static Context context;
    private static volatile IOException writeFailure;
    public static synchronized void init(Context app){context=app.getApplicationContext();file=new AtomicFile(AccountProfiles.file(app,"cooldown-history.txt"));try{state.decode(new String(file.readFully(),StandardCharsets.UTF_8));for(CooldownState.Entry e:state.rows)nextId=Math.max(nextId,e.id);}catch(IOException ignored){}}
    static void flush() throws IOException {
        try {io.submit(()->{}).get(2500,TimeUnit.MILLISECONDS);if(writeFailure!=null)throw writeFailure;}
        catch(Exception error){throw new IOException("Cooldown save did not finish",error);}
    }
    private static void save(){final String data=state.encode();final AtomicFile f=file;if(f==null)return;io.execute(()->{FileOutputStream out=null;try{out=f.startWrite();out.write(data.getBytes(StandardCharsets.UTF_8));f.finishWrite(out);writeFailure=null;}catch(IOException e){writeFailure=e;if(out!=null)f.failWrite(out);Control.event("cooldown-save-error",e.toString());}});}
    public static synchronized void record(String action){double lat=Control.currentLatitude(),lon=Control.currentLongitude();if(!CooldownState.valid(lat,lon))return;long now=System.currentTimeMillis();if(!state.rows.isEmpty()){CooldownState.Entry last=state.rows.get(0);if(action.equals("Gym battle")&&last.action.equals(action)&&CooldownState.distance(lat,lon,last.lat,last.lon)<0.01&&now-last.time<60000){state.rows.set(0,new CooldownState.Entry(last.id,now,lat,lon,action));if(now/5000!=last.time/5000)save();return;}if(last.action.equals(action)&&now-last.time<1500&&CooldownState.distance(lat,lon,last.lat,last.lon)<0.01)return;}state.add(new CooldownState.Entry(++nextId,now,lat,lon,action));save();}
    /** A caught Pokémon from the native catch record, shown on the throw row that caught it. Quest catches are not cooldown rows. */
    static synchronized void noteCatch(String json){try{org.json.JSONObject o=new org.json.JSONObject(json);if("research".equals(o.optString("kind")))return;if(state.attachCatch(System.currentTimeMillis(),o.optInt("dex"),o.optBoolean("shiny")))save();}catch(org.json.JSONException ignored){}}
    public static synchronized long remaining(){if(!Control.locationKnown())return 0;return state.remaining(System.currentTimeMillis(),Control.currentLatitude(),Control.currentLongitude());}
    /** remaining() plus extra ms of margin (Shiny Sniper's extra wait); none when there is no cooldown. */
    public static synchronized long remainingWith(long extra){if(!Control.locationKnown())return 0;return state.remaining(System.currentTimeMillis(),Control.currentLatitude(),Control.currentLongitude(),extra);}
    /** Read-only destination estimate: never records teleporting as a cooldown action. */
    public static synchronized long remainingAt(double lat,double lon){return state.remaining(System.currentTimeMillis(),lat,lon);}
    public static synchronized boolean hasHistory(){return !state.rows.isEmpty();}
    public static synchronized String label(){if(state.rows.isEmpty())return "Est. 0:00:00";if(!Control.locationKnown())return "Waiting for GPS";long seconds=(remaining()+999)/1000;return String.format(Locale.US,"Est. %d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60);}
    private static synchronized ArrayList<CooldownState.Entry> entries(){return new ArrayList<>(state.rows);}
    private static synchronized void remove(long id){state.rows.removeIf(e->e.id==id);save();}
    private static Button button(Context c,String text){Button b=new Button(c);b.setText(text);b.setAllCaps(false);b.setTextSize(12);return b;}
    /** The sprite cut to its visible pixels: the feed sprites are drawn to scale, so a Caterpie is a speck in its frame. */
    private static Bitmap trim(Bitmap b){
        if(b==null)return null;int w=b.getWidth(),h=b.getHeight();int[] px=new int[w*h];b.getPixels(px,0,w,0,0,w,h);
        int l=w,t=h,r=-1,bo=-1;for(int y=0;y<h;y++)for(int x=0;x<w;x++)if((px[y*w+x]>>>24)>16){if(x<l)l=x;if(x>r)r=x;if(y<t)t=y;if(y>bo)bo=y;}
        if(r<l||bo<t)return b;int side=Math.max(r-l+1,bo-t+1),cx=(l+r)/2,cy=(t+bo)/2;
        int x0=Math.max(0,Math.min(w-side,cx-side/2)),y0=Math.max(0,Math.min(h-side,cy-side/2));side=Math.min(side,Math.min(w,h));
        return Bitmap.createBitmap(b,x0,y0,side,side);
    }
    /** A row pill as wide as its label: no stock minimum width, slim side padding. */
    private static Button pill(Context c,String text){Button b=button(c,text);b.setMinWidth(0);b.setMinimumWidth(0);int side=Theme.dp(c,12);b.setPadding(side,b.getPaddingTop(),side,b.getPaddingBottom());b.setSingleLine(true);return b;}
    private static void country(TextView label,CooldownState.Entry e){String key=String.format(Locale.US,"%.2f,%.2f",e.lat,e.lon);String cached=countries.get(key);if(cached!=null){label.setText(cached);return;}label.setText("??");geo.execute(()->{String value="??";try{if(Geocoder.isPresent()){List<Address> found=new Geocoder(context,Locale.US).getFromLocation(e.lat,e.lon,1);if(found!=null&&!found.isEmpty()){String code=found.get(0).getCountryCode();if(code!=null&&code.matches("[A-Z]{2}"))value=new String(Character.toChars(0x1f1e6+code.charAt(0)-'A'))+new String(Character.toChars(0x1f1e6+code.charAt(1)-'A'));}}}catch(Exception ignored){}countries.put(key,value);final String result=value;main.post(()->label.setText(result));});}
    public static void show(Activity a){
        final Context ui=Theme.wrap(a); // full-screen, matching the PGRazor dark/light theme
        int unit=(int)(48*a.getResources().getDisplayMetrics().density);
        final LiveFeedIcons icons=new LiveFeedIcons(a);
        LinearLayout root=new LinearLayout(ui);root.setOrientation(1);root.setPadding(16,12,16,12);
        TextView note=new TextView(ui);note.setText("Estimated from recorded actions and current location. Teleporting and walking do not reset it. Automatic: throws at wild, raid and Team GO Rocket Pokémon, encounter berries, spins, gym attacks and defender placement. Use Add action for manual gym feeding, accessories or an action performed outside this app. Quest catches are excluded. Deleting history changes only this estimate.");note.setTextSize(12);root.addView(note);
        Button add=button(ui,"Add action at current location");root.addView(add);
        final int[] page={0}; final Runnable[] repaint={null};
        LinearLayout paging=new LinearLayout(ui); paging.setGravity(Gravity.CENTER_VERTICAL);
        Button previous=button(ui,"Previous"),next=button(ui,"Next"); TextView pageLabel=new TextView(ui);pageLabel.setGravity(Gravity.CENTER);
        paging.addView(previous,new LinearLayout.LayoutParams(-2,-2));paging.addView(pageLabel,new LinearLayout.LayoutParams(0,-2,1));paging.addView(next,new LinearLayout.LayoutParams(-2,-2));root.addView(paging);
        ScrollView scroll=new ScrollView(ui);LinearLayout list=new LinearLayout(ui);list.setOrientation(1);scroll.addView(list);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        Runnable render=()->{list.removeAllViews();ArrayList<CooldownState.Entry> rows=entries();int pages=Math.max(1,(rows.size()+39)/40);page[0]=Math.min(page[0],pages-1);previous.setEnabled(page[0]>0);next.setEnabled(page[0]+1<pages);pageLabel.setText((page[0]+1)+" / "+pages);if(rows.isEmpty()){TextView empty=new TextView(ui);empty.setText("No recorded actions yet");list.addView(empty);}for(CooldownState.Entry e:rows.subList(page[0]*40,Math.min(rows.size(),(page[0]+1)*40))){LinearLayout row=new LinearLayout(ui);row.setGravity(Gravity.CENTER_VERTICAL);TextView flag=new TextView(ui);flag.setTextSize(20);row.addView(flag,new LinearLayout.LayoutParams(unit/2,-2));country(flag,e);ImageView mon=new ImageView(ui);int monSize=Theme.dp(ui,44);Bitmap sprite=e.dex>0?trim(icons.pokemon(e.dex)):null;if(sprite!=null)mon.setImageBitmap(sprite);row.addView(mon,new LinearLayout.LayoutParams(monSize,monSize));/* the slot stays empty on other rows so the text lines up */TextView info=new TextView(ui);info.setText(new SimpleDateFormat("MM-dd HH:mm:ss",Locale.US).format(new Date(e.time))+"\n"+e.action+(e.shiny?" ✨":"")+String.format(Locale.US,"\n%.5f, %.5f",e.lat,e.lon));info.setTextSize(12);row.addView(info,new LinearLayout.LayoutParams(0,-2,1));Button copy=pill(ui,"Copy"),map=pill(ui,"Map"),del=pill(ui,"Delete");row.addView(copy,new LinearLayout.LayoutParams(-2,-2));row.addView(map,new LinearLayout.LayoutParams(-2,-2));row.addView(del,new LinearLayout.LayoutParams(-2,-2));copy.setOnClickListener(v->{((ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Coordinates",String.format(Locale.US,"%.7f, %.7f",e.lat,e.lon)));Toast.makeText(a,"Coordinates copied",Toast.LENGTH_SHORT).show();});map.setOnClickListener(v->WorldMapDialog.show(a,e.lat,e.lon,(lat,lon)->mapApply(a,lat,lon,false),(lat,lon)->mapApply(a,lat,lon,true)));del.setOnClickListener(v->{remove(e.id);list.removeView(row);});list.addView(row);}Theme.style(list);};
        repaint[0]=render;
        previous.setOnClickListener(v->{if(page[0]>0){page[0]--;repaint[0].run();scroll.scrollTo(0,0);}});
        next.setOnClickListener(v->{page[0]++;repaint[0].run();scroll.scrollTo(0,0);});
        add.setOnClickListener(v->{String[] kinds={"Catch / ball throw","Berry feeding","Pok\u00e9Stop spin","Gym placement / feeding","Gym battle","Accessory action"};
            AlertDialog pick=ChoiceList.attach(new AlertDialog.Builder(ui).setTitle("Record action here").setNegativeButton("Cancel",null).create(),kinds,i->{record(kinds[i]);render.run();});
            pick.setOnShowListener(d->Theme.chrome(pick));pick.show();});render.run();
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Cooldown history").setView(root).setPositiveButton("Close",null).create();
        dialog.setOnShowListener(d->{Theme.fullScreen(dialog);Theme.style(root);Theme.chrome(dialog);});
        DialogLifecycle.bind(a,dialog,null);
        dialog.show();
    }
    /** Applies a destination chosen from the history map, validating adapter readiness first (never a dummy no-op). */
    private static boolean mapApply(Activity a,double lat,double lon,boolean walk){
        if(!Control.canEnable()){Toast.makeText(a,"Location adapter is not ready",Toast.LENGTH_SHORT).show();return false;}
        try{
            if(walk)Control.walkTo(lat,lon);else Control.teleport(lat,lon);
            Control.event(walk?"cooldown-map-walk":"cooldown-map-teleport",String.format(Locale.US,"lat=%.7f lon=%.7f",lat,lon));
            return true;
        }catch(IllegalArgumentException error){Toast.makeText(a,"Select valid coordinates",Toast.LENGTH_SHORT).show();return false;}
    }
}
