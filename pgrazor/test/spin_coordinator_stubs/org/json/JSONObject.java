package org.json; public class JSONObject {
 public JSONObject put(String k,Object v){return this;} public int optInt(String k){return 0;} public int optInt(String k,int d){return d;}
 public long optLong(String k){return 0;} public String optString(String k){return "";} public boolean optBoolean(String k){return false;}
 public int getInt(String k){return 0;} public String getString(String k){return "";} public boolean getBoolean(String k){return false;}
 public JSONArray getJSONArray(String k){return new JSONArray(null);} public boolean has(String k){return false;}
}
