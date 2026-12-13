package dev.pgrazor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Coordinate integration independent of Android and of any game. */
public final class MotionEngine {
    /** Imported GPX routes may contain many more points than nearby POI plans. */
    public static final int MAX_ROUTE_STOPS = 5000;
    private static final double EARTH_RADIUS_METERS = 6371008.8;
    private static final double SAME_POINT_RADIANS = 1e-14;
    public volatile double latitude = 37.7749, longitude = -122.4194;
    public volatile double speedKmh = 5.0, bearing;
    public volatile boolean enabled;
    public volatile boolean walking;
    public volatile double targetLatitude, targetLongitude;
    private volatile double east, north;
    private boolean idleEnabled, idleAllowed, idleActive;
    private double idleWait, idlePhase, idleLat, idleLon;
    private double[] idleOrigin, idleEast, idleNorth;
    private static final double IDLE_RADIUS = 10, IDLE_DELAY = 3;
    public synchronized void setIdleWalking(boolean value) {
        if(idleEnabled!=value){idleEnabled=value;resetIdle();}
    }
    public synchronized void setIdleWalkingAllowed(boolean value) {
        if(idleAllowed!=value){idleAllowed=value;resetIdle();}
    }
    public synchronized boolean idleWalkingActive() { return idleActive && idleEligible(); }
    private boolean idleEligible() {
        return idleEnabled && idleAllowed && enabled && speedKmh>0 && !walking && Math.hypot(east,north)==0;
    }
    private void resetIdle() { idleActive=false;idleWait=idlePhase=0;idleOrigin=idleEast=idleNorth=null; }
    private double idleSpeed() { return Math.min(speedKmh,5)/3.6; }
    /** Evaluate every point from a fixed anchor; repeated loops cannot accumulate drift. */
    private void stepIdle(double seconds) {
        if(!idleActive){
            double needed=IDLE_DELAY-idleWait;
            if(seconds<needed){idleWait+=seconds;return;}
            seconds-=needed;idleWait=IDLE_DELAY;idleActive=true;
            idleLat=latitude;idleLon=longitude;idleOrigin=unit(idleLat,idleLon);
            double lat=Math.toRadians(idleLat),lon=Math.toRadians(idleLon);
            idleEast=new double[]{-Math.sin(lon),Math.cos(lon),0};
            idleNorth=new double[]{-Math.sin(lat)*Math.cos(lon),-Math.sin(lat)*Math.sin(lon),Math.cos(lat)};
        }
        if(seconds<=0)return;
        idlePhase=(idlePhase+idleSpeed()*seconds/IDLE_RADIUS)%(2*Math.PI);
        double e=IDLE_RADIUS*Math.sin(idlePhase),n=IDLE_RADIUS*(1-Math.cos(idlePhase));
        double r=Math.hypot(e,n),angle=r/EARTH_RADIUS_METERS;
        if(r<1e-10){latitude=idleLat;longitude=idleLon;}
        else{
            double c=Math.cos(angle),k=Math.sin(angle)/r;
            double x=c*idleOrigin[0]+k*(e*idleEast[0]+n*idleNorth[0]);
            double y=c*idleOrigin[1]+k*(e*idleEast[1]+n*idleNorth[1]);
            double z=c*idleOrigin[2]+k*(e*idleEast[2]+n*idleNorth[2]);
            latitude=Math.toDegrees(Math.atan2(z,Math.hypot(x,y)));
            longitude=Math.toDegrees(Math.atan2(y,x));
        }
        // Tangent heading in the destination's local frame, including polar anchors.
        double lat=Math.toRadians(latitude),lon=Math.toRadians(longitude);
        double[] tangent=new double[3];
        for(int i=0;i<3;i++)tangent[i]=Math.cos(idlePhase)*idleEast[i]+Math.sin(idlePhase)*idleNorth[i];
        double te=-Math.sin(lon)*tangent[0]+Math.cos(lon)*tangent[1];
        double tn=-Math.sin(lat)*Math.cos(lon)*tangent[0]-Math.sin(lat)*Math.sin(lon)*tangent[1]+Math.cos(lat)*tangent[2];
        bearing=(Math.toDegrees(Math.atan2(te,tn))+360)%360;
    }

