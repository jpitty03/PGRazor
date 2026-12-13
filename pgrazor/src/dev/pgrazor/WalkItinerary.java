package dev.pgrazor;

/** A one-way view of the current walk through arrival or the next lap boundary. */
final class WalkItinerary {
    final MotionEngine.WalkBookmark walk;
    final boolean interrupted;
    final double speed;
    private final double[] via;
    private final int tail;
    private final double closing;

    static WalkItinerary read(MotionEngine engine){
        synchronized(engine){
            MotionEngine.WalkBookmark walk=engine.walkForReview();
            return walk==null?null:new WalkItinerary(walk,!engine.walking,engine.latitude,engine.longitude,engine.speedKmh);
        }
    }

    private WalkItinerary(MotionEngine.WalkBookmark walk,boolean interrupted,double lat,double lon,double speed){
        this.walk=walk;this.interrupted=interrupted;this.speed=speed;
        tail=walk.closing()?0:walk.size()-walk.visited;
        closing=walk.looping?RouteStart.meters(walk.lat(walk.size()-1),walk.lon(walk.size()-1),walk.lat(0),walk.lon(0)):0;
        via=new double[walk.detours.size()+1];
        for(int i=0;i<via.length;i++){
            via[i]=(i==0?0:via[i-1])+RouteStart.meters(lat,lon,lat(i),lon(i));
            lat=lat(i);lon=lon(i);
        }
    }

    boolean sameLeg(WalkItinerary other){
        return other!=null&&interrupted==other.interrupted&&walk.sameLeg(other.walk);
    }
    int size(){return walk.detours.size()+tail+(walk.looping?1:0);}
    String name(){return walk.name.isEmpty()?(walk.total<walk.size()?"Round trip":"Auto-walk"):walk.name;}
    private boolean detour(int i){return i<walk.detours.size();}
    private boolean lapEnd(int i){return walk.looping&&i==size()-1;}
    private int index(int i){return lapEnd(i)?0:walk.visited+i-walk.detours.size();}
    double lat(int i){return detour(i)?walk.detours.get(i).lat:walk.lat(index(i));}
    double lon(int i){return detour(i)?walk.detours.get(i).lon:walk.lon(index(i));}
    String kind(int i){
        if(detour(i))return "Detour "+(i+1);
        if(lapEnd(i))return "Lap end";
        int number=walk.number(index(i));
        return number==0?"Back to start":"Stop "+number+"/"+walk.total;
    }
    private String label(int i){return detour(i)?walk.detours.get(i).name:walk.label(index(i));}
    String title(int i){
        String name=label(i);
        return name.isEmpty()?kind(i):name;
    }
    String detail(int i){
        return label(i).isEmpty()?String.format(java.util.Locale.US,"%.5f, %.5f",lat(i),lon(i)):kind(i);
    }
    double distance(int i){
        if(i<via.length)return via[i];
        double approach=via[via.length-1];
        if(lapEnd(i))return approach+walk.between(walk.visited,walk.size()-1)+closing;
        return approach+walk.between(walk.visited,index(i));
    }
    String limitMessage(){
        int extra=size()-GpxCodec.MAX_POINTS;
        return "A GPX route holds up to "+GpxCodec.MAX_POINTS+" points. Try again after reaching "
            +extra+(extra==1?" more point.":" more points.");
    }
    GpxRoute remaining(){
        if(size()>GpxCodec.MAX_POINTS)throw new IllegalArgumentException(limitMessage());
        double[][] points=new double[size()][];
        String[] labels=new String[size()];
        for(int i=0;i<size();i++){
            points[i]=new double[]{lat(i),lon(i)};
            labels[i]=title(i);
        }
        String name=name(),suffix=" · remaining";
        int end=Math.min(name.length(),GpxRoute.NAME_LIMIT-suffix.length());
        if(end>0&&Character.isHighSurrogate(name.charAt(end-1)))end--;
        return new GpxRoute(name.substring(0,end).trim()+suffix,points,labels);
    }
}
