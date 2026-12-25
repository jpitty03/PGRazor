package android.content;

public final class SharedPreferences {
    private final java.util.Map<String,Object> data = new java.util.HashMap<>();
    public boolean getBoolean(String k,boolean d){return (Boolean)data.getOrDefault(k,d);}
    public int getInt(String k,int d){return (Integer)data.getOrDefault(k,d);}
    public long getLong(String k,long d){return (Long)data.getOrDefault(k,d);}
    public String getString(String k,String d){return (String)data.getOrDefault(k,d);}
    public SharedPreferences edit(){return this;}
    public SharedPreferences putBoolean(String k,boolean v){data.put(k,v);return this;}
    public SharedPreferences putInt(String k,int v){data.put(k,v);return this;}
    public SharedPreferences putLong(String k,long v){data.put(k,v);return this;}
    public SharedPreferences putString(String k,String v){data.put(k,v);return this;}
    public boolean commit(){return true;}
}
