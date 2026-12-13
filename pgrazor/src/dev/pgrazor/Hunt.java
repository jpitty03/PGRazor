package dev.pgrazor;

import java.util.ArrayList;
import java.util.Collections;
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
    static final int ALL=ACTIVE|LOADED|SHINY|COSTUME|PERFECT|ZERO|DUST|MISSING|UPGRADE|ALERT|MISSING_SHINY;
    static final int MAX_GOAL=9999;
    static final int MAX_DUST_GOAL=9999999;
    private static final int MAX_SPECIES=10000, MAX_STOCK=50000, MAX_ALERTS=4096;
    private static final long QUIET_MS=10000;
    static final class Owned {
        int count,shiny,unknownShiny,perfect,xxs,xxl,background,costume,best=-1;
        final HashMap<String,Integer> forms=new HashMap<>();
        int formDefault,formUnknown;
        boolean needsShiny(){return shiny==0&&unknownShiny==0;}
        /** Stored forms for one species: named forms sorted, then the default form, then unknown. Absence is never read as a form. */
        String formsText(){
            List<String> names=new ArrayList<>(forms.keySet());
            Collections.sort(names);
            StringBuilder text=new StringBuilder();
            for(String name:names)appendForm(text,name+" ×"+forms.get(name));
            if(formDefault>0)appendForm(text,"default ×"+formDefault);
            if(formUnknown>0)appendForm(text,"form unknown ×"+formUnknown);
            return text.toString();
        }
        private static void appendForm(StringBuilder text,String segment){
            if(text.length()>0)text.append(" · ");
            text.append(segment);
        }
    }

    static final class Inventory {
        private final HashMap<Integer,Owned> species=new HashMap<>();
        private int parts,next;
        int total,shiny,perfect;
        long captured;
        Owned get(int id){return species.get(id);}
        int size(){return species.size();}
        List<Integer> ids(){return new ArrayList<>(species.keySet());}

        static int integer(JSONObject row,String field){
            Object value=row.opt(field);
            if(!(value instanceof Integer||value instanceof Long))return -1;
            long number=((Number)value).longValue();
            return number>=0&&number<=Integer.MAX_VALUE?(int)number:-1;
        }

        boolean accept(int index,int count,boolean done,JSONArray rows){
            if(captured!=0||index!=next||count<1||count>MAX_STOCK||index>=count||
               next!=0&&count!=parts||done!=(index+1==count)||rows==null||
               rows.length()==0||rows.length()>MAX_STOCK-total)return false;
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
                // The storage read reports a form name, "" for the default form. A row without the
                // field is unknown, never silently counted as the default form.
                Object rawForm=row.opt("form");
                if(!(rawForm instanceof String))owned.formUnknown++;
                else{
                    String form=((String)rawForm).toUpperCase(Locale.ROOT);
                    if(form.isEmpty()||form.equals("0")||form.equals("NONE")||form.equals("NORMAL")||form.equals("UNSET")||
                       form.endsWith("_NORMAL")||form.endsWith("_UNSET"))owned.formDefault++;
                    else owned.forms.merge(form,1,Integer::sum);
                }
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

    static int sanitizeGoal(int goal){return Math.max(0,Math.min(MAX_GOAL,goal));}

    /**
     * One honest goal line. Catches and encounters (seen) stay separate: the game's own caught and
     * seen counters, measured over the window since the hunt began. When the measurement history is
     * shorter than the window, the count only covers the measured part, so it is labelled a lower bound.
     */
    static String goalLine(double caught,double seen,int goal,long coveredMs,long windowMs){
        String counts=(long)Math.rint(caught)+" caught, "+(long)Math.rint(seen)+" encountered";
        String partial=coveredMs<windowMs?"at least ":"";
        if(goal<=0)return partial+counts+" since this hunt began.";
        String goalText;
        if(caught>=goal)goalText="Goal reached: "+goal+" caught. ";
        else goalText="Goal: "+goal+" caught. ";
        return goalText+partial+counts+" since this hunt began.";
    }

    static int sanitizeDustGoal(int goal){return Math.max(0,Math.min(MAX_DUST_GOAL,goal));}

    /**
     * One honest Stardust line. Earned and spent stay separate (net is their difference) and come
     * from the game's measured counters; per-species bonus estimates are never added in. When the
     * measurement history is shorter than the hunt, the line is labelled as the measured part only.
     */
    static String dustLine(double earned,double spent,int goal,long coveredMs,long windowMs){
        long gained=Math.round(earned),used=Math.round(spent);
        String counts=gained+" earned, "+used+" spent, "+(gained-used)+" net";
        String partial=coveredMs<windowMs?"Measured part only: ":"";
        if(goal<=0)return partial+counts+" since this hunt began.";
        String goalText=earned>=goal?"Dust goal reached: "+goal+" earned. ":"Dust goal: "+goal+" earned. ";
        return goalText+partial+counts+" since this hunt began.";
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
        private static final long ALIAS_MS=10*60*1000L;
        private final LinkedHashMap<String,Long> seen=new LinkedHashMap<>();
        private final LinkedHashMap<String,Long> feedAliases=new LinkedHashMap<>();
        private final LinkedHashMap<String,Long> feedIdAliases=new LinkedHashMap<>();
        private final LinkedHashMap<String,Long> loadedAliases=new LinkedHashMap<>();
        private long next;
        void clear(){seen.clear();feedAliases.clear();feedIdAliases.clear();loadedAliases.clear();next=0;}
        int count(){return seen.size();}
        List<NearbyItem> fresh(List<NearbyItem> items,long now,boolean ready){
            List<NearbyItem> fresh=new ArrayList<>();
            if(now<next)return fresh;
            for(NearbyItem item:items){
                if(!item.isPokemon()||item.row!=null&&!ready)continue;
                long end=item.endsAt(now);
                if(end>0&&end<=now)continue;
                boolean feed=item.row==null;
                String id=feed?item.feed.encounterId:item.row.base.encounterId;
                boolean anonymous=id==null||id.isEmpty();
                String spatial=item.dexId()+"@"+Math.round(item.lat*100000)+","+Math.round(item.lon*100000);
                String key=id!=null&&!id.isEmpty()?"e:"+id:(feed?"s:":"l:")+spatial;
                Long previous=seen.get(key);
                if(previous!=null&&previous>now)continue;
                // A feed and the loaded encounter it becomes may carry different keys, and either can
                // arrive first. Suppress the transition once, then remember the loaded key.
                if(feed){
                    if(anonymous){
                        String alias=nearAlias(loadedAliases,item.dexId(),item.lat,item.lon,now);
                        if(alias!=null){loadedAliases.remove(alias);remember(key,end);continue;}
                    }
                }else{
                    String alias=nearAlias(feedAliases,item.dexId(),item.lat,item.lon,now);
                    if(alias!=null){feedAliases.remove(alias);remember(key,end);continue;}
                    if(anonymous){
                        alias=nearAlias(feedIdAliases,item.dexId(),item.lat,item.lon,now);
                        if(alias!=null){feedIdAliases.remove(alias);remember(key,end);continue;}
                    }
                }
                remember(key,end);
                // A feed with a trusted ID is only paired with an ID-less loaded row; a loaded row
                // with a different trusted ID is never merged by position.
                if(feed)putAlias(anonymous?feedAliases:feedIdAliases,spatial,aliasUntil(end,now),now);
                else putAlias(loadedAliases,spatial,aliasUntil(end,now),now);
                fresh.add(item);
            }
            if(!fresh.isEmpty())next=now+QUIET_MS;
            return fresh;
        }
        private void remember(String key,long end){
            if(seen.size()>=MAX_ALERTS)seen.remove(seen.keySet().iterator().next());
            seen.put(key,end>0?end:Long.MAX_VALUE);
        }
        private static long aliasUntil(long end,long now){return Math.min(end>0?end:now+ALIAS_MS,now+ALIAS_MS);}
        private static void putAlias(LinkedHashMap<String,Long> aliases,String spatial,long until,long now){
            if(aliases.size()>=MAX_ALERTS){
                java.util.Iterator<java.util.Map.Entry<String,Long>> it=aliases.entrySet().iterator();
                while(it.hasNext()){
                    if(it.next().getValue()<=now)it.remove();
                }
            }
            if(aliases.size()>=MAX_ALERTS)aliases.remove(aliases.keySet().iterator().next());
            aliases.put(spatial,until);
        }
        /** A feed without an encounter ID may report the same spawn within the merger's position tolerance. */
        private static String nearAlias(LinkedHashMap<String,Long> aliases,int species,double lat,double lon,long now){
            java.util.Iterator<java.util.Map.Entry<String,Long>> it=aliases.entrySet().iterator();
            while(it.hasNext()){
                java.util.Map.Entry<String,Long> entry=it.next();
                if(entry.getValue()<=now){it.remove();continue;}
                String alias=entry.getKey();
                int at=alias.indexOf('@'),comma=alias.indexOf(',',at+1);
                if(at<0||comma<0)continue;
                try{
                    int dex=Integer.parseInt(alias.substring(0,at));
                    double alat=Long.parseLong(alias.substring(at+1,comma))/100000.0;
                    double alon=Long.parseLong(alias.substring(comma+1))/100000.0;
                    if(dex==species&&NearbyData.distanceMeters(lat,lon,alat,alon)<=NearbyMerger.MATCH_METERS)return alias;
                }catch(NumberFormatException ignored){}
            }
            return null;
        }
    }
}
