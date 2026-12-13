package dev.pgrazor;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Stop numbers always refer to the saved tour, including after filtering or sorting by distance. */
final class TourStops {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    enum Filter {
        ALL("All stops"), LEFT("Pending or missed"), PENDING("Pending"), MISSED("Missed"),
        STAMPED("Stamped"), SPUN("Spun only");
        final String label;
        Filter(String label) { this.label = label; }
        boolean includes(char state) {
            switch (this) {
                case LEFT: return state == StampRallyData.PENDING || state == StampRallyData.MISSED;
                case PENDING: return state == StampRallyData.PENDING;
                case MISSED: return state == StampRallyData.MISSED;
                case STAMPED: return state == StampRallyData.STAMPED || state == StampRallyData.ALREADY;
                case SPUN: return state == StampRallyData.SPUN;
                default: return true;
            }
        }
    }

    static String status(char state) {
        switch (state) {
            case StampRallyData.MISSED: return "Missed";
            case StampRallyData.STAMPED: return "Stamped";
            case StampRallyData.ALREADY: return "Already stamped";
            case StampRallyData.SPUN: return "Spun only";
            default: return "Pending";
        }
    }

    private static String fold(String s) {
        return MARKS.matcher(Normalizer.normalize(s.trim(),Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
    }

    final StampRallyData tour;
    private final String[] names, search;
    private final double[] distances;
    private final List<Integer> byDistance = new ArrayList<>();

    TourStops(StampRallyData tour) {
        this.tour = tour;
        names = tour.labels();
        search = new String[names.length];
        distances = new double[names.length];
        for (int i = 0; i < names.length; i++) {
            if (names[i] == null || names[i].isEmpty()) names[i] = "Stop " + (i+1);
            search[i] = fold(names[i]);
            byDistance.add(i);
        }
    }

    TourStops(TourStops previous) {
        tour = previous.tour;
        names = previous.names;
        search = previous.search;
        distances = new double[names.length];
        byDistance.addAll(previous.byDistance);
    }

    String name(int i) { return names[i]; }
    double distance(int i) { return distances[i]; }

    void locate(double lat,double lon) {
        boolean valid = Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
        for (int i = 0; i < distances.length; i++)
            distances[i] = valid ? StampRallyData.distanceM(lat,lon,tour.latitude(i),tour.longitude(i)) : Double.NaN;
        byDistance.sort((a,b) -> {
            int order = Double.compare(distances[a],distances[b]);
            return order == 0 ? Integer.compare(a,b) : order;
        });
    }

    List<Integer> match(String states,Filter filter,String query,boolean nearest) {
        String q = fold(query);
        List<Integer> result = new ArrayList<>();
        for (int k = 0; k < names.length; k++) {
            int i = nearest ? byDistance.get(k) : k;
            if (!filter.includes(states.charAt(i))) continue;
            if (q.startsWith("#") ? q.equals("#" + (i+1)) : search[i].contains(q)) result.add(i);
        }
        return result;
    }

    GpxRoute route(List<Integer> shown) {
        if (shown.isEmpty()) throw new IllegalArgumentException("No matching stops.");
        List<Integer> order = new ArrayList<>(shown);
        java.util.Collections.sort(order);
        double[][] points = new double[order.size()][];
        String[] labels = new String[order.size()];
        for (int k = 0; k < order.size(); k++) {
            int i = order.get(k);
            points[k] = new double[]{tour.latitude(i),tour.longitude(i)};
            labels[k] = names[i];
        }
        return new GpxRoute(tour.name(),points,labels);
    }

    static String key(double lat,double lon) { return (lat == 0 ? 0 : lat) + "," + (lon == 0 ? 0 : lon); }

    /** Merge the segments of one imported tour, retaining the first available label at an exact repeat. */
    static GpxRoute combine(String name,List<GpxRoute> routes) throws IOException {
        Map<String,Integer> seen = new LinkedHashMap<>();
        List<double[]> points = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (GpxRoute route : routes) {
            double[][] part = route.points();
            for (int i = 0; i < part.length; i++) {
                String key = key(part[i][0],part[i][1]);
                Integer index = seen.get(key);
                if (index != null) {
                    if (labels.get(index).isEmpty()) labels.set(index,route.pointName(i));
                    continue;
                }
                if (points.size() == GpxCodec.MAX_POINTS)
                    throw new IOException("More than " + GpxCodec.MAX_POINTS + " unique stops. Split this GPX into smaller tours.");
                seen.put(key,points.size());
                points.add(part[i]); labels.add(route.pointName(i));
            }
        }
        if (points.isEmpty()) throw new IOException("No locations were found in that GPX file.");
        return new GpxRoute(name,points.toArray(new double[0][]),labels.toArray(new String[0]));
    }
}
