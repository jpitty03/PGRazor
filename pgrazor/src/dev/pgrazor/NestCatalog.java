package dev.pgrazor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The build and Android use the same report format. Only the asset loader assigns release provenance. */
final class NestCatalog {
    static final String HEADER = "dex,lat,lon,reported_utc,expires_utc,place,source";
    static final int MAX_BYTES = 512 * 1024, MAX_ROWS = 2000;
    private static final Pattern DECIMAL = Pattern.compile("-?[0-9]{1,3}(?:\\.[0-9]{1,8})?");
    private static final Pattern DEX = Pattern.compile("[1-9][0-9]{0,3}");
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm[:ss]'Z'", Locale.US)
        .withResolverStyle(ResolverStyle.STRICT);

    static final class Report {
        final int dex;
        final double lat, lon;
        final long reported, expires;
        final String place, source, key;
        final boolean bundled;

        private Report(List<String> fields, boolean bundled) throws IOException {
            if (fields.size() != 7) throw new IOException("Expected seven columns. Quote names containing commas.");
            if (!DEX.matcher(fields.get(0)).matches()) throw new IOException("Use a numeric Pokédex number.");
            dex = Integer.parseInt(fields.get(0));
            if (dex > 1025) throw new IOException("Unknown Pokédex number.");
            lat = coordinate(fields.get(1), 90, "latitude");
            lon = coordinate(fields.get(2), 180, "longitude");
            reported = instant(fields.get(3));
            expires = instant(fields.get(4));
            if (expires <= reported) throw new IOException("Expiry must follow the report time.");
            place = label(fields.get(5), "place");
            source = label(fields.get(6), "source");
            this.bundled = bundled;
            key = dex + "/" + lat + "/" + lon;
        }

        boolean active(long now) { return reported <= now && now < expires; }
    }

    private static double coordinate(String text, int limit, String name) throws IOException {
        if (!DECIMAL.matcher(text).matches()) throw new IOException("Invalid " + name + ". Use up to eight decimal places.");
        double value = Double.parseDouble(text);
        if (Math.abs(value) > limit) throw new IOException("Out of range " + name + ".");
        return value == 0 ? 0 : value;
    }

    private static long instant(String text) throws IOException {
        try { return LocalDateTime.parse(text, UTC).toInstant(ZoneOffset.UTC).toEpochMilli(); }
        catch (DateTimeException | ArithmeticException bad) { throw new IOException("Use UTC times like YYYY-MM-DDTHH:mmZ."); }
    }

