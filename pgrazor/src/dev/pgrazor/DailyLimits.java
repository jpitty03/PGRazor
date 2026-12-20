package dev.pgrazor;

import java.util.Calendar;

/** Profile-wide completed units. Independent of the current automation preset. */
final class DailyLimits {
    static final String SCOPE="automation-daily";
    static final String[] KEYS={"raids","rocket","max","gyms"};
    interface Store {
        int limit(String key);
        long tally(String key);
        void record(String key,long value);
        void setLimit(String key,int value);
    }
    static volatile Store store;
    static int day(Calendar c){return c.get(Calendar.YEAR)*1000+c.get(Calendar.DAY_OF_YEAR);}
    static int used(long tally,int today){return (int)(tally>>>32)==today?(int)tally:0;}
    static int limit(int i){return store==null?0:store.limit(KEYS[i]);}
    static int used(int i){return store==null?0:used(store.tally(KEYS[i]),day(Calendar.getInstance()));}
    static synchronized void completed(int i,int delta){
        if(store==null||delta<=0)return;
        int today=day(Calendar.getInstance());
        int total=used(store.tally(KEYS[i]),today)+delta;
        store.record(KEYS[i],((long)today<<32)|total);
    }
    static int capped(int i,int requested){
        int max=limit(i);
        if(max==0)return requested;
        int left=max-used(i);
        if(left<=0)throw new IllegalStateException("Maximum per day reached for "+KEYS[i]+".");
        return requested==0?left:Math.min(requested,left);
    }
    static int blocked(int mask){
        int result=0;
        for(int i=0;i<4;i++)if((mask&(1<<i))!=0){
            int max=limit(i);
            if(max>0&&used(i)>=max)result|=1<<i;
        }
        return result;
    }
}
