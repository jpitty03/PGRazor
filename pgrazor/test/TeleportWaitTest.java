package dev.pgrazor;

public final class TeleportWaitTest {
    private static void require(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) {
        // About 111 m per 0.001 degree of latitude.
        double[][] near = {{51.5040, -0.1200}}, far = {{51.5200, -0.1200}};
        require(TeleportWait.loaded(near, 51.5, -0.12), "a stop 445 m away means loaded");
        require(!TeleportWait.loaded(far, 51.5, -0.12), "a stop 2.2 km away (the old area) does not");
        require(TeleportWait.loaded(new double[][]{far[0], near[0]}, 51.5, -0.12), "any close stop counts");
        require(!TeleportWait.loaded(new double[0][], 51.5, -0.12) && !TeleportWait.loaded(null, 51.5, -0.12), "nothing loaded");

        require(!TeleportWait.fresh(0, 1000), "no snapshot yet");
        require(!TeleportWait.fresh(1500, 1000), "a snapshot right after the jump is too early");
        require(TeleportWait.fresh(2000, 1000), "one second after the jump counts");

        long jumped = 10_000;
        require(TeleportWait.decide(jumped + 5_000, jumped, 0) == TeleportWait.WAIT, "still loading");
        require(TeleportWait.decide(jumped + 6_000, jumped, jumped + 4_000) == TeleportWait.WAIT, "settling");
        require(TeleportWait.decide(jumped + 7_000, jumped, jumped + 4_000) == TeleportWait.NEXT, "loaded and settled");
        require(TeleportWait.decide(jumped + 30_000, jumped, 0) == TeleportWait.NEXT_TIMEOUT, "nothing loads: move on");
        require(TeleportWait.decide(jumped + 31_000, jumped, jumped + 29_500) == TeleportWait.WAIT, "loaded late still settles");
        System.out.println("TeleportWait: loaded, fresh, settle and timeout pass");
    }
}