    private double[][] route = new double[0][];
    private double[] remainingLegMeters = new double[0];
    private int visitedStops;
    /** When set, the chosen route repeats from its first stop after the last; cleared by any cancellation. */
    private boolean looping;
    private boolean plannedRoute,userRoute;
    private int routeFirst,routeTotal;
    private String routeName="";
    private String[] routeLabels;
    private double closingMeters;
    private long lap;
    private WalkBookmark bookmark;
    private List<Detour> detours=Collections.emptyList();
    private boolean finishLap;
    private long legRevision;
    private double viaMeters;

    /** One-time visits never change the route array, original numbering or lap boundary. */
    public static final class Detour {
        public final double lat,lon;
        public final String name;
        public Detour(double lat,double lon,String name){
            validatePosition(lat,lon);
            this.lat=lat;this.lon=lon;
            String label=name==null?"":name.trim();
            this.name=label.length()>80?label.substring(0,80):label;
        }
    }
    public static final int MAX_DETOURS=50;
    private static double meters(double lat,double lon,double endLat,double endLon){
        return angle(unit(lat,lon),unit(endLat,endLon))*EARTH_RADIUS_METERS;
    }
    private static double via(List<Detour> stops,double lat,double lon){
        double length=0;
        for(int i=stops.size()-1;i>=0;i--){
            Detour d=stops.get(i);
            length+=meters(d.lat,d.lon,lat,lon);
            lat=d.lat;lon=d.lon;
        }
        return length;
    }
    private void targetNext(){
        targetLatitude=route[visitedStops][0];targetLongitude=route[visitedStops][1];
        viaMeters=via(detours,targetLatitude,targetLongitude);
        if(!detours.isEmpty()){
            targetLatitude=detours.get(0).lat;targetLongitude=detours.get(0).lon;
        }
    }
    public synchronized boolean canEditWalk(RouteProgress expected){
        return expected!=null&&expected.userWalk&&walking&&userRoute&&expected.token==routeGeneration
            &&expected.revision==legRevision;
    }
    public synchronized boolean editWalk(RouteProgress expected,List<Detour> visits,boolean finish){
        if(!canEditWalk(expected)||finish&&!looping)return false;
        if(visits==null||visits.size()>MAX_DETOURS)throw new IllegalArgumentException("Choose up to "+MAX_DETOURS+" detours.");
        List<Detour> copy=new ArrayList<>(visits);
        if(copy.contains(null))throw new IllegalArgumentException("Choose a valid map pin.");
        detours=Collections.unmodifiableList(copy);
        finishLap=finish;legRevision++;
        targetNext();drainCoincident();
        return true;
    }

