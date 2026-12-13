package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/** Distances include the approach to the first stop and, for loops, the return leg. */
final class RouteComparison {
    private static final int MAX_PASSES=8, MAX_PAIRS=120000;
    private static final double EPSILON=0.01;
    final double lat,lon;
    final int minutes;
    final double tripSpeed;
    final List<RouteDraft> orders=new ArrayList<>();
    final List<String> labels=new ArrayList<>();
    int best;

    RouteComparison(RouteDraft original,double lat,double lon){
        this(original,lat,lon,"Current order");
    }
    RouteComparison(RouteDraft original,double lat,double lon,String initialLabel){
        this(original,lat,lon,initialLabel,0,0);
    }

    static RouteComparison roundTrip(double lat,double lon,double[][] pool,int minutes,double speed){
        double[][] route=AutoWalkPlanner.roundTrip(lat,lon,pool,minutes,speed);
        RouteDraft draft=RouteDraft.from(new GpxRoute("Round trip",route),true,false);
        return new RouteComparison(draft,lat,lon,"Nearest next",minutes,speed);
    }

    boolean canStart(double currentLat,double currentLon,double speed){
        return minutes==0||speed==tripSpeed&&lat==currentLat&&lon==currentLon;
    }

    private RouteComparison(RouteDraft original,double lat,double lon,String initialLabel,int minutes,double speed){
        this.minutes=minutes;this.tripSpeed=speed;
        if(original.size()<1||!AutoWalkPlanner.valid(lat,lon))throw new IllegalArgumentException("Check the route and location.");
        this.lat=lat;this.lon=lon;
        add(initialLabel,original);
        if(original.size()==1)return;
        if(minutes>0){
            // Keep the return point fixed when shortening the middle of the walk.
            double[][] all=original.route().points();
            double[][] middle=java.util.Arrays.copyOf(all,all.length-1);
            if(middle.length>1&&refine(middle,new double[]{lat,lon},0,all[all.length-1])){
                System.arraycopy(middle,0,all,0,middle.length);
                RouteDraft improved=ordered(original,all);
                if(better(improved,original))add("Shorter walk",improved);
            }
            return;
        }
        RouteDraft start=original;
        if(original.loop){
            double[][] points=original.route().points();
            int first=RouteStart.closest(points,lat,lon);
            if(first!=0){
                start=ordered(original,RouteStart.from(points,first,true));
                add("Same loop, nearer start",start);
            }
        }
        RouteDraft nearest=original.nearest(lat,lon);
        add("Nearest next",nearest);
        RouteDraft improved=refine(start);
        if(!same(start,nearest)){
            RouteDraft alternative=refine(nearest);
            if(better(alternative,improved))improved=alternative;
        }
        if(better(improved,orders.get(best)))add("Shorter walk",improved);
    }

    private static RouteDraft ordered(RouteDraft seed,double[][] points){
        return RouteDraft.from(new GpxRoute(seed.name,points),seed.imported,seed.loop);
    }
    private static boolean same(RouteDraft a,RouteDraft b){
        if(a==b)return true;
        for(int i=0;i<a.size();i++)if(a.lat(i)!=b.lat(i)||a.lon(i)!=b.lon(i))return false;
        return true;
    }
    private boolean better(RouteDraft a,RouteDraft b){
        return a.walkMeters(lat,lon)+EPSILON<b.walkMeters(lat,lon);
    }
    private void add(String label,RouteDraft route){
        for(RouteDraft old:orders)if(same(old,route))return;
        if(!orders.isEmpty()&&better(route,orders.get(best)))best=orders.size();
        orders.add(route);
        labels.add(label);
    }
    private static double distance(double[] a,double[] b){return RouteStart.meters(a[0],a[1],b[0],b[1]);}

    /** Reversing a segment changes only the two boundary edges. Keep the closest loop entry fixed.
     * Bound the search window on long GPX traces and keep working storage linear in the stop count. */
    private RouteDraft refine(RouteDraft seed){
        double[][] p=seed.route().points();
        boolean changed=refine(p,new double[]{lat,lon},seed.loop?1:0,seed.loop?p[0]:null);
        return changed?ordered(seed,p):seed;
    }

    /** Detours have a fixed destination. Preserve names even for repeated coordinates. */
    static boolean shorten(List<MotionEngine.Detour> visits,double lat,double lon,MotionEngine.RouteProgress walk){
        if(visits.size()<2)return false;
        double[][] points=new double[visits.size()][];
        for(int i=0;i<points.length;i++){
            MotionEngine.Detour d=visits.get(i);
            points[i]=new double[]{d.lat,d.lon,i};
        }
        if(!refine(points,new double[]{lat,lon},0,new double[]{walk.rejoinLat,walk.rejoinLon}))return false;
        List<MotionEngine.Detour> old=new ArrayList<>(visits);
        for(int i=0;i<points.length;i++)visits.set(i,old.get((int)points[i][2]));
        return true;
    }

    private static boolean refine(double[][] p,double[] origin,int first,double[] endPoint){
        int n=p.length;
        int passes=Math.min(MAX_PASSES,Math.max(2,MAX_PAIRS/n/n));
        int window=Math.max(1,MAX_PAIRS/passes/n);
        boolean changed=false;
        for(int pass=0;pass<passes;pass++){
            boolean moved=false;
            for(int i=first;i<n-1;i++){
                double[] a=i==0?origin:p[i-1];
                double incoming=distance(a,p[i]),gain=EPSILON;
                int end=i;
                for(int j=i+1;j<n&&j<=i+window;j++){
                    double[] b=j+1<n?p[j+1]:endPoint;
                    double saved=incoming-distance(a,p[j]);
                    if(b!=null)saved+=distance(p[j],b)-distance(p[i],b);
                    if(saved>gain){gain=saved;end=j;}
                }
                if(end==i)continue;
                for(int left=i,right=end;left<right;left++,right--){
                    double[] temp=p[left];p[left]=p[right];p[right]=temp;
                }
                moved=true;
            }
            if(!moved)break;
            changed=true;
        }
        return changed;
    }

    static String duration(double meters,double kmh){
        if(!Double.isFinite(kmh)||kmh<=0)return "Paused";
        if(!Double.isFinite(meters)||meters<0)return "Unknown";
        long seconds=(long)Math.ceil(3.6*meters/kmh);
        if(seconds<60)return seconds+"s";
        if(seconds<3600)return seconds/60+"m"+(seconds%60==0?"":" "+seconds%60+"s");
        return seconds/3600+"h "+seconds/60%60+"m";
    }
}
