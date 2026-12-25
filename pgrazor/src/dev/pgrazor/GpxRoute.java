package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/**
 * An immutable, validated walking route: an ordered list of [latitude, longitude] points.
 *
 * <p>This type is plain Java with no Android dependencies so it can be exercised off-device.
 * The constructor validates defensively and copies its input, and {@link #points()} hands back a
 * deep copy, so a {@code GpxRoute} never aliases a caller's array and cannot be mutated after
 * construction. Point order is preserved exactly as supplied.
 */
public final class GpxRoute {
    /** Longest accepted route name, in characters, after trimming. */
    public static final int NAME_LIMIT = 80;

    /** Display name for the route; never null, trimmed, non-empty, free of control characters. */
    public final String name;

    // Each row is a fresh {lat, lon} pair owned solely by this instance.
    private final double[][] points;
    private final String[] labels;
    static final int POINT_NAME_LIMIT = 180;

    public GpxRoute(String name, double[][] points) { this(name,points,null); }

    GpxRoute(String name, double[][] points, String[] labels) {
        if (name == null) throw new IllegalArgumentException("A route needs a name.");
        name = name.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Enter a name for this route.");
        if (name.length() > NAME_LIMIT) throw new IllegalArgumentException("Route names can contain at most " + NAME_LIMIT + " characters.");
        for (int i = 0; i < name.length(); i++)
            if (Character.isISOControl(name.charAt(i))) throw new IllegalArgumentException("Use a name without line breaks or control characters.");
        if (points == null) throw new IllegalArgumentException("A route needs points.");
        if (points.length == 0) throw new IllegalArgumentException("A route needs at least one point.");
        if (points.length > GpxCodec.MAX_POINTS) throw new IllegalArgumentException("Routes can contain at most " + GpxCodec.MAX_POINTS + " points.");
        double[][] copy = new double[points.length][];
        for (int i = 0; i < points.length; i++) {
            double[] point = points[i];
            if (point == null || point.length != 2) throw new IllegalArgumentException("Each point must be a [lat, lon] pair.");
            double lat = point[0], lon = point[1];
            if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
                throw new IllegalArgumentException("Point " + (i + 1) + " is outside the valid coordinate range.");
            copy[i] = new double[]{lat, lon};
        }
        if (labels != null && labels.length != points.length) throw new IllegalArgumentException("Invalid stop names.");
        this.labels = new String[points.length];
        for (int i = 0; i < points.length; i++) this.labels[i] = cleanLabel(labels == null ? null : labels[i]);
        this.name = name;
        this.points = copy;
    }

    static String cleanLabel(String text) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            if (out.length() + Character.charCount(c) > POINT_NAME_LIMIT) break;
            if (!Character.isISOControl(c) && Character.getType(c) != Character.FORMAT
                && Character.getType(c) != Character.SURROGATE && c != 0xfffe && c != 0xffff) out.appendCodePoint(c);
            else out.append(' ');
            i += Character.charCount(c);
        }
        return out.toString().trim();
    }

    boolean hasPointNames() {
        for(String label:labels)if(!label.isEmpty())return true;
        return false;
    }
    String[] pointNames() { return labels.clone(); }
    public String pointName(int i) { return labels[i]; }
    GpxRoute renamed(String value) { return new GpxRoute(value,points,labels); }

    /** Keep a mark attached to its visit even when the same coordinates occur more than once. */
    static final class Stop {
        final double lat,lon;
        final String label;
        Stop(double lat,double lon,String label){this.lat=lat;this.lon=lon;this.label=label;}
    }

    List<Stop> stops() {
        List<Stop> result=new ArrayList<>(size());
        for(int i=0;i<size();i++)result.add(new Stop(points[i][0],points[i][1],labels[i]));
        return result;
    }

    static GpxRoute fromStops(String name,List<Stop> stops) {
        double[][] points=new double[stops.size()][];
        String[] labels=new String[stops.size()];
        for(int i=0;i<points.length;i++){
            Stop stop=stops.get(i);
            points[i]=new double[]{stop.lat,stop.lon};
            labels[i]=stop.label;
        }
        return new GpxRoute(name,points,labels);
    }

    /** Number of points in the route. */
    public int size() { return points.length; }

    /** A deep copy of the ordered [lat, lon] points; mutating the result never affects this route. */
    public double[][] points() {
        double[][] copy = new double[points.length][];
        for (int i = 0; i < points.length; i++) copy[i] = new double[]{points[i][0], points[i][1]};
        return copy;
    }
}
