package org.json;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Boundary shell: parses the flat JSON objects the Showcase controller events use (quoted strings,
 * bare numbers and booleans). Not a general JSON parser and not the subject under test.
 */
public class JSONObject {
    private static final Pattern PAIR =
        Pattern.compile("\"([^\"]*)\"\\s*:\\s*(?:\"([^\"]*)\"|([^,}\\s]+))");
    private final Map<String, String> values = new HashMap<>();

    public JSONObject(String text) throws JSONException {
        if (text == null) throw new JSONException("null text");
        String trimmed = text.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) throw new JSONException("not an object");
        Matcher m = PAIR.matcher(trimmed);
        while (m.find()) values.put(m.group(1), m.group(2) != null ? m.group(2) : m.group(3));
    }

    public boolean has(String key) { return values.containsKey(key); }

    public long getLong(String key) throws JSONException {
        String v = values.get(key);
        if (v == null) throw new JSONException("missing " + key);
        try { return Long.parseLong(v); } catch (NumberFormatException e) { throw new JSONException("long " + key); }
    }

    public long optLong(String key, long fallback) {
        String v = values.get(key);
        if (v == null) return fallback;
        try { return Long.parseLong(v); } catch (NumberFormatException e) { return fallback; }
    }

    public int optInt(String key, int fallback) {
        String v = values.get(key);
        if (v == null) return fallback;
        try { return Integer.parseInt(v); } catch (NumberFormatException e) { return fallback; }
    }

    public double optDouble(String key, double fallback) {
        String v = values.get(key);
        if (v == null) return fallback;
        try { return Double.parseDouble(v); } catch (NumberFormatException e) { return fallback; }
    }

    public boolean optBoolean(String key, boolean fallback) {
        String v = values.get(key);
        return v == null ? fallback : "true".equals(v);
    }

    public String optString(String key, String fallback) {
        String v = values.get(key);
        return v == null ? fallback : v;
    }
}
