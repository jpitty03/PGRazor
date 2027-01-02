package dev.pgrazor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class MapQuery {
    private static final String NUMBER = "([+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+))";
    private static final String PAIR = NUMBER + "\\s*,\\s*" + NUMBER;
    private static final Pattern PARAMETER = Pattern.compile("[?&](?:q|query|destination)=" + PAIR + "(?=$|[&#(])", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOCATION = Pattern.compile("[?&]ll=" + PAIR + "(?=$|[&#(])", Pattern.CASE_INSENSITIVE);
    private static final Pattern MARKER = Pattern.compile("!3d" + NUMBER + "!4d" + NUMBER + "(?=$|[!&#])");
    private static final Pattern PLACE = Pattern.compile("/maps/place/" + PAIR + "(?=$|[/?#])", Pattern.CASE_INSENSITIVE);
    private static final Pattern GEO_QUERY = Pattern.compile("[?&]q=", Pattern.CASE_INSENSITIVE);
    private static final Pattern CENTER = Pattern.compile("(?:@|^geo:)" + PAIR + "(?=$|[,;?&#])", Pattern.CASE_INSENSITIVE);
    private static final Pattern OSM_LAT = Pattern.compile("[?&]mlat=" + NUMBER + "(?=$|[&#])");
    private static final Pattern OSM_LON = Pattern.compile("[?&]mlon=" + NUMBER + "(?=$|[&#])");
    private static final Pattern OSM = Pattern.compile("#map=[0-9.]+/" + NUMBER + "/" + NUMBER + "(?=$|[&#])");
    private static final Pattern NUMERIC = Pattern.compile("[+0-9.,;\\s-]+");

    private MapQuery() {}

    static double[] point(String raw) {
        String text = raw.trim().replace('\u2212', '-');
        if (text.isEmpty()) return null;
        if (text.matches("[0-9]+\\s+[0-9]+")) return CoordinateInput.find(text);
        if (NUMERIC.matcher(text).matches() && (text.contains(",") || text.contains(";") || text.matches(".*\\s.*")))
            return CoordinateInput.parse(text.replace(';', ','));
        if (!text.regionMatches(true, 0, "geo:", 0, 4) && !text.contains("://")) return null;
        String link = text.replaceAll("(?i)%2c", ",").replaceAll("(?i)%20", " ").replaceAll("(?i)%2b", "+").replace("%28", "(").replace("%29", ")").replace(",+", ",");
        String query = link.split("#", 2)[0];
        Matcher lat = OSM_LAT.matcher(query), lon = OSM_LON.matcher(query);
        if (lat.find() && lon.find()) return CoordinateInput.parse(lat.group(1) + "," + lon.group(1));
        for (Pattern pattern : new Pattern[]{MARKER, PARAMETER, PLACE, LOCATION, OSM, CENTER}) {
            if (pattern == CENTER && link.regionMatches(true, 0, "geo:", 0, 4) && GEO_QUERY.matcher(link).find()) break;
            Matcher match = pattern.matcher(link);
            if (match.find()) return CoordinateInput.parse(match.group(1) + "," + match.group(2));
        }
        throw new IllegalArgumentException("This link has no readable coordinates. Paste latitude and longitude instead.");
    }
}
