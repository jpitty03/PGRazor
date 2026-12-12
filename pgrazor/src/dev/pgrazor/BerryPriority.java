package dev.pgrazor;

import java.util.function.IntPredicate;

/** Ordered, unique berry choices; no inventory data is persisted in the policy. */
public final class BerryPriority {
    private BerryPriority() {}
    /** Encounter (catch screen) berries. */
    public static boolean validId(int id) { return id==701||id==703||id==705||id==706||id==707; }
    /** VGP+ standard berries. */
    public static boolean validVgpId(int id) { return id==701||id==703||id==705||id==706||id==708; }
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
