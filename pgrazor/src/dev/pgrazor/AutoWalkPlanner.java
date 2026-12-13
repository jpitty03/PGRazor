package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;

/**
 * Deterministic nearest-neighbour route planning over loaded map POIs.
 *
 * Pure coordinate logic with no Android or JSON dependency, so it unit-tests in plain
 * Java and is reusable by {@link AutoWalkDialog}. The dialog converts the game's POI
 * snapshot into plain latitude/longitude pairs and hands them here; this class only ever
 * reads coordinates and never moves the avatar.
 */
public final class AutoWalkPlanner {
    /** Safety ceiling shared with the route engine; the UI maximum is the loaded POI count. */
    public static final int MAX_STOPS = MotionEngine.MAX_ROUTE_STOPS;
    private static final double EARTH_RADIUS_METERS = 6371008.8;
    /** POIs within this many metres of one already kept are treated as the same stop. */
    static final double DEDUPE_METERS = 1.0;

    private AutoWalkPlanner() {}

    /** A plan plus the counts needed to explain honestly how many stops were really loaded. */
    public static final class Plan {
        /** Ordered [lat,lon] waypoints in visit order; length is 0..min(requested, available). */
        public final double[][] route;
        /** Stops the user asked for (already validated to 1..MAX_STOPS). */
        public final int requested;
        /** Unique valid POIs that were actually loaded. */
        public final int available;
        Plan(double[][] route, int requested, int available) {
            this.route = route; this.requested = requested; this.available = available;
        }
        public int selected() { return route.length; }
        public boolean empty() { return route.length == 0; }
        /** True when fewer stops were loaded than the user asked for; the caller must not pretend otherwise. */
        public boolean fewerThanRequested() { return route.length < requested; }
    }

    static boolean valid(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
    }

