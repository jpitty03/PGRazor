package dev.pgrazor;

import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.List;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Read only the public first page. No accounts, location query or trainer identities. */
final class PoGoNest {
    private static final String PAGE = "https://pogonest.com/nests/";
    private static final Pattern IMAGE = Pattern.compile("/api/pokemon/scaled/128/([0-9]{1,4})[.]webp");
    private static final Pattern MAP = Pattern.compile("https://pogonest[.]com/map/[?]park=([A-Za-z0-9_-]+)&ll=(-?[0-9.]+),(-?[0-9.]+)");
    private static final long MAX_CYCLE_SECONDS = 14L*24*60*60;

    private static final int LIMIT = 2 * 1024 * 1024;
    private static final Pattern INVALID_NAME = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");
    final long start, end;
    final List<Report> reports;

    static final class Report {
        final int dex;
        final String place;
        final double lat, lon;
        final long at;
        Report(int dex, String place, double lat, double lon, long at) {
            this.dex = dex; this.place = place; this.lat = lat; this.lon = lon; this.at = at;
        }
    }

    private PoGoNest(long start, long end, Map<String,Report> reports) {
        this.start = start; this.end = end;
        this.reports = Collections.unmodifiableList(new ArrayList<>(reports.values()));
    }

    boolean active(long now) { return start <= now && now < end; }

    static PoGoNest download() throws IOException {
        HttpURLConnection c = (HttpURLConnection)new URL(PAGE).openConnection();
        try {
            c.setConnectTimeout(6000); c.setReadTimeout(6000);
            c.setInstanceFollowRedirects(false); c.setUseCaches(false);
            if (c.getResponseCode() != HttpURLConnection.HTTP_OK || c.getContentLength() > LIMIT)
                throw new IOException("PoGO Nest unavailable.");
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) != -1;) {
                    if (bytes.size() + n > LIMIT) throw new IOException("Oversized directory.");
                    bytes.write(buffer, 0, n);
                }
                return convert(new String(bytes.toByteArray(),StandardCharsets.UTF_8),System.currentTimeMillis()/1000);
            }
        } finally { c.disconnect(); }
    }

    static PoGoNest convert(String page,long now) throws IOException {
        String marker = "var FIRST = ";
        int start = page.indexOf(marker), end = page.indexOf('\n',start);
        if (start < 0 || end < 0) throw new IOException("Missing nest directory.");
        String data = page.substring(start+marker.length(),end).trim();
        if (!data.startsWith("{") || !data.endsWith("};")) throw new IOException("Incomplete nest directory.");
        try {
            JSONObject board = new JSONObject(data.substring(0,data.length()-1));
            long migration = board.getLong("mig"), next = board.getLong("next");
            if (migration <= 0 || now < migration || now >= next || next-migration > MAX_CYCLE_SECONDS
                    || board.getInt("page") != 1 || !"new".equals(board.getString("sort")))
                throw new IOException("Invalid migration.");
            JSONArray items = board.getJSONArray("items");
            if (items.length() > 100) throw new IOException("Too many reports.");
            Map<String,Report> reports = new LinkedHashMap<>();
            for (int i=0; i<items.length(); i++) {
                JSONObject row = items.optJSONObject(i);
                if (row == null || row.optInt("old",-1) != 0) continue;
                long at = row.optLong("t",-1);
                Matcher image = IMAGE.matcher(row.optString("img"));
                Matcher map = MAP.matcher(row.optString("map"));
                if (at < migration || at > now || !image.matches() || !map.matches()
                        || !map.group(1).equals(row.optString("park")) || !(row.opt("name") instanceof String)) continue;
                int dex = Integer.parseInt(image.group(1));
                if (dex < 1 || dex > 1025) continue;
                String place = row.getString("name").trim();
                if (place.isEmpty() || place.length() > 120 || INVALID_NAME.matcher(place).find()) continue;
                double lat, lon;
                try {
                    lat = Double.parseDouble(map.group(2));
                    lon = Double.parseDouble(map.group(3));
                } catch (NumberFormatException bad) { continue; }
                if (Math.abs(lat) > 90 || Math.abs(lon) > 180) continue;
                String key = dex + "/" + lat + "/" + lon;
                Report prior = reports.get(key);
                if (prior == null || prior.at < at) reports.put(key,new Report(dex,place,lat,lon,at));
            }
            if (reports.isEmpty() && (items.length() != 0 || board.getInt("live") != 0))
                throw new IOException("Missing active reports.");
            return new PoGoNest(migration,next,reports);
        } catch (JSONException | RuntimeException bad) { throw new IOException("Unreadable PoGO Nest page.",bad); }
    }
}