    private static String label(String text, String field) throws IOException {
        if (text.isEmpty() || text.length() > 120 || "=+-@".indexOf(text.charAt(0)) >= 0)
            throw new IOException("Invalid " + field + ". Use a name up to 120 characters.");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029)
                throw new IOException("Invalid character in " + field + ".");
        }
        return text;
    }

    static List<Report> read(InputStream in, boolean bundled) throws IOException {
        if (in == null) throw new IOException("Couldn’t open the list.");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (out.size() + n > MAX_BYTES) throw new IOException("The file exceeds 512 KB.");
            out.write(buffer,0,n);
        }
        try {
            return parse(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString(), bundled);
        } catch (CharacterCodingException bad) { throw new IOException("Save the CSV as UTF-8."); }
    }

    static List<Report> parse(String text, boolean bundled) throws IOException {
        if (text.length() > MAX_BYTES || text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new IOException("The list exceeds 512 KB.");
        if (text.startsWith("\ufeff")) text = text.substring(1);
        List<Report> rows = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        boolean first = true;
        int line = 0;
        for (String raw : text.split("\n")) {
            line++;
            String s = raw.trim();
            if (s.isEmpty()) continue;
            if (first) {
                first = false;
                if (s.equals(HEADER)) continue;
                if (bundled) throw new IOException("Expected the nest CSV header.");
            }
            try {
                if (s.length() > 1024) throw new IOException("Line too long.");
                if (rows.size() >= MAX_ROWS) throw new IOException("At most " + MAX_ROWS + " reports per list.");
                Report r = new Report(columns(s), bundled);
                if (!ids.add(r.key)) throw new IOException("Duplicate species and coordinates.");
                rows.add(r);
            } catch (IOException bad) { throw new IOException("Line " + line + " · " + bad.getMessage()); }
        }
        if (first || (!bundled && rows.isEmpty())) throw new IOException("No nest reports found.");
        return Collections.unmodifiableList(rows);
    }

    private static List<String> columns(String line) throws IOException {
        List<String> fields = new ArrayList<>(7);
        int i = 0;
        while (i <= line.length()) {
            if (fields.size() >= 7) throw new IOException("Too many columns. Quote names containing commas.");
            while (i < line.length() && line.charAt(i) == ' ') i++;
            StringBuilder value = new StringBuilder();
            if (i < line.length() && line.charAt(i) == '"') {
                i++;
                boolean closed = false;
                while (i < line.length()) {
                    char c = line.charAt(i++);
                    if (c != '"') value.append(c);
                    else if (i < line.length() && line.charAt(i) == '"') { value.append('"'); i++; }
                    else { closed = true; break; }
                }
                while (i < line.length() && line.charAt(i) == ' ') i++;
                if (!closed || (i < line.length() && line.charAt(i) != ',')) throw new IOException("Check the quotation marks.");
            } else {
                while (i < line.length() && line.charAt(i) != ',') {
                    char c = line.charAt(i++);
                    if (c == '"') throw new IOException("Check the quotation marks.");
                    value.append(c);
                }
            }
            fields.add(value.toString().trim());
            i++;
        }
        return fields;
    }

    private static String quoted(String s) { return "\"" + s.replace("\"", "\"\"") + "\""; }
    private static String time(long millis) { return UTC.format(LocalDateTime.ofEpochSecond(millis / 1000, 0, ZoneOffset.UTC)); }
    private static String decimal(double coordinate) { return java.math.BigDecimal.valueOf(coordinate).stripTrailingZeros().toPlainString(); }

    static byte[] encode(List<Report> rows) throws IOException {
        if (rows.size() > MAX_ROWS) throw new IOException("The combined list exceeds " + MAX_ROWS + " reports.");
        StringBuilder csv = new StringBuilder(HEADER).append('\n');
        for (Report r : rows) {
            if (r.bundled) throw new IOException("Cannot save release rows as imports.");
            csv.append(r.dex).append(',').append(decimal(r.lat)).append(',').append(decimal(r.lon)).append(',')
                .append(time(r.reported)).append(',').append(time(r.expires)).append(',')
                .append(quoted(r.place)).append(',').append(quoted(r.source)).append('\n');
        }
        byte[] bytes = csv.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("The combined list exceeds 512 KB.");
        return bytes;
    }

    static List<Report> visible(List<Report> release, List<Report> personal, long now) {
        Map<String,Report> live = new LinkedHashMap<>();
        for (Report r : personal) if (r.active(now)) live.put(r.key,r);
        for (Report r : release) if (r.active(now)) live.put(r.key,r);
        return new ArrayList<>(live.values());
    }

    static final class Import {
        final List<Report> changes = new ArrayList<>();
        final List<Report> merged;
        int inactive, duplicates, updates;

        Import(List<Report> release, List<Report> personal, List<Report> incoming, long now) throws IOException {
            Set<String> reserved = new HashSet<>();
            for (Report r : release) if (r.active(now)) reserved.add(r.key);
            Map<String,Report> next = new LinkedHashMap<>();
            for (Report r : personal) if (r.active(now)) next.put(r.key, r);
            for (Report r : incoming) {
                if (!r.active(now)) { inactive++; continue; }
                Report previous = next.get(r.key);
                if (reserved.contains(r.key) || previous != null && previous.reported >= r.reported) { duplicates++; continue; }
                if (previous != null) updates++;
                next.put(r.key,r);
                changes.add(r);
            }
            merged = Collections.unmodifiableList(new ArrayList<>(next.values()));
            if (merged.size() > MAX_ROWS) throw new IOException("The combined list exceeds " + MAX_ROWS + " reports.");
        }
    }
}
