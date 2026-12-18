package dev.pgrazor;
import java.util.*;
/** Local estimate from PGSharp's published distance chart, read between rows; not server state. v0.3.21 took the
 * next row up instead, which made a few steps' walk cost a full minute (VGP+ and Catch on map stopped): the
 * player's Cooldown extra time is the safety margin instead. */
public final class CooldownState {
    public static final long MAX=7200000L;
    private static final double[] KM={0,1,2,3,5,7,9,10,12,18,26,42,65,76,81,100,220,250,350,375,460,500,565,700,800,900,1000,1100,1200,1300,1350};
    private static final double[] MIN={0,1,1,2,2,5,7,7,8,10,15,19,22,25,25,35,40,45,51,54,62,65,69,78,84,92,99,107,114,117,120};
    public static final class Entry {
        public final long id,time; public final double lat,lon; public final String action;
        /** The Pokémon a throw caught (National Dex number, 0 = none) and whether it was shiny. */
        public final int dex; public final boolean shiny;
        public Entry(long id,long time,double lat,double lon,String action){this(id,time,lat,lon,action,0,false);}
        public Entry(long id,long time,double lat,double lon,String action,int dex,boolean shiny){this.id=id;this.time=time;this.lat=lat;this.lon=lon;this.action=action;this.dex=dex>0&&dex<=1025?dex:0;this.shiny=this.dex>0&&shiny;}
        public boolean isThrow(){return action.toLowerCase(Locale.US).contains("throw");}
    }
    /**
     * Puts a caught Pokémon on the throw that caught it: the newest throw within 90 s, when it has none yet. A
     * newer row that is not a throw is passed over; a newer throw that already has a Pokémon ends the search.
     */
    public boolean attachCatch(long now,int dex,boolean shiny){
        if(dex<1||dex>1025)return false;
        for(int i=0;i<rows.size()&&i<8;i++){Entry e=rows.get(i);if(now-e.time>90000)return false;if(!e.isThrow())continue;if(e.dex>0)return false;
            rows.set(i,new Entry(e.id,e.time,e.lat,e.lon,e.action,dex,shiny));return true;}
        return false;
    }
    public final ArrayList<Entry> rows=new ArrayList<>();
    public static boolean valid(double lat,double lon){return Double.isFinite(lat)&&Double.isFinite(lon)&&Math.abs(lat)<=90&&Math.abs(lon)<=180;}
    public static double distance(double a,double b,double c,double d){double x=Math.toRadians(c-a),y=Math.toRadians(d-b);double h=Math.sin(x/2)*Math.sin(x/2)+Math.cos(Math.toRadians(a))*Math.cos(Math.toRadians(c))*Math.sin(y/2)*Math.sin(y/2);return 6371.0088*2*Math.asin(Math.sqrt(Math.min(1,Math.max(0,h))));}
    public static long duration(double km){if(!Double.isFinite(km)||km<0)throw new IllegalArgumentException();if(km<0.05)return 0;for(int i=1;i<KM.length;i++)if(km<=KM[i])return (long)Math.ceil((MIN[i-1]+(MIN[i]-MIN[i-1])*(km-KM[i-1])/(KM[i]-KM[i-1]))*60000);return MAX;}
    /** duration plus the player's extra time; no cooldown stays none. */
    public static long duration(double km,long extra){long d=duration(km);return d>0?d+Math.max(0,extra):0;}
    public long remaining(long now,double lat,double lon){return remaining(now,lat,lon,0);}
    public long remaining(long now,double lat,double lon,long extra){if(!valid(lat,lon))return MAX;extra=Math.max(0,extra);long wait=0;for(Entry e:rows){long elapsed=Math.max(0,now-e.time);if(elapsed>=MAX+extra)continue;wait=Math.max(wait,duration(distance(e.lat,e.lon,lat,lon),extra)-elapsed);}return Math.max(0,wait);}
    public void add(Entry e){if(!valid(e.lat,e.lon)||e.time<=0)return;rows.add(0,e);while(rows.size()>500)rows.remove(rows.size()-1);}
    public String encode(){StringBuilder b=new StringBuilder();for(Entry e:rows){b.append(e.id).append('|').append(e.time).append('|').append(e.lat).append('|').append(e.lon).append('|').append(e.action.replace('|',' ').replace('\n',' '));if(e.dex>0)b.append('|').append(e.dex).append(e.shiny?"s":"");b.append('\n');}return b.toString();}
    public void decode(String text){rows.clear();for(String line:text.split("\n")){try{String[] p=line.split("\\|",6);int dex=0;boolean shiny=false;if(p.length>5){shiny=p[5].endsWith("s");try{dex=Integer.parseInt(shiny?p[5].substring(0,p[5].length()-1):p[5]);}catch(NumberFormatException ignored){}}Entry e=new Entry(Long.parseLong(p[0]),Long.parseLong(p[1]),Double.parseDouble(p[2]),Double.parseDouble(p[3]),p[4],dex,shiny);if(valid(e.lat,e.lon)&&e.time>0&&rows.size()<500)rows.add(e);}catch(RuntimeException ignored){}}}
}
