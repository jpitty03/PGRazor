package dev.pgrazor;

import java.net.URI;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Only the subscriber Hundo Monitor supplies numeric encounter IDs. Map markers stay in the map. */
final class IPlateauData {
    static final String NAME = "iPlateau";
    static final String SITE = "https://www.iplateau.ca";
    static final String HUNDOS = SITE + "/api/hundos";
    static final int MAX_CHARS = 4 * 1024 * 1024;
    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,19}");
    private static final Pattern MAP_PATH = Pattern.compile("/id/pokemon/([1-9][0-9]{0,19})(?:/[0-9]{1,2})?/?");
    private static final Pattern PAIR = Pattern.compile("-?[0-9]{1,3}(?:\\.[0-9]+)?,-?[0-9]{1,3}(?:\\.[0-9]+)?");

    static final class Spawn {
        final String id, name;
        final int dex;
        final long expires;
        final double lat, lon;
        Spawn(String id, String name, int dex, long expires, double lat, double lon) {
            this.id = id; this.name = name; this.dex = dex; this.expires = expires; this.lat = lat; this.lon = lon;
        }
    }

    final List<Spawn> rows = new ArrayList<>();
    final boolean stale, limited;
    final long refreshMs;

    IPlateauData(String text, long now) throws JSONException {
        if (text == null || text.length() > MAX_CHARS) throw new JSONException("Invalid iPlateau response");
        JSONObject root = new JSONObject(text);
        JSONArray list = root.getJSONArray("pokemon");
        if (list.length() > 10000) throw new JSONException("Too many iPlateau entries");
        refreshMs = 1000L * Math.max(30, root.optInt("refreshSeconds", 30));
        stale = root.optBoolean("stale");
        limited = root.optBoolean("limited");
        if (stale) return;
        HashSet<String> seen = new HashSet<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            // A numeric JSON literal can already have lost precision by the time it reaches Java.
            if (o == null || !(o.opt("id") instanceof String)) continue;
            String id = o.optString("id");
            if (!validId(id)) continue;
            double species = o.optDouble("pokemonId"), seconds = o.optDouble("expiresAt");
            double lat = o.optDouble("lat"), lon = o.optDouble("lon");
            if (!(species >= 1 && species <= 2000 && species == (int) species)
                    || !(seconds > now / 1000.0 && seconds < 10000000000L && seconds == (long) seconds)
                    || !CooldownState.valid(lat, lon) || (lat == 0 && lon == 0) || !seen.add(id)) continue;
            String name = o.optString("name", "");
            if (name.isEmpty() || name.length() > 80) name = "#" + (int) species;
            rows.add(new Spawn(id, name, (int) species, (long) seconds * 1000L, lat, lon));
        }
    }

    private static boolean validId(String id) {
        if (!ID.matcher(id).matches()) return false;
        try { Long.parseUnsignedLong(id); return true; }
        catch (NumberFormatException invalid) { return false; }
    }

    // Only intercept a Pokémon pin opened from the monitor. The site's own map links
    // and the monitor's general "Open map" button still belong to iPlateau.
    static String monitorPin(URI from, URI to) {
        if (from == null || !site(from) || !site(to)
                || !("/list".equals(from.getRawPath()) || "/list/".equals(from.getRawPath()))) return null;
        Matcher pin = MAP_PATH.matcher(to.getRawPath());
        return pin.matches() && validId(pin.group(1)) ? pin.group(1) : null;
    }

    Spawn find(String id, long now) {
        for (Spawn row : rows) if (row.id.equals(id) && row.expires > now) return row;
        return null;
    }

    static boolean site(URI u) {
        return secure(u) && "www.iplateau.ca".equalsIgnoreCase(u.getHost());
    }

    static boolean secure(URI u) {
        return "https".equalsIgnoreCase(u.getScheme()) && u.getHost() != null
            && u.getRawUserInfo() == null && (u.getPort() == -1 || u.getPort() == 443);
    }

    /** The map's Google Maps pin and the monitor's Directions link. Never follow a redirect for coordinates. */
    static double[] destination(URI u) {
        if (!secure(u)) return null;
        String pair = null, path = u.getPath();
        if ("maps.google.com".equalsIgnoreCase(u.getHost()) && path.startsWith("/maps/place/")) {
            pair = path.substring("/maps/place/".length());
        } else if ("www.google.com".equalsIgnoreCase(u.getHost()) && "/maps/dir/".equals(path) && u.getRawQuery() != null) {
            for (String part : u.getRawQuery().split("&")) {
                if (part.startsWith("destination=")) {
                    if (pair != null) return null;
                    try { pair = URLDecoder.decode(part.substring(12), "UTF-8"); }
                    catch (Exception invalid) { return null; }
                }
            }
        }
        if (pair == null || !PAIR.matcher(pair).matches()) return null;
        String[] parts = pair.split(",");
        double lat = Double.parseDouble(parts[0]), lon = Double.parseDouble(parts[1]);
        return CooldownState.valid(lat, lon) ? new double[]{lat, lon} : null;
    }
}
