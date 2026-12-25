package dev.pgrazor;

/** Replays the 202 m out-of-range case with the real movement engine. */
public final class FreePassWalkTest {
    private static final double GYM = Math.toDegrees(202.0 / 6371008.8);
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static final MotionEngine engine = new MotionEngine();
    private static final FreePassWalk walk = new FreePassWalk();
    private static void begin() {
        engine.stop();
        engine.enabled = true;
        engine.position(0, 0);
        engine.speed(30);
        walk.begin(engine);
    }
    private static void start() {
        begin();
        check(walk.offer(250,0,GYM), "eligible");
        check(walk.tick(engine,100,true)==FreePassWalk.State.WAIT && engine.walking,"walk to gym");
    }
    public static void main(String[] args) {
        begin();
        check(!walk.offer(0,0,GYM) && !walk.pending(), "travel off");
        check(!walk.offer(250,Double.NaN,GYM) && !walk.offer(250,91,0), "invalid target");
        check(walk.offer(200,0,GYM) && walk.tick(engine,100,true)==FreePassWalk.State.SKIP
            && !engine.walking,"outside limit");
        start();
        for(int i=0; i<250; i++) engine.step(.1);
        check(!engine.walking && engine.longitude==GYM,"reached destination");
        check(walk.tick(engine,25100,true)==FreePassWalk.State.WAIT,"wait for location");
        check(walk.tick(engine,28099,true)==FreePassWalk.State.WAIT,"still settling");
        check(walk.tick(engine,28100,true)==FreePassWalk.State.RETRY && !walk.pending(),"retry available");
        check(!walk.offer(250,0,0),"never chase another raid");
        walk.clear(engine);
        check(!engine.walking && engine.longitude==GYM,"continue from gym");
        start();
        engine.walkTo(1,1);
        check(walk.tick(engine,200,true)==FreePassWalk.State.SKIP,"manual takeover");
        walk.clear(engine);
        check(engine.walking && engine.targetLatitude==1,"keep manual walk");
        start();
        walk.clear(engine);
        check(!engine.walking,"stop owned movement");
        start();
        check(walk.tick(engine,31000,true)==FreePassWalk.State.SKIP,"stalled walk times out");
        start();
        check(walk.tick(engine,200,false)==FreePassWalk.State.SKIP,"lost permission");
        start();
        engine.speed(0);
        check(walk.tick(engine,200,true)==FreePassWalk.State.SKIP,"speed paused");
        begin();
        engine.input(1,0);
        check(walk.offer(250,0,GYM) && walk.tick(engine,100,true)==FreePassWalk.State.SKIP,
            "joystick while awaiting reply");
    }
}