    /** The engine owns these immutable arrays. Saving a stop index needs no GPX copy or disk I/O. */
    public static final class WalkBookmark {
        private final double[][] points;
        private final double[] legs;
        private final int first;
        private final long lap,revision;
        final String name;
        private final String[] labels;
        public final int visited,next,total;
        public final boolean looping,finishLap,returning;
        public final List<Detour> detours;
        public final double latitude,longitude;
        private WalkBookmark(MotionEngine e){
            name=e.routeName;labels=e.routeLabels;revision=e.legRevision;
            points=e.route;legs=e.remainingLegMeters;visited=e.visitedStops;looping=e.looping;
            lap=e.lap;first=e.routeFirst;total=e.routeTotal;returning=e.returning();next=returning?0:(first+visited)%total+1;
            detours=e.detours;finishLap=e.finishLap;
            latitude=e.targetLatitude;longitude=e.targetLongitude;
        }
        boolean sameRoute(WalkBookmark other){return other!=null&&points==other.points;}
        boolean sameLeg(WalkBookmark other){
            return sameRoute(other)&&revision==other.revision&&visited==other.visited&&lap==other.lap;
        }
        int size(){return points.length;}
        boolean closing(){return looping&&visited==0&&lap>0;}
        int number(int i){return i>=total?0:(first+i)%total+1;}
        String label(int i){return labels==null||number(i)==0?"":labels[number(i)-1];}
        double lat(int i){return points[i][0];}
        double lon(int i){return points[i][1];}
        double between(int start,int end){return legs[start]-legs[end];}
        public double lapMeters(){
            double[] last=points[points.length-1];
            return legs[0]+angle(unit(last[0],last[1]),unit(points[0][0],points[0][1]))*EARTH_RADIUS_METERS;
        }
        public double remainingMeters(double lat,double lon){
            double leg=meters(lat,lon,latitude,longitude)+via(detours,points[visited][0],points[visited][1]);
            if(!looping)return leg+legs[visited];
            if(visited==0&&lap>0)return leg;
            return leg+legs[visited]+(lapMeters()-legs[0]);
        }
    }
    private void rememberWalk(){
        if(userRoute&&walking)bookmark=new WalkBookmark(this);
        userRoute=false;detours=Collections.emptyList();finishLap=false;viaMeters=0;
    }
    public synchronized WalkBookmark interruptedWalk(){return bookmark;}
    synchronized WalkBookmark walkForReview(){
        return walking?(userRoute?new WalkBookmark(this):null):bookmark;
    }
    public synchronized boolean forgetWalk(WalkBookmark expected){
        if(expected==null||expected!=bookmark)return false;
        bookmark=null;return true;
    }
    public synchronized boolean resumeWalk(WalkBookmark expected){
        if(walking||east!=0||north!=0||!forgetWalk(expected))return false;
        routeName=expected.name;routeLabels=expected.labels;
        route=expected.points;remainingLegMeters=expected.legs;visitedStops=expected.visited;
        detours=expected.detours;finishLap=expected.finishLap;
        lap=expected.lap;routeFirst=expected.first;routeTotal=expected.total;looping=expected.looping;userRoute=true;
        activateRoute();
        return true;
    }
    public synchronized void walkUserRoute(double[][] points,boolean loop){
        walkRoute(points,loop);
        bookmark=null;userRoute=true;
    }
    synchronized void numberRoute(int first,int total){
        if(!plannedRoute||first<0||first>=total||total>MAX_ROUTE_STOPS)return;
        if(looping?route.length!=total:route.length!=total-first)return;
        routeFirst=first;routeTotal=total;
    }

    synchronized void numberRoute(int first,String name,String[] labels){
        if(!userRoute||!walking||labels==null||first<0||first>=labels.length||labels.length>MAX_ROUTE_STOPS)return;
        if(looping?route.length!=labels.length:route.length!=labels.length-first)return;
        routeFirst=first;routeTotal=labels.length;routeName=name;routeLabels=labels.clone();
    }

    /** The extra endpoint is a return leg, never another numbered POI. */
    synchronized void walkRoundTrip(double[][] points){
        if(points==null||points.length<2)throw new IllegalArgumentException("Choose a stop and a return point.");
        double[] end=points[points.length-1];
        if(end==null||end.length!=2||end[0]!=latitude||end[1]!=longitude)
            throw new IllegalArgumentException("Location changed. Preview the round trip again.");
        walkUserRoute(points,false);
        routeTotal=points.length-1;
    }
    private boolean returning(){return walking&&routeTotal<route.length&&visitedStops==routeTotal;}

    private long routeGeneration;
    /** Nonzero only for an active planned route, including a one-stop GPX/Autowalk. */
    public synchronized long activeRouteToken() {return walking&&plannedRoute?routeGeneration:0;}
    /** Retains ownership after arrival; changes on cancellation or replacement. */
    public synchronized long routeGeneration() { return routeGeneration; }
    public synchronized boolean stopRoute(long token) {
        if(token==0||token!=activeRouteToken())return false;
        stop();return true;
    }

    /** The active planned route's stops and how many are behind, or null when no planned route is walking. */
    public static final class RouteSnapshot {
        public final double[][] points;
        public final int visited,first,total;
        public final boolean looping;
        public final long generation;
        RouteSnapshot(double[][] points, int visited, boolean looping, long generation,int first,int total) {
            this.first=first;this.total=total;
            this.points=points; this.visited=visited; this.looping=looping; this.generation=generation;
        }
    }
    public synchronized RouteSnapshot routeSnapshot() {
        if(!walking||!plannedRoute||route.length==0)return null;
        double[][] copy=new double[route.length][];
        for(int i=0;i<route.length;i++)copy[i]=route[i].clone();
        return new RouteSnapshot(copy,visitedStops,looping,routeGeneration,routeFirst,routeTotal);
    }

