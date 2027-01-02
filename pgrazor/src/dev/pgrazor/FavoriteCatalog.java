package dev.pgrazor;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class FavoriteCatalog {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");

    static final class Row {
        final SavedPlaces.Entry place;
        final String coordinates, search, local, name;
        final double km;
        Row(SavedPlaces.Entry place, double lat, double lon, long now, boolean hours24) {
            this.place = place;
            coordinates = CoordinateClipboard.text(place.latitude, place.longitude);
            name = fold(place.name);
            search = fold(place.name + " " + place.folder + " " + coordinates);
            km = CooldownState.valid(lat, lon) ? CooldownState.distance(lat, lon, place.latitude, place.longitude) : Double.NaN;
            local = LocalTimeClock.dateTime(place.latitude, place.longitude, now, hours24);
        }
        String distance() {
            if (!Double.isFinite(km)) return "";
            if (km < 1) return Math.round(km * 1000) + " m";
            return String.format(Locale.US, km < 10 ? "%.1f km" : "%,.0f km", km);
        }
    }

    final List<Row> rows = new ArrayList<>();
    final boolean damaged;

    FavoriteCatalog(SavedPlaces.Snapshot saved, double lat, double lon, long now, boolean hours24) {
        damaged = saved.damaged;
        for (SavedPlaces.Entry place : saved.entries) rows.add(new Row(place, lat, lon, now, hours24));
    }

    static String fold(String text) {
        return MARKS.matcher(Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)).replaceAll("");
    }

    List<Row> find(String query, boolean nearest) {
        String key = fold(query).trim();
        String[] terms = key.split("[,\\s]+");
        List<Row> result = new ArrayList<>();
        outer: for (Row row : rows) {
            for (String term : terms) if (!row.search.contains(term)) continue outer;
            result.add(row);
        }
        if (nearest) result.sort((a, b) -> {
            int exact = Boolean.compare(b.name.equals(key), a.name.equals(key));
            return exact != 0 ? exact : Double.compare(a.km, b.km);
        });
        return result;
    }
}
