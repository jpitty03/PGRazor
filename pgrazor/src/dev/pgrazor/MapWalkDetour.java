package dev.pgrazor;

/** A map-selected walk temporarily replaces the current planned walk. */
final class MapWalkDetour {
    private static MotionEngine.RouteSnapshot saved;
    private static long detourGeneration;
    private MapWalkDetour() {}

    static synchronized void walk(double lat,double lon){
        MotionEngine.RouteSnapshot current=Control.engine.routeSnapshot();
        boolean onDetour=detourGeneration!=0&&Control.engine.routeGeneration()==detourGeneration;
        Control.startAutoWalk(new double[][]{{lat,lon}},false);
        if(!onDetour)saved=current;
        detourGeneration=Control.engine.routeGeneration();
    }
    static synchronized boolean canResume(){
        if(detourGeneration==0||Control.engine.routeGeneration()!=detourGeneration){
            saved=null;detourGeneration=0;return false;
        }
        return saved!=null;
    }
    static synchronized void resume(){
        if(!canResume())return;
        restore(saved);
        saved=null;detourGeneration=0;
    }
    static void restore(MotionEngine.RouteSnapshot route){
        int total=route.points.length,first=Math.min(route.visited,total);
        if(first==total&&!route.looping)return;
        int count=route.looping?total:total-first;
        double[][] remaining=new double[count][];
        for(int i=0;i<count;i++)remaining[i]=route.points[(first+i)%total];
        Control.startAutoWalk(remaining,route.looping);
        SpinCooldownCoordinator.rebindWalk(route.generation,Control.engine.routeGeneration());
    }
}
