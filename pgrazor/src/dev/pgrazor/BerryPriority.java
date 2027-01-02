package dev.pgrazor;

import java.util.function.IntPredicate;

/** Ordered, unique berry choices; no inventory data is persisted in the policy. */
public final class BerryPriority {
    private BerryPriority() {}
    /**
     * Encounter (catch screen) berries. Silver Pinap is 708; 707 (Golden Nanab) was once saved under the
     * Silver Pinap label, so it is still accepted and {@link #migrate} turns it into 708 on load.
     */
    public static boolean validId(int id) { return id==701||id==703||id==705||id==706||id==707||id==708; }
    /** A saved encounter list with the old Silver Pinap id (707) rewritten to 708, duplicates dropped. */
    public static String migrate(String value) {
        if(value==null||value.isEmpty())return value;
        StringBuilder out=new StringBuilder();java.util.Set<String> seen=new java.util.HashSet<>();
        for(String part:value.split(",",-1)){
            String id=part.equals("707")?"708":part;
            if(!seen.add(id))continue;
            if(out.length()>0)out.append(',');out.append(id);
        }
        return out.toString();
    }
    /** Berries supported by Autopilot and Shiny Sniper. */
    public static boolean validVgpId(int id) { return id==701||id==703||id==705||id==706||id==708; }
    // Shiny Sniper reserves an empty list for its default Golden Razz / Razz order.
    static final String SNIPER_NONE = "none";
    static final int NONE_OPTION = -1;

    static String sniperOrDefault(String value) {
        return SNIPER_NONE.equals(value) ? SNIPER_NONE : standardOrEmpty(value);
    }
    static String selectSniper(String current, int id) {
        if (id == NONE_OPTION) return SNIPER_NONE;
        return select(SNIPER_NONE.equals(current) ? "" : current, id, BerryPriority::validVgpId);
    }

    /** Missing or malformed local preferences use the feature's empty-list default. */
    static String standardOrEmpty(String value) {
        try { parse(value, BerryPriority::validVgpId); return value; }
        catch (IllegalArgumentException invalid) { return ""; }
    }
    public static int[] parse(String value) { return parse(value,BerryPriority::validId); }
    public static String select(String current,int id) { return select(current,id,BerryPriority::validId); }
    public static int[] parse(String value,IntPredicate valid) {
        if(value==null||value.length()>11)throw new IllegalArgumentException("Invalid berry priorities");
        if(value.isEmpty())return new int[0];
        String[] parts=value.split(",",-1);
        if(parts.length>3)throw new IllegalArgumentException("Too many berry priorities");
        int[] ids=new int[parts.length];
        for(int i=0;i<parts.length;i++){
            if(!parts[i].matches("[0-9]{3}"))throw new IllegalArgumentException("Invalid berry");
            ids[i]=Integer.parseInt(parts[i]);
            if(!valid.test(ids[i]))throw new IllegalArgumentException("Invalid berry");
            for(int j=0;j<i;j++)if(ids[j]==ids[i])throw new IllegalArgumentException("Duplicate berry");
        }
        return ids;
    }
    public static String select(String current,int id,IntPredicate valid) {
        if(id==0)return "";
        if(!valid.test(id))throw new IllegalArgumentException("Invalid berry");
        int[] ids=parse(current,valid);
        if(ids.length==3)return String.valueOf(id);
        for(int chosen:ids)if(chosen==id)return current;
        return current.isEmpty()?String.valueOf(id):current+","+id;
    }
}