    /** One coherent progress snapshot, without exposing the mutable route. */
    public static final class RouteProgress {
        public final int total,visited,next,numberedTotal;
        public final String nextName;
        public final boolean active,userWalk,looping,finishLap,returning;
        public final List<Detour> detours;
        public final double rejoinLat,rejoinLon;
        private final long revision;
        public final long lap,token;
        public final double remainingMeters,nextMeters,finishMeters,speedKmh;
        public double metersToRejoin(double lat,double lon,List<Detour> visits){
            if(visits.isEmpty())return meters(lat,lon,rejoinLat,rejoinLon);
            Detour first=visits.get(0);
            return meters(lat,lon,first.lat,first.lon)+via(visits,rejoinLat,rejoinLon);
        }
        RouteProgress(MotionEngine e,double leg){
            total=e.route.length;visited=e.visitedStops;active=e.walking;userWalk=active&&e.userRoute;
            looping=e.looping;token=active&&e.plannedRoute?e.routeGeneration:0;
            numberedTotal=active?e.routeTotal:total;
            returning=e.returning();
            next=active&&!returning?(e.routeFirst+visited)%numberedTotal+1:0;
            revision=e.legRevision;detours=e.detours;finishLap=e.finishLap;
            nextName=!detours.isEmpty()?detours.get(0).name:next>0&&e.routeLabels!=null?e.routeLabels[next-1]:"";
            rejoinLat=active?e.route[visited][0]:Double.NaN;
            rejoinLon=active?e.route[visited][1]:Double.NaN;
            speedKmh=e.speedKmh;nextMeters=leg;
            leg+=e.viaMeters;
            remainingMeters=visited<total?leg+e.remainingLegMeters[visited]:0;
            lap=looping?Math.max(1,e.lap):0;
            // Existing automation consumers need distance to the last point, independent of looping.
            finishMeters=!active?0:!looping?remainingMeters:visited==0&&e.lap>0?leg:remainingMeters+e.closingMeters;
        }
    }
    public synchronized RouteProgress routeProgress() {
        double leg=visitedStops<route.length?
            meters(latitude,longitude,targetLatitude,targetLongitude):0;
        return new RouteProgress(this,leg);
    }
    private static void validatePosition(double lat, double lon) {
        if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
            throw new IllegalArgumentException("Latitude must be -90 to 90; longitude -180 to 180.");
    }
    public synchronized void position(double lat, double lon) {
        validatePosition(lat, lon);
        resetIdle();latitude = lat; longitude = lon;
    }
    public synchronized void speed(double value) {
        // Exactly 0 pauses travel in place; otherwise the usual 0.5..30 km/h range applies.
        if (!Double.isFinite(value) || (value != 0 && (value < 0.5 || value > 30)))
            throw new IllegalArgumentException("Speed must be 0 (paused) or between 0.5 and 30 km/h.");
        speedKmh = value;if(value==0)resetIdle();
    }
    /** Explicitly start a shortest-path walk; callers must check adapter readiness. */
    public synchronized void walkTo(double lat, double lon) {
        walkRoute(new double[][]{{lat,lon}});plannedRoute=false;
    }
    /** Validate/copy the entire route before replacing any current movement; a one-shot route. */
    public synchronized void walkRoute(double[][] waypoints) { walkRoute(waypoints, false); }
    /** As {@link #walkRoute(double[][])}, but a looping route repeats from its first stop after the last. */
    public synchronized void walkRoute(double[][] waypoints, boolean loop) {
        if (waypoints==null || waypoints.length==0 || waypoints.length>MAX_ROUTE_STOPS)
            throw new IllegalArgumentException("Choose between 1 and " + MAX_ROUTE_STOPS + " route stops.");
        double[][] copy=new double[waypoints.length][2];
        for (int i=0; i<waypoints.length; i++) {
            if (waypoints[i]==null || waypoints[i].length!=2)
                throw new IllegalArgumentException("Each route stop needs latitude and longitude.");
            double lat=waypoints[i][0], lon=waypoints[i][1];
            validatePosition(lat,lon); copy[i][0]=lat; copy[i][1]=lon;
        }
        // Mutation only after full validation, so an invalid route leaves any active walk untouched.
        double[] legs=new double[copy.length];
        for(int i=copy.length-2;i>=0;i--)legs[i]=legs[i+1]
            +angle(unit(copy[i][0],copy[i][1]),unit(copy[i+1][0],copy[i+1][1]))*EARTH_RADIUS_METERS;
        rememberWalk();
        routeName="";routeLabels=null;
        route=copy;remainingLegMeters=legs;visitedStops=0;looping=loop;
        lap=0;routeFirst=0;routeTotal=copy.length;
        activateRoute();
    }
    private void activateRoute(){
        resetIdle();plannedRoute=true;routeGeneration++;
        double[] last=route[route.length-1];
        closingMeters=looping?angle(unit(last[0],last[1]),unit(route[0][0],route[0][1]))*EARTH_RADIUS_METERS:0;
        targetNext();
        east = north = 0;
        enabled = true;
        walking = true;
        drainCoincident();
    }
    /** Settle stops already at the current position; bounded to one lap so a fully coincident loop can't spin. */
    private void drainCoincident() {
        for (int guard=route.length+detours.size(); guard>0 && walking
                && angle(unit(latitude,longitude),unit(targetLatitude,targetLongitude))<=SAME_POINT_RADIANS; guard--)
            arrive();
    }
    public synchronized void input(double x, double y) {
        resetIdle();clearRoute();
        if (!Double.isFinite(x) || !Double.isFinite(y)) { east = north = 0; return; }
        double length = Math.max(1, Math.hypot(x, y));
        east = x / length; north = y / length;
        if (Math.hypot(east, north) > 0.05)
            bearing = (Math.toDegrees(Math.atan2(east, north)) + 360) % 360;
    }
    private void clearRoute() { rememberWalk();routeName="";routeLabels=null;plannedRoute=false;routeGeneration++;walking=false; route=new double[0][]; remainingLegMeters=new double[0]; visitedStops=0; looping=false; }
    synchronized void stopAndForgetWalk(){stop();bookmark=null;}
    public synchronized void stop() { resetIdle();clearRoute(); east = north = 0; }
    /** Camera invalidation stops manual velocity without cancelling a walk or its arrival ownership. */
    public synchronized void stopManualMotion() { east = north = 0; }
    public synchronized void pause() { enabled = false; stop(); }
    public synchronized double metersPerSecond() {
        if(idleWalkingActive())return idleSpeed();
        return enabled ? speedKmh / 3.6 * (walking ? 1 : Math.hypot(east, north)) : 0;
    }
    public synchronized void step(double seconds) {
        if (!enabled) {resetIdle();return;}
        if (!Double.isFinite(seconds) || seconds <= 0) return;
        if(idleEligible()){stepIdle(Math.min(seconds,.25));return;}
        resetIdle();
        // Avoid jumps after a stalled UI frame or suspended app.
        double distance = metersPerSecond() * Math.min(seconds, 0.25) / EARTH_RADIUS_METERS;
        if (walking) {
            // Carry this frame's unused distance across stops, never a new budget
            // per leg. The bounded route also bounds duplicate-point processing. A
            // looping route repeats within the same distance budget; zero-distance
            // (coincident) arrivals are capped to one lap. A hard iteration limit also
            // bounds tiny nonzero loops; unused travel is dropped rather than freezing a frame.
            int coincidentArrivals=0,iterations=0,limit=route.length+detours.size();
            while (walking && iterations++<200 && (distance>0 || angle(unit(latitude,longitude),unit(targetLatitude,targetLongitude))<=SAME_POINT_RADIANS)) {
                double before=distance;
                distance=stepWalk(distance);
                if (before-distance>SAME_POINT_RADIANS) coincidentArrivals=0;
                else if (++coincidentArrivals>limit) break;
            }
            return;
        }
        if (distance == 0) return;
        double lat = Math.toRadians(latitude), lon = Math.toRadians(longitude), direction = Math.toRadians(bearing);
        double nextLat = Math.asin(Math.max(-1, Math.min(1,
            Math.sin(lat) * Math.cos(distance) + Math.cos(lat) * Math.sin(distance) * Math.cos(direction))));
        double nextLon = lon + Math.atan2(Math.sin(direction) * Math.sin(distance) * Math.cos(lat),
            Math.cos(distance) - Math.sin(lat) * Math.sin(nextLat));
        latitude = Math.toDegrees(nextLat);
        longitude = ((Math.toDegrees(nextLon) + 540) % 360) - 180;
    }

