package dev.pgrazor;

import java.util.Properties;

/** Pure Java account configuration and native wire serialization for the Buddy Emotion Engine. */
public final class BuddyEmotionPreferences {
    private boolean enabled, gifts, battle;
    private boolean overlay=true;
    private int reserve=50;
    private String berries="703,701,705";

    // Older builds can update either shorter form. Only use a longer record
    // while all of its saved timestamps still match the shorter one.
    static String readHistory(Properties p){
        String base=p.getProperty("buddyEmotionHistory","");
        int start=base.lastIndexOf('|')+1;
        if(start<=1||base.length()>256)return "";
        int fields=historyFields(base.substring(start));
        if(fields==7)return base; // Early builds wrote seven fields to the base key.
        if(fields!=6)return "";
        String extended=p.getProperty("buddyEmotionExtendedHistory","");
        if(extended.length()>256||!extended.startsWith(base+";")||historyFields(extended.substring(start))!=7)return base;
        String feeding=p.getProperty("buddyEmotionFeedingHistory","");
        return feeding.length()<=256&&feeding.startsWith(extended+";")&&historyFields(feeding.substring(start))==10
            ?feeding:extended;
    }

    static void writeHistory(Properties p,String history){
        int start=history.lastIndexOf('|')+1;
        int fields=start>1&&history.length()<=256?historyFields(history.substring(start)):0;
        if(fields==10){
            p.setProperty("buddyEmotionFeedingHistory",history);
            for(int i=0;i<3;i++)history=history.substring(0,history.lastIndexOf(';'));
        }else p.remove("buddyEmotionFeedingHistory");
        if(fields>=7){
            p.setProperty("buddyEmotionExtendedHistory",history);
            history=history.substring(0,history.lastIndexOf(';'));
        }else p.remove("buddyEmotionExtendedHistory");
        p.setProperty("buddyEmotionHistory",fields==0?"":history);
    }

    // Mirror native parse_history. A malformed continuation must not discard
    // the previous retry time or create extra attempts.
    static int historyFields(String h){
        if(h==null||h.length()>256||!h.matches("[0-9;]+"))return 0;
        String[] f=h.split(";",-1);
        if(f.length!=6&&f.length!=7&&f.length!=10)return 0;
        try{
            for(int i=0;i<f.length;i++){
                long n=Long.parseUnsignedLong(f[i]);
                if(n==0&&(i==0||(i==3&&f.length==10)))return 0;
                if((i==7&&(n<1||n>2))||(i==8&&(n<1||n>999))||(i==9&&(n<0||n>16)))return 0;
            }
            return f.length;
        }catch(NumberFormatException ignored){return 0;}
    }

    /** Formats a short countdown like "4m 26s" or "26s"; empty for a nonpositive delay. */
    static String formatDelay(int seconds){
        if(seconds<=0)return "";
        int m=seconds/60,s=seconds%60;
        return m>0?m+"m "+s+"s":s+"s";
    }

    public static boolean validBerries(String value){
        if(value==null||value.length()>19)return false;
        if(value.isEmpty())return true;
        java.util.HashSet<String> seen=new java.util.HashSet<>();
        for(String id:value.split(",",-1)){
            if(!id.equals("701")&&!id.equals("703")&&!id.equals("705")&&!id.equals("706")&&!id.equals("708"))return false;
            if(!seen.add(id))return false;
        }
        return true;
    }

    private static int number(Properties p,String key,int fallback,int min,int max){
        try{int n=Integer.parseInt(p.getProperty("buddyEmotion"+key,""));return n>=min&&n<=max?n:fallback;}
        catch(NumberFormatException e){return fallback;}
    }
    private static boolean flag(Properties p,String key,boolean fallback){
        String s=p.getProperty("buddyEmotion"+key);return "true".equals(s)?true:"false".equals(s)?false:fallback;
    }
    public synchronized void read(Properties p){
        boolean legacy=!p.containsKey("buddyEmotionEnabled")&&p.containsKey("buddyBerry");
        String old=p.getProperty(legacy?"buddyBerry":"buddyEmotionBerry", "703");
        if(legacy&&old.equals("707"))old="708";
        enabled=flag(p,"Enabled",legacy&&!old.isEmpty()&&!old.equals("0")&&validBerries(old));gifts=flag(p,"Gifts",false);
        battle=flag(p,"Battle",false);
        overlay=flag(p,"Overlay",true);
        String fallback=(legacy||p.containsKey("buddyEmotionBerry"))?(old.equals("0")?"":validBerries(old)?old:"703"):"703,701,705";
        String saved=p.getProperty("buddyEmotionBerries",fallback);
        berries=validBerries(saved)?saved:fallback;reserve=number(p,"Reserve",legacy?0:50,0,1000);
    }
    public synchronized void write(Properties p){
        p.setProperty("buddyEmotionEnabled",String.valueOf(enabled));p.setProperty("buddyEmotionGifts",String.valueOf(gifts));
        p.setProperty("buddyEmotionBattle",String.valueOf(battle));
        p.setProperty("buddyEmotionOverlay",String.valueOf(overlay));
        p.setProperty("buddyEmotionBerries",berries);p.setProperty("buddyEmotionReserve",String.valueOf(reserve));
        p.remove("buddyEmotionBerry");
    }
    public synchronized String config(){
        String[] ids=berries.isEmpty()?new String[0]:berries.split(",");
        StringBuilder wire=new StringBuilder("3;").append(enabled?1:0);
        for(int i=0;i<5;i++)wire.append(';').append(i<ids.length?ids[i]:"0");
        return wire.append(';').append(reserve).append(';').append(gifts?1:0).append(';').append(battle?1:0).toString();
    }
    public synchronized boolean enabled(){return enabled;}
    public synchronized boolean overlay(){return overlay;}
    public synchronized int berry(){return berries.isEmpty()?0:Integer.parseInt(berries.split(",")[0]);}
    public synchronized String berries(){return berries;}
    public synchronized int reserve(){return reserve;}
    public synchronized boolean gifts(){return gifts;}
    public synchronized boolean battle(){return battle;}
    /** Validates a complete prospective snapshot before replacing any state. */
    public synchronized void set(String suffix,String value){
        if(suffix==null||value==null)throw new IllegalArgumentException("Setting key and value are required.");
        Properties p=new Properties();write(p);p.setProperty("buddyEmotion"+suffix,value);
        BuddyEmotionPreferences candidate=new BuddyEmotionPreferences();candidate.read(p);
        Properties normalized=new Properties();candidate.write(normalized);
        if(!value.equals(normalized.getProperty("buddyEmotion"+suffix)))
            throw new IllegalArgumentException("Invalid buddy emotion "+suffix);
        read(p);
    }
}
