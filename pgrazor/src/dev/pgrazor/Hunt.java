package dev.pgrazor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

final class Hunt {
    static final int ACTIVE=1, LOADED=2, SHINY=4, COSTUME=8, PERFECT=16, ZERO=32, DUST=64,
        MISSING=128, UPGRADE=256, ALERT=512, MISSING_SHINY=1024;
    static final int STORAGE=MISSING|UPGRADE|MISSING_SHINY;
    private static final int MAX_SPECIES=10000, MAX_STOCK=50000, MAX_ALERTS=4096;
    private static final long QUIET_MS=10000;
    static final class Owned {
        int count,shiny,unknownShiny,perfect,xxs,xxl,background,costume,best=-1;
        boolean needsShiny(){return shiny==0&&unknownShiny==0;}
    }

    static final class Inventory {
        static int integer(JSONObject row,String field){
            Object value=row.opt(field);
            if(!(value instanceof Integer||value instanceof Long))return -1;
            long number=((Number)value).longValue();
            return number>=0&&number<=Integer.MAX_VALUE?(int)number:-1;
        }
        private final HashMap<Integer,Owned> species=new HashMap<>();
        private int parts,next;
        int total,shiny,perfect;
        long captured;
        Owned get(int id){return species.get(id);}
        int size(){return species.size();}
        List<Integer> ids(){return new ArrayList<>(species.keySet());}

        boolean accept(int index,int count,boolean done,JSONArray rows){
            if(captured!=0||index!=next||count<1||count>MAX_STOCK||index>=count||
               next!=0&&count!=parts||done!=(index+1==count)||rows==null||
               (rows.length()==0&&!done)||rows.length()>MAX_STOCK-total)return false;
            parts=count;
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.optJSONObject(i);
                if(row==null)return false;
                int dex=integer(row,"dex");
                NearbyData.Ivs iv=NearbyData.Ivs.of(integer(row,"atk"),integer(row,"def"),integer(row,"hp"));
                if(dex<1||dex>MAX_SPECIES||iv==null)return false;
                Owned owned=species.get(dex);
                if(owned==null){owned=new Owned();species.put(dex,owned);}
                total++;owned.count++;
                int sum=iv.attack+iv.defense+iv.stamina;
                owned.best=Math.max(owned.best,sum);
                if(sum==45){perfect++;owned.perfect++;}
                if(!(row.opt("shiny") instanceof Boolean))owned.unknownShiny++;
                else if(row.optBoolean("shiny")){shiny++;owned.shiny++;}
                String size=row.optString("size","").toUpperCase(Locale.ROOT);
                if(size.equals("XXS")||size.endsWith("_XXS"))owned.xxs++;
                if(size.equals("XXL")||size.endsWith("_XXL"))owned.xxl++;
                if(named(row,"costume"))owned.costume++;
                if(named(row,"background"))owned.background++;
            }
            next++;
            return true;
        }

        private static boolean named(JSONObject row,String key){
            if(row.isNull(key))return false;
            String value=row.optString(key,"").toUpperCase(Locale.ROOT);
            return !value.isEmpty()&&!value.equals("0")&&!value.equals("NONE")&&!value.endsWith("_UNSET")&&
                !value.equals("UNSET")&&!value.endsWith("_NONE")&&!value.equals("NORMAL");
        }
    }

    static boolean matches(int rules,NearbyItem item,Inventory bag){
        if((rules&ACTIVE)==0)return true;
        if(!item.isPokemon()||item.dexId()<=0)return false;
        if((rules&LOADED)!=0&&item.row==null)return false;
        if((rules&SHINY)!=0&&(item.row==null||!Boolean.TRUE.equals(item.row.shiny)))return false;
        if((rules&COSTUME)!=0){
            Integer costume=item.row!=null?item.row.base.costume:item.feed.costume;
            if(costume==null||costume<=0)return false;
        }
        if((rules&DUST)!=0&&CatchDust.bonus(item.dexId())<=0)return false;
        int sum=-1;
        if((rules&(PERFECT|ZERO|UPGRADE))!=0){
            NearbyData.Ivs iv=item.ivs();
            if(iv==null)return false;
            sum=iv.attack+iv.defense+iv.stamina;
            if((rules&PERFECT)!=0&&sum!=45||(rules&ZERO)!=0&&sum!=0)return false;
        }
        if((rules&STORAGE)==0)return true;
        if(bag==null||bag.captured==0)return false;
        Owned owned=bag.get(item.dexId());
        if((rules&MISSING)!=0&&owned!=null)return false;
        if((rules&MISSING_SHINY)!=0&&owned!=null&&!owned.needsShiny())return false;
        return (rules&UPGRADE)==0||owned!=null&&sum>owned.best;
    }

    static final class Alerts {
        private final LinkedHashMap<String,Long> seen=new LinkedHashMap<>();
        private long next;
        void clear(){seen.clear();next=0;}
        int count(){return seen.size();}
        List<NearbyItem> fresh(List<NearbyItem> items,long now,boolean ready){
            List<NearbyItem> fresh=new ArrayList<>();
            if(now<next)return fresh;
            for(NearbyItem item:items){
                if(!item.isPokemon()||item.row!=null&&!ready)continue;
                long end=item.endsAt(now);
                if(end>0&&end<=now)continue;
                String id=item.row!=null?item.row.base.encounterId:item.feed.encounterId;
                String location=item.dexId()+"@"+Math.round(item.lat*100000)+","+Math.round(item.lon*100000);
                boolean identified=id!=null&&!id.isEmpty();
                String key=identified?"e:"+id:location;
                Long previous=seen.get(key);
                if(previous!=null&&previous>now)continue;
                Long report=identified?seen.remove(location):null;
                if(seen.size()>=MAX_ALERTS)seen.remove(seen.keySet().iterator().next());
                seen.put(key,end>0?end:Long.MAX_VALUE);
                if(report!=null&&report>now)continue;
                fresh.add(item);
            }
            if(!fresh.isEmpty())next=now+QUIET_MS;
            return fresh;
        }
    }
}