    private void arrive() {
        latitude = targetLatitude; longitude = targetLongitude;
        // A stationary loop can settle the same points every tick without changing the itinerary.
        boolean stationary=looping&&lap>0&&remainingLegMeters[0]+closingMeters<=SAME_POINT_RADIANS*EARTH_RADIUS_METERS;
        if(!stationary||!detours.isEmpty())legRevision++;
        if(!detours.isEmpty()){
            detours=detours.size()==1?Collections.emptyList():detours.subList(1,detours.size());
            targetNext();
            return;
        }
        if(looping&&finishLap&&lap>0&&visitedStops==0){
            visitedStops=route.length;walking=false;looping=false;finishLap=false;
            return;
        }
        // Returning to the first stop completes a lap. Coincident loops never earn laps.
        if(looping&&visitedStops==0&&!stationary)lap++;
        visitedStops++;
        if (visitedStops>=route.length) visitedStops = looping ? 0 : route.length;
        walking = looping ? route.length>0 : visitedStops<route.length;
        if (walking) { targetLatitude=route[visitedStops][0]; targetLongitude=route[visitedStops][1]; }
        east = north = 0;
    }

    private double stepWalk(double distance) {
        double[] here = unit(latitude, longitude), target = unit(targetLatitude, targetLongitude);
        double remaining = angle(here, target);
        if (remaining <= SAME_POINT_RADIANS) { arrive(); return Math.max(0,distance-remaining); }
        if (distance <= 0) return 0;
        double dot = dot(here, target);
        double[] tangent = {target[0]-dot*here[0], target[1]-dot*here[1], target[2]-dot*here[2]};
        double length = norm(tangent);
        if (dot < 0 && length < 1e-12) {
            // Antipodes have multiple shortest paths. Select one deterministically
            // without dividing by a vanishing cross product, including at poles.
            double[] axis = Math.abs(here[2]) < 0.9 ? new double[]{0,0,1} : new double[]{1,0,0};
            double projection = dot(here, axis);
            tangent = new double[]{axis[0]-projection*here[0], axis[1]-projection*here[1], axis[2]-projection*here[2]};
            length = norm(tangent);
        }
        for (int i=0; i<3; i++) tangent[i] /= length;
        double lat = Math.toRadians(latitude), lon = Math.toRadians(longitude);
        double headingEast = -Math.sin(lon)*tangent[0] + Math.cos(lon)*tangent[1];
        double headingNorth = -Math.sin(lat)*Math.cos(lon)*tangent[0] - Math.sin(lat)*Math.sin(lon)*tangent[1] + Math.cos(lat)*tangent[2];
        bearing = (Math.toDegrees(Math.atan2(headingEast, headingNorth))+360)%360;
        if (remaining <= distance) { arrive(); return Math.max(0,distance-remaining); }
        double cosine = Math.cos(distance), sine = Math.sin(distance);
        double x = here[0]*cosine+tangent[0]*sine;
        double y = here[1]*cosine+tangent[1]*sine;
        double z = here[2]*cosine+tangent[2]*sine;
        latitude = Math.toDegrees(Math.atan2(z, Math.hypot(x,y)));
        longitude = ((Math.toDegrees(Math.atan2(y,x))+540)%360)-180;
        return 0;
    }

    static double[] unit(double latitude, double longitude) {
        double lat = Math.toRadians(latitude), lon = Math.toRadians(longitude), cosine = Math.cos(lat);
        return new double[]{cosine*Math.cos(lon), cosine*Math.sin(lon), Math.sin(lat)};
    }
    private static double dot(double[] a, double[] b) { return a[0]*b[0]+a[1]*b[1]+a[2]*b[2]; }
    private static double norm(double[] v) { return Math.hypot(Math.hypot(v[0],v[1]),v[2]); }
    private static double angle(double[] a, double[] b) {
        double[] cross = {a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0]};
        return Math.atan2(norm(cross), dot(a,b));
    }
}
