package dev.pgrazor;

import org.json.JSONObject;

/** Regressions for mailbox polling and cancellation between native acknowledgements. */
public final class GameRoutesBridgeTest {
    static final String SNAPSHOT="{\"routes\":[{\"id\":\"a\",\"name\":\"A\",\"reversible\":false,\"distanceMeters\":500,\"points\":[[0,0],[0,0.005]]}],\"current\":null}";
    static final class Fixture {
        long now=1000;
        final MotionEngine engine=new MotionEngine();
        final GameRoutesController controller=new GameRoutesController(engine,()->now,()->1000000);
        Fixture(){engine.position(0,0);engine.speed(5);controller.setReady(true);controller.acceptSnapshot(SNAPSHOT);}
        void started() throws Exception { started(1); }
        void started(int count) throws Exception {
            controller.start(count);controller.tick(true);
            String command=controller.command();
            check(new JSONObject(command).getString("action").equals("start"),"start queued");
            controller.acceptAction("{\"seq\":"+new JSONObject(command).getInt("seq")+",\"status\":\"submitted\"}");
            controller.acceptSnapshot(SNAPSHOT.replace("\"current\":null","\"current\":{\"id\":\"a\",\"started\":true}"));
            controller.tick(true);
        }
    }
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    static String heartbeat(long at, String current) {
        return "{\"stateOnly\":true,\"ts\":"+at+",\"current\":"+current+",\"completion\":null}";
    }
    static final String CURRENT="{\"id\":\"a\",\"started\":true,\"paused\":false,\"reversed\":false}";