    /** Independent great-circle distance in metres; only its ordering is relied on. */
    static double meters(double lat1, double lon1, double lat2, double lon2) {
        double a = Math.sin(Math.toRadians(lat2 - lat1) / 2), b = Math.sin(Math.toRadians(lon2 - lon1) / 2);
        double h = a * a + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * b * b;
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.sqrt(Math.min(1, Math.max(0, h))));
    }

    // Eight-metre Cartesian cells fit the Earth's diameter in 21 bits per axis.
    // Unit vectors keep neighbours together across the date line and at the poles.
    private static final double CELL_METERS=8;
    private static int cell(double unit,double offset){
        return (int)Math.floor(((unit+1)*EARTH_RADIUS_METERS+offset)/CELL_METERS);
    }
    private static long key(int x,int y,int z){return ((long)x<<42)|((long)y<<21)|z;}

    /** Finite, in-range, de-duplicated POIs in first-seen order; deterministic for identical input. */
    public static double[][] filter(double[][] points) {
        List<double[]> kept = new ArrayList<>();
        HashMap<Long,List<double[]>> cells=new HashMap<>();
        if(points==null)return new double[0][];
        candidates:for(double[] p:points){
            if(p==null||p.length<2||!valid(p[0],p[1]))continue;
            double lat=p[0],lon=p[1];
            double[] v=MotionEngine.unit(lat,lon);
            // Include a margin for coordinates on a cell boundary. The exact test still decides.
            double range=2*DEDUPE_METERS;
            int xmax=cell(v[0],range),ymax=cell(v[1],range),zmax=cell(v[2],range);
            for(int x=Math.max(0,cell(v[0],-range));x<=xmax;x++)
                for(int y=Math.max(0,cell(v[1],-range));y<=ymax;y++)
                    for(int z=Math.max(0,cell(v[2],-range));z<=zmax;z++){
                        List<double[]> bucket=cells.get(key(x,y,z));
                        if(bucket!=null)for(double[] k:bucket)
                            if(meters(k[0],k[1],lat,lon)<=DEDUPE_METERS)continue candidates;
                    }
            double[] copy={lat,lon};
            kept.add(copy);
            long id=key(cell(v[0],0),cell(v[1],0),cell(v[2],0));
            cells.computeIfAbsent(id,ignored->new ArrayList<>(1)).add(copy);
        }
        return kept.toArray(new double[kept.size()][]);
    }

    /** Convenience overload for callers holding a list of pairs. */
    public static Plan plan(double originLat, double originLon, List<double[]> points, int count) {
        return plan(originLat, originLon, points == null ? null : points.toArray(new double[points.size()][]), count);
    }

    /**
     * Build a nearest-neighbour route of up to {@code count} unique POIs, starting from the avatar.
     * Ties break on first-seen (filtered) order, so identical inputs always yield the same route.
     * The route is never padded to {@code count}: it holds only POIs that were actually loaded.
     */
    public static Plan plan(double originLat, double originLon, double[][] points, int count) {
        if (!valid(originLat, originLon)) throw new IllegalArgumentException("Avatar position is not a valid coordinate.");
        if (count < 1 || count > MAX_STOPS) throw new IllegalArgumentException("Choose between 1 and " + MAX_STOPS + " stops.");
        double[][] pool = filter(points);
        int target = Math.min(count, pool.length);
        return new Plan(nearestOrder(originLat,originLon,pool,target),count,pool.length);
    }

    static final int MAX_MINUTES=24*60;

    /** The last slot is always the actual starting point. Only the nearby caller supplies a filtered pool. */
    static double[][] roundTrip(double lat,double lon,double[][] pool,int minutes,double speed){
        if(!Double.isFinite(speed)||speed<=0)throw new IllegalArgumentException("Choose a walking speed above zero.");
        if(minutes<1||minutes>MAX_MINUTES)throw new IllegalArgumentException("Enter 1–"+MAX_MINUTES+" minutes.");
        double budget=speed*1000*minutes/60;
        double[][] stops=nearestOrder(lat,lon,pool,Math.min(MAX_STOPS-1,pool.length),budget);
        if(stops.length==0)throw new IllegalArgumentException("No nearby stop fits the round trip. Try more minutes.");
        double[][] result=java.util.Arrays.copyOf(stops,stops.length+1);
        result[stops.length]=new double[]{lat,lon};
        return result;
    }

    /** Already validated stops. GPX revisits must survive, so only the POI caller filters first. */
    static double[][] nearestOrder(double originLat,double originLon,double[][] pool,int target) {
        return nearestOrder(originLat,originLon,pool,target,Double.POSITIVE_INFINITY);
    }
    private static double[][] nearestOrder(double originLat,double originLon,double[][] pool,int target,double budget) {
        if (!valid(originLat,originLon)) throw new IllegalArgumentException("Check your current location.");
        double[][] unit=new double[pool.length][];
        for(int i=0;i<pool.length;i++)unit[i]=MotionEngine.unit(pool[i][0],pool[i][1]);
        double[] here=MotionEngine.unit(originLat,originLon);
        double[][] route = new double[target][];
        boolean[] used = new boolean[pool.length];
        double[] home=Double.isFinite(budget)?new double[pool.length]:null;
        if(home!=null)for(int i=0;i<pool.length;i++){
            home[i]=meters(originLat,originLon,pool[i][0],pool[i][1]);
            used[i]=home[i]<=DEDUPE_METERS||2*home[i]>budget;
        }
        double lastLat=originLat,lastLon=originLon;
        for (int step = 0; step < target; step++) {
            double leg=0;
            int best = -1;
            double bestDist = Double.POSITIVE_INFINITY;
            for (int i = 0; i < pool.length; i++) {
                if (used[i]) continue;
                // Squared chord distance has the same ordering as arc length on a sphere.
                double[] point=unit[i];
                double x=point[0]-here[0],y=point[1]-here[1],z=point[2]-here[2];
                double d=x*x+y*y+z*z;
                if(d>=bestDist)continue;
                if(home!=null){
                    double candidate=meters(lastLat,lastLon,pool[i][0],pool[i][1]);
                    // A longer path to this point cannot make the return affordable later.
                    if(candidate+home[i]>budget){used[i]=true;continue;}
                    leg=candidate;
                }
                bestDist=d;best=i;
            }
            if(best<0)return java.util.Arrays.copyOf(route,step);
            budget-=leg;
            lastLat=pool[best][0];lastLon=pool[best][1];
            used[best] = true;
            route[step] = new double[]{pool[best][0], pool[best][1]};
            here=unit[best];
        }
        return route;
    }
}
