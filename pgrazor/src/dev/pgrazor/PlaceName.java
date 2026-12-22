package dev.pgrazor;

import java.util.Locale;

/** City, country and flag of one place. Plain Java, no Android dependencies; {@link Places} looks them up. */
final class PlaceName {
    /** The flag shown when the country is unknown. */
    static final String NO_FLAG = "??";
    final String city, country, flag;

    PlaceName(String city, String area, String region, String country, String code) {
        // Small places often have no city, only a county or a state.
        String name = clean(city);
        if (name.isEmpty()) name = clean(area);
        if (name.isEmpty()) name = clean(region);
        this.city = name; this.country = clean(country); this.flag = flag(code);
    }

    boolean known() { return !city.isEmpty() || !country.isEmpty(); }

    /** "🇫🇷 Paris, France"; a city state shows its name once. Empty when nothing is known. */
    String label() {
        if (!known()) return "";
        String text = city.isEmpty() ? country : country.isEmpty() || city.equalsIgnoreCase(country) ? city : city + ", " + country;
        return flag.equals(NO_FLAG) ? text : flag + " " + text;
    }

    /** The flag emoji of a two-letter country code. */
    static String flag(String code) {
        if (code == null || !code.matches("[A-Z]{2}")) return NO_FLAG;
        return new String(Character.toChars(0x1f1e6 + code.charAt(0) - 'A')) + new String(Character.toChars(0x1f1e6 + code.charAt(1) - 'A'));
    }

    /** Places about 1 km apart share one lookup. */
    static String key(double lat, double lon) { return String.format(Locale.US, "%.2f,%.2f", lat, lon); }

    private static String clean(String s) { return s == null ? "" : s.trim(); }
}