    static void routeRefresh() throws Exception {
        Fixture f=new Fixture();f.started();
        // Soho walk: these are the times of current-state changes, relative to the start.
        // No new discovery payload reaches the controller during this walk.
        String list=f.controller.snapshot();
        for(long ms:new long[]{6135,9146,15278,21567,25591,32695,36732}) {
            f.now=1000+ms;
            check(f.controller.acceptSnapshot(heartbeat(f.now,CURRENT)),"current update accepted");
            f.controller.tick(true);
        }
        f.now=1000+40775;f.controller.tick(true);
        check(f.controller.running()&&f.engine.metersPerSecond()>0,"fresh state keeps the walk moving");
        check(f.controller.snapshot().equals(list),"heartbeat preserves nearby choices");
        check(!f.controller.acceptSnapshot(heartbeat(f.now-5000,"null")),"late state cannot replace newer state");
        check(!f.controller.acceptSnapshot(heartbeat(f.now,"42")),"bad current is not a cancellation");
        f.controller.stop("test");
        f.controller.acceptSnapshot(heartbeat(f.now,"null"));f.controller.start(1);
        check(!f.controller.running(),"heartbeat cannot renew a stale nearby list");

        f=new Fixture();f.started();f.engine.step(.25);
        double lon=f.engine.longitude;long token=f.engine.activeRouteToken();
        f.now+=GameRoutesController.SNAPSHOT_STALE_MS+1;f.controller.tick(true);
        String refresh=f.controller.command();
        check("discover".equals(new JSONObject(refresh).getString("action")),"request only a read");
        f.engine.step(.25);f.now+=1000;f.controller.tick(true);
        check(f.controller.running()&&f.engine.metersPerSecond()==0&&lon==f.engine.longitude,"hold in place");
        check(refresh.equals(f.controller.command()),"single refresh request");
        f.controller.acceptAction("{\"seq\":"+new JSONObject(refresh).getInt("seq")+",\"status\":\"error\"}");
        check(!f.controller.acceptSnapshot(heartbeat(f.now-2000,CURRENT)),"queued sample predates hold");
        check(!f.controller.acceptSnapshot(heartbeat(f.now,"{\"id\":\"a\",\"started\":true}")),"missing direction and pause");
        f.controller.tick(true);
        check(f.controller.running()&&f.engine.metersPerSecond()==0,"discovery error still allows fresh state to arrive");
        f.controller.acceptSnapshot(heartbeat(f.now,CURRENT));f.controller.tick(true);f.engine.step(.25);
        check(f.engine.longitude>lon&&f.engine.activeRouteToken()==token&&f.controller.command().isEmpty(),"resume the same leg");

        for(String state:new String[]{"null",CURRENT.replace("\"a\"","\"other\""),
                CURRENT.replace("paused\":false","paused\":true"),CURRENT.replace("reversed\":false","reversed\":true"),
                CURRENT.replace("started\":true","started\":false")}) {
            f=new Fixture();f.started();f.now+=21000;f.controller.tick(true);
            f.controller.acceptSnapshot(heartbeat(f.now,state));f.controller.tick(true);
            check(!f.controller.running()&&!f.engine.walking,"unsafe refresh must stop: "+state);
        }
        f=new Fixture();f.started();f.now+=21000;f.controller.tick(true);
        f.engine.walkTo(1,1);f.controller.tick(true);
        check(!f.controller.running()&&f.engine.metersPerSecond()>0,"manual takeover replaces a held walk");
        f=new Fixture();f.started();f.now+=21000;f.controller.tick(true);f.controller.tick(false);
        check(!f.controller.running()&&!f.engine.walking,"lost foreground cancels recovery");
        f=new Fixture();f.started();f.now+=21000;f.controller.tick(true);
        f.now+=GameRoutesController.RECOVERY_MS;f.controller.tick(true);
        check(!f.controller.running()&&!f.engine.walking&&f.controller.command().isEmpty(),"bounded wait");
        f.controller.acceptSnapshot(heartbeat(f.now,CURRENT));f.controller.tick(true);
        check(!f.controller.running()&&!f.engine.walking,"late updates never revive cancelled movement");

        f=new Fixture();f.controller.start(1);f.now+=21000;f.controller.tick(true);
        f.controller.acceptSnapshot(heartbeat(f.now,CURRENT));f.controller.tick(true);
        check(!f.controller.running()&&f.controller.command().isEmpty(),"no duplicate start on recovery");
    }
    static void nextRouteRefresh() throws Exception {
        for(boolean refresh:new boolean[]{true,false}) {
            Fixture f=new Fixture();f.started(2);
            f.now+=21000;
            String atEnd=CURRENT.replace("}",",\"completedWalk\":true,\"inRangeOfEnd\":true}");
            f.controller.acceptSnapshot(heartbeat(f.now,atEnd));f.controller.tick(true);
            check("complete".equals(new JSONObject(f.controller.command()).getString("action")),"complete once");
            f.controller.acceptSnapshot(heartbeat(++f.now,atEnd.replace("}",",\"acquiredReward\":true}")));
            f.controller.tick(true);
            check("discover".equals(new JSONObject(f.controller.command()).getString("action")),"refresh after reward");
            check(f.controller.running()&&!f.engine.walking,"hold selection until list arrives");
            if(refresh) {
                f.controller.acceptSnapshot(SNAPSHOT.replace("\"a\"","\"b\""));
                f.controller.tick(true);f.controller.tick(true);
                JSONObject next=new JSONObject(f.controller.command());
                check("start".equals(next.getString("action"))&&"b".equals(next.getString("id")),"start next route");
            } else {
                f.now+=GameRoutesController.RECOVERY_MS;f.controller.tick(true);
                check(!f.controller.running()&&f.controller.command().isEmpty(),"bounded list refresh");
            }
            check(new JSONObject(f.controller.details()).getInt("completions")==1,"count reward exactly once");
        }
    }
    public static void main(String[] args) throws Exception {
        routeRefresh();
        nextRouteRefresh();
        Fixture f=new Fixture();f.controller.setPlanning(true);
        String command=f.controller.command();
        check(!command.isEmpty()&&command.equals(f.controller.command()),"host polls must not consume a command before guest receives it");
        int seq=new JSONObject(command).getInt("seq");
        f.controller.acceptAction("{\"seq\":"+seq+",\"status\":\"submitted\"}");
        check(f.controller.command().isEmpty(),"acknowledgement retires command");
        f=new Fixture();f.controller.start(1);f.controller.tick(true);f.controller.stop("cancelled");
        check(f.controller.command().isEmpty(),"cancellation discards unsent gameplay commands");
        f=new Fixture();f.now+=25000;f.controller.start(1);
        check(!f.controller.running()&&!f.engine.walking,"stale discovery cannot start movement");
        f=new Fixture();f.controller.start(1);f.controller.tick(true);f.engine.input(1,0);f.controller.tick(true);
        check(!f.controller.running(),"manual input cancels even between start request and acknowledgement");
        check(f.engine.metersPerSecond()>0,"cancelling automation preserves manual input");
        f=new Fixture();f.started();
        f.controller.acceptSnapshot(SNAPSHOT.replace("\"current\":null","\"current\":{\"id\":\"different\",\"started\":true}"));
        f.controller.tick(true);
        check(!f.controller.running()&&!f.engine.walking,"a different in-game Route cannot inherit automation");
        f=new Fixture();check(!f.controller.acceptSnapshot("{}"),"missing current/routes is not an authoritative empty snapshot");
        f=new Fixture();f.started();
        f.controller.acceptSnapshot(SNAPSHOT.replace("\"current\":null","\"current\":{\"id\":\"a\",\"started\":true,\"completedWalk\":true,\"inRangeOfEnd\":true}"));
        f.controller.tick(true);
        check(!f.engine.walking,"stop at authoritative completion range before final path point");
        check(new JSONObject(f.controller.command()).getString("action").equals("complete"),"complete without overshooting endpoint");
        f.controller.tick(true);check(f.controller.running(),"own stop does not look like manual takeover");
        f=new Fixture();
        String completed=SNAPSHOT.replace("\"current\":null","\"current\":{\"id\":\"a\",\"started\":true,\"completedWalk\":true}");
        f.controller.acceptSnapshot(completed);f.controller.start(1);
        check(f.controller.running()&&f.engine.walking,"explicit start recovers an unrewarded completed walk");
        check(f.controller.command().isEmpty(),"recovery must not start a second native Route");
        f.controller.acceptSnapshot(completed.replace("\"completedWalk\":true","\"completedWalk\":true,\"inRangeOfEnd\":true"));f.controller.tick(true);
        int completionSeq=new JSONObject(f.controller.command()).getInt("seq");
        f.controller.acceptAction("{\"seq\":"+completionSeq+",\"status\":\"submitted\"}");
        f.controller.acceptSnapshot(completed.replace("\"completedWalk\":true","\"completedWalk\":true,\"acquiredReward\":true"));f.controller.tick(true);
        check(!f.controller.running()&&f.controller.status().contains("1 route"),"only confirmed reward counts a completion");
        f=new Fixture();f.started();
        f.controller.acceptSnapshot(SNAPSHOT.replace("\"current\":null","\"current\":{\"id\":\"a\",\"started\":true,\"completedWalk\":true,\"inRangeOfEnd\":true}"));f.controller.tick(true);
        completionSeq=new JSONObject(f.controller.command()).getInt("seq");
        f.controller.setPlanning(false);f.controller.setPlanning(true);
        check(new JSONObject(f.controller.command()).getInt("seq")==completionSeq,"opening dialog cannot replace completion request with discovery");
        f.controller.acceptSnapshot(SNAPSHOT);f.controller.tick(true);
        check(f.controller.running(),"disappearance alone is not completion");
        JSONObject done=new JSONObject(SNAPSHOT);done.put("completion",new JSONObject().put("id","a").put("seq",completionSeq-1));
        f.controller.acceptSnapshot(done.toString());f.controller.tick(true);
        check(f.controller.running(),"old response cannot complete a new request");
        done.getJSONObject("completion").put("seq",completionSeq);
        f.controller.acceptSnapshot(done.toString());f.controller.tick(true);
        check(!f.controller.running()&&f.controller.status().contains("1 route"),"matching server response survives current-route clearing");
        f=new Fixture();JSONObject ranked=new JSONObject(SNAPSHOT);
        ranked.getJSONArray("routes").put(new JSONObject("{\"id\":\"long\",\"name\":\"Long\",\"distanceMeters\":4300,\"points\":[[0,0],[0,0.04]]}"));
        f.controller.acceptSnapshot(ranked.toString());f.controller.start(1);f.controller.tick(true);
        check(new JSONObject(f.controller.command()).getString("id").equals("a"),"minimize total travel rather than choosing a long route at the same start");
        System.out.println("Route mailbox/cancellation regressions passed");
    }
}
