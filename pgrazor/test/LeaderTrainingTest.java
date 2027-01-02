package dev.pgrazor;

import android.os.SystemClock;
import java.util.Properties;
import static dev.pgrazor.EzDailies.Step.*;

/** Drives the real daily queue with a fake clock and the native command/result format. */
public final class LeaderTrainingTest {
    private static void check(boolean value, String why) {
        if (!value) throw new AssertionError(why);
    }

    private static void reset() {
        EzDailies.reset();
        EzDailies.accountChanged();
        EzDailies.read(new Properties());
        SystemClock.now = 1000;
        Control.ready = Control.mapShown = true;
        Control.engine.position(37.775, -122.42);
    }

    private static Properties saved() {
        Properties p = new Properties();
        EzDailies.write(p);
        return p;
    }

    private static boolean marked() {
        String record = saved().getProperty("ezDailiesDoneBy");
        return !record.isEmpty() && record.endsWith(":" + LEADER.bit());
    }

    private static void tick(long ms) {
        SystemClock.now += ms;
        EzDailies.tick(false);
    }

    private static String command(int step, int options) {
        String config = EzDailies.config();
        check(config != null, "missing command for " + step + " at " + EzDailies.status());
        String[] fields = config.split("\\|");
        check(fields[0].equals("D1") && Integer.parseInt(fields[2]) == step
                && Integer.parseInt(fields[3]) == options, "unexpected command " + config);
        return fields[1];
    }

    private static void reply(String id, String phase, String text) {
        EzDailies.publish("{\"token\":\""+id+"\",\"step\":6,\"phase\":\""+phase+"\",\"message\":\""+text+"\"}");
    }

    private static void defaults() {
        reset();
        check(EzDailies.leaderBattles() == 1, "existing profiles train once");
        EzDailies.start(LEADER.bit());
        tick(0);
        reply(command(6, 0), "done", "Trained");
        tick(0);
        check(!EzDailies.running() && marked() && EzDailies.result(LEADER).equals("Trained"), "single battle as before");

        EzDailies.setLeaderBattles(999);
        Properties p = saved();
        EzDailies.read(new Properties());
        check(EzDailies.leaderBattles() == 1, "missing count resets to one");
        EzDailies.read(p);
        check(EzDailies.leaderBattles() == 999, "saved count round trip");
        EzDailies.startIncense();
        check(EzDailies.displayedLeaderBattles() == 999, "standalone incense leaves the daily battle count alone");
        EzDailies.stop();
        for (int n : new int[]{0, -1, 1000}) {
            try { EzDailies.setLeaderBattles(n); throw new AssertionError("accepted " + n); }
            catch (IllegalArgumentException expected) { check(EzDailies.leaderBattles() == 999, "invalid edit preserved count"); }
        }
        for (String n : new String[]{"", "-1", "0", "1.5", "1000", "999999999999"}) {
            p.setProperty("ezLeaderBattles", n);
            EzDailies.read(p);
            check(EzDailies.leaderBattles() == 1, "invalid saved count " + n);
        }
    }

    private static void regular() {
        reset();
        EzDailies.setLeaderBattles(3);
        EzDailies.start(LEADER.bit() | INCENSE.bit());
        EzDailies.setLeaderBattles(5);
        check(EzDailies.displayedLeaderBattles() == 3, "choice frozen at start");
        tick(0);
        String first = command(6, 0);
        reply(first, "running", "Battling");
        check(EzDailies.status().contains("1/3") && !marked(), "first battle progress");
        reply(first, "done", "Trained");
        reply(first, "done", "duplicate");
        tick(100);
        check(EzDailies.trainingRunning() && EzDailies.config() == null && !marked(), "hold between battles");
        Control.mapShown = false;
        tick(3000);
        check(EzDailies.config() == null && EzDailies.status().contains("waiting for the map"), "old screen still up");
        Control.mapShown = true;
        tick(0);
        String second = command(6, 0);
        reply(first, "done", "late");
        check(!first.equals(second) && command(6, 0).equals(second) && EzDailies.status().contains("2/3"), "ignore stale result");
        reply(second, "done", "Trained");
        tick(3000);
        String third = command(6, 0);
        check(!second.equals(third) && !marked() && EzDailies.status().contains("3/3"), "only the last can mark done");
        reply(third, "done", "Trained");
        check(marked() && EzDailies.result(LEADER).contains("3/3"), "complete the daily");
        tick(0);
        String incense = command(7, 0);
        reply(third, "done", "late");
        check(incense.equals(command(7, 0)), "later daily unaffected");
        EzDailies.stop();
        check(EzDailies.displayedLeaderBattles() == 5, "next-run choice retained");
        EzDailies.start(LEADER.bit() | INCENSE.bit());
        tick(0);
        check(EzDailies.result(LEADER).equals("Done earlier today"), "mixed checklist skips finished training");
        EzDailies.stop();
        EzDailies.start(LEADER.bit());
        tick(0);
        check(EzDailies.status().contains("1/5"), "explicit rerun starts from one");
        EzDailies.stop();
    }

    private static void background() {
        reset();
        EzDailies.setLeaderFast(true);
        EzDailies.setLeaderBattles(2);
        EzDailies.start(BUDDY.bit() | LEADER.bit());
        tick(0);
        String buddy = command(2, 15);
        EzDailies.publish("{\"token\":\""+buddy+"\",\"step\":2,\"phase\":\"skipped\"}");
        tick(0);
        reply(command(6, 1), "done", "Trained with Blanche (500 Stardust)");
        Control.mapShown = false;
        tick(3000);
        check(!marked(), "fast mode waits for all completions");
        reply(command(6, 1), "done", "Trained with Blanche (daily reward already claimed)");
        tick(0);
        check(!EzDailies.running() && marked() && EzDailies.result(LEADER).contains("500 Stardust")
                && EzDailies.result(LEADER).contains("2/2"), "first reward remains visible");
    }

    private static void incomplete() {
        for (String outcome : new String[]{"stop", "map timeout", "timeout", "skipped", "stopped", "error"}) {
            reset();
            EzDailies.setLeaderBattles(3);
            EzDailies.start(LEADER.bit());
            tick(0);
            String id = command(6, 0);
            reply(id, "done", "Trained");
            if (outcome.equals("stop")) EzDailies.stop();
            else if (outcome.equals("map timeout")) { Control.mapShown = false; tick(61000); }
            else {
                tick(3000);
                id = command(6, 0);
                if (outcome.equals("timeout")) tick(661000);
                else reply(id, outcome, "Unavailable");
            }
            reply(id, "done", "late");
            tick(3000);
            check(!EzDailies.running() && !marked() && EzDailies.config() == null
                    && EzDailies.result(LEADER).contains("1/3"), "partial progress on " + outcome);
        }
    }

    public static void main(String[] args) {
        defaults();
        regular();
        background();
        incomplete();
        System.out.println("PASS Team Leader training");
    }
}
