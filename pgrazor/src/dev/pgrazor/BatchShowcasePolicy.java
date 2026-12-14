package dev.pgrazor;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/** Platform-free rules for Auto Showcase Enter: caps, day rollover, the SC1 slot and the timezone tour. */
final class BatchShowcasePolicy {
    private BatchShowcasePolicy() {}

    static final int MAX_SHOWCASES=5,MAX_DAILY_ATTEMPTS=50,DEFAULT_DAILY_ATTEMPTS=10;
    static final int SCOPE_NEARBY=0,SCOPE_RADIUS=1;
    static final int MIN_RADIUS_M=100,MAX_RADIUS_M=50000,DEFAULT_RADIUS_M=2000;

    /** One stop of the timezone tour: an IANA id, a label and the city the player is moved to. */
    static final class Zone {
        final String id,label;final double latitude,longitude;
        Zone(String id,String label,double latitude,double longitude){this.id=id;this.label=label;this.latitude=latitude;this.longitude=longitude;}
    }
    /** East to west across the date line: New Zealand first, then Sydney, then the zones behind them. */
    static final Zone[] ZONES={
        new Zone("Pacific/Auckland","Auckland, New Zealand",-36.8485,174.7633),
        new Zone("Australia/Sydney","Sydney, Australia",-33.8688,151.2093),
        new Zone("Australia/Brisbane","Brisbane, Australia",-27.4698,153.0251),
        new Zone("Australia/Adelaide","Adelaide, Australia",-34.9285,138.6007),
        new Zone("Asia/Tokyo","Tokyo, Japan",35.6762,139.6503),
        new Zone("Asia/Seoul","Seoul, South Korea",37.5665,126.9780),
        new Zone("Australia/Perth","Perth, Australia",-31.9505,115.8605),
        new Zone("Asia/Singapore","Singapore",1.3521,103.8198),
        new Zone("Asia/Kolkata","Mumbai, India",19.0760,72.8777),
        new Zone("Europe/London","London, United Kingdom",51.5074,-0.1278),
        new Zone("America/New_York","New York, United States",40.7128,-74.0060),
        new Zone("America/Chicago","Chicago, United States",41.8781,-87.6298),
        new Zone("America/Denver","Denver, United States",39.7392,-104.9903),
        new Zone("America/Los_Angeles","Los Angeles, United States",34.0522,-118.2437)
    };

    static int clampActive(long value){return (int)Math.max(1,Math.min(MAX_SHOWCASES,value));}
    static int clampDaily(long value){return (int)Math.max(1,Math.min(MAX_DAILY_ATTEMPTS,value));}
    static int clampRadius(long value){return (int)Math.max(MIN_RADIUS_M,Math.min(MAX_RADIUS_M,value));}
    static int clampScope(long value){return value==SCOPE_RADIUS?SCOPE_RADIUS:SCOPE_NEARBY;}
    static boolean validMode(long mode){return mode>=0&&mode<=2;}
    static boolean validPhase(String value) {
        return "scanning".equals(value)||"ready".equals(value)||"running".equals(value)
            ||"done".equals(value)||"stopped".equals(value)||"error".equals(value);
    }
    static boolean terminal(String phase){return "done".equals(phase)||"stopped".equals(phase)||"error".equals(phase);}

    /** Local calendar day as yyyymmdd; a different value means the daily counters start over. */
    static int dayKey(long millis,TimeZone zone) {
        Calendar c=Calendar.getInstance(zone,Locale.US);c.setTimeInMillis(millis);
        return c.get(Calendar.YEAR)*10000+(c.get(Calendar.MONTH)+1)*100+c.get(Calendar.DAY_OF_MONTH);
    }
    static boolean validDayKey(long key){
        long year=key/10000,month=key/100%100,day=key%100;
        if(year<2000||year>9999||month<1||month>12)return false;
        int[] days={31,28,31,30,31,30,31,31,30,31,30,31};
        boolean leap=year%4==0&&(year%100!=0||year%400==0);
        int last=days[(int)month-1]+(month==2&&leap?1:0);
        return day>=1&&day<=last;
    }
    /** Attempts left today; never negative, whatever a corrupt counter says. */
    static int attemptsLeft(int cap,int used){return Math.max(0,clampDaily(cap)-Math.max(0,used));}
    /** Showcase slots left under the hard cap of five simultaneous entries. */
    static int slotsLeft(int cap,int active){return Math.max(0,Math.min(MAX_SHOWCASES,clampActive(cap))-Math.max(0,active));}

    /** SC1|token|mode|maxShowcases|maxDaily|attemptsToday|activeShowcases|scope|radiusM|hopSeq|dayKey|zoneId */
    static String config(long token,int mode,int maxShowcases,int maxDaily,int attempts,int active,int scope,int radiusM,
                         long hopSeq,int dayKey,String zoneId) {
        return "SC1|"+token+"|"+mode+"|"+clampActive(maxShowcases)+"|"+clampDaily(maxDaily)+"|"+Math.max(0,Math.min(MAX_DAILY_ATTEMPTS,attempts))
            +"|"+Math.max(0,Math.min(MAX_SHOWCASES,active))+"|"+clampScope(scope)+"|"+clampRadius(radiusM)+"|"+Math.max(0,hopSeq)
            +"|"+dayKey+"|"+(zoneId==null?"":zoneId);
    }
    /** The next zone after {@code index} (-1 starts the tour), or -1 once the tour has visited every zone. */
    static int nextZone(int index){return index+1<ZONES.length?index+1:-1;}
    static String zoneId(int index){return index>=0&&index<ZONES.length?ZONES[index].id:"";}
}
