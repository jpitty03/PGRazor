package dev.pgrazor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The names this feature gave and the names before them, so they can be put back. No Android framework calls. */
final class RenameLog {
    static final int MAX = 20000;
    /** Pokémon id to {first name, name we gave, species}. */
    private final Map<String, String[]> rows = new LinkedHashMap<>();

    static RenameLog read(String text) throws JSONException {
        RenameLog log = new RenameLog();
        JSONArray all = new JSONObject(text).getJSONArray("renamed");
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            log.rows.put(o.getString("id"), new String[]{o.getString("from"), o.getString("to"), o.getString("species")});
        }
        return log;
    }
    String text() throws JSONException {
        JSONArray all = new JSONArray();
        for (Map.Entry<String, String[]> e : rows.entrySet())
            all.put(new JSONObject().put("id", e.getKey()).put("from", e.getValue()[0]).put("to", e.getValue()[1]).put("species", e.getValue()[2]));
        return new JSONObject().put("version", 1).put("renamed", all).toString();
    }

    /** Records one confirmed rename. A second rename keeps the first name; a return to it drops the row. */
    void add(RenamePlan.Item item) {
        String[] old = rows.remove(item.id);
        String first = old != null && old[1].equals(item.from) ? old[0] : item.from;
        if (first.equals(item.to)) return;
        rows.put(item.id, new String[]{first, item.to, item.species});
        if (rows.size() > MAX) rows.remove(rows.keySet().iterator().next());
    }
    /** A rename without a clear answer. Undo leaves it alone if the Pokémon does not have the new name. */
    void maybe(RenamePlan.Item item) { if (!rows.containsKey(item.id)) add(item); }
    int size() { return rows.size(); }
    /** Pokémon id to the name we gave. */
    Map<String, String> names() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String[]> e : rows.entrySet()) out.put(e.getKey(), e.getValue()[1]);
        return out;
    }
    /** Puts every first name back. */
    List<RenamePlan.Item> undo() {
        List<RenamePlan.Item> out = new ArrayList<>();
        for (Map.Entry<String, String[]> e : rows.entrySet()) out.add(new RenamePlan.Item(e.getKey(), e.getValue()[1], e.getValue()[0], e.getValue()[2]));
        return out;
    }
    /** Forgets a Pokémon that no longer has the name we gave (renamed by hand, or gone). */
    void forget(String id) { rows.remove(id); }
}
