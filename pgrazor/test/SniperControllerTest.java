package dev.pgrazor;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Properties;
import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic encounters, with no UI, account, network or native service. */
public final class SniperControllerTest {
    private static final SniperSharing run = new SniperSharing();
    private static final long NOW = 1_800_000_000_000L;

    private static Field field(String name) throws Exception {
        Field field = ShundoSniper.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(String name, Class<?>... types) throws Exception {
        Method method = ShundoSniper.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    private static void configure(String mode) {
        Properties settings = new Properties();
        settings.setProperty("shundoHunt", mode);
        settings.setProperty("shundoRank", "3");
        settings.setProperty("shundoCatchAll", "true");
        ShundoSniper.read(settings);
        Properties saved = new Properties();
        ShundoSniper.write(saved);
        check(mode.equals(saved.getProperty("shundoHunt")), "restore " + mode + " without falling back to Standard");
        check("3".equals(saved.getProperty("shundoRank")), "preserve the shared rank cap");
    }

    private static void offer(String id, int spread) throws Exception {
        method("add", SniperSharing.class, String.class, int.class, String.class, String.class,
                double.class, double.class, long.class, String.class, boolean.class, int.class)
                .invoke(null, run, "pokemon:" + id, 25, "Test", "Fixture", 1.0, 1.0, NOW + 600_000, null, true, spread);
    }

    // A null result means release, -1 means hold only for Shundo, otherwise hold for the given rank evidence.
    private static void encounter(ShundoSniper.Target target, int a, int d, int s, Integer expectedSpread) throws Exception {
        field("destination").set(null, target);
        method("beginCheck", long.class).invoke(null, NOW);
        JSONObject event = new JSONObject().put("request", field("request").getLong(null))
                .put("phase", "shiny").put("species", 25).put("shiny", true)
                .put("iv", new JSONArray().put(a).put(d).put(s));
        ShundoSniper.publish(event.toString());
        check(field("holding").getBoolean(null) == (expectedSpread != null), "unexpected hold for " + event);
        if (expectedSpread != null) {
            check(!field("go").getBoolean(null), "verification must not bypass cooldown");
            check(target.rankedSpread == expectedSpread, "keep only the verified league spread");
            ShundoSniper.publish(event.put("phase", "fled").toString());
        }
        check(field("target").get(null) == null, "release encounter");
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        configure("both-plus");
        run.accepted();
        field("session").set(null, run);
        field("speciesNames").set(null, new JSONObject());
        Map<String, ShundoSniper.Target> queue = (Map<String, ShundoSniper.Target>) field("candidates").get(null);
        method("readShared", SniperSharing.class, long.class).invoke(null, run, NOW);
        check(queue.size() == 1 && queue.containsKey("101"), "only perfect shared sightings can lead to a Shundo");
        offer("102", 0x0fe);
        offer("103", -1);
        offer("103", 0x0fe);
        offer("103", 0x0ef);
        offer("103", -1);
        check(queue.size() == 3 && queue.get("103").rankedSpread == 0x0fe,
                "rank evidence enriches one existing target and survives conflicting or missing reports");
        offer("104", 0x0fe);
        check(queue.size() == 4, "same hunt queues both ranked and unranked perfect reports");
        encounter(queue.get("101"), 15, 15, 15, -1);
        encounter(queue.get("102"), 0, 14, 15, null);
        encounter(queue.get("103"), 0, 15, 14, 0x0fe);
        encounter(queue.get("104"), 15, 15, 15, -1); // Ignore the conflicting 0/15/14 report.
        configure("both");
        offer("105", -1);
        check(queue.isEmpty(), "league-only hunts cannot accept unranked sightings");

        configure("standard");
        ShundoSniper.setMinIv(0, null);
        SniperAccess.changeFloor = true;
        method("readShared", SniperSharing.class, long.class).invoke(null, run, NOW);
        check(!queue.containsKey("100"), "a late shared page cannot restore a lead below the new minimum");
    }
}

final class LiveShare {
    static boolean ready() { return true; }
}

final class SniperAccess {
    static boolean changeFloor;
    static String readEncounters(android.content.Context ignored, String body) throws Exception {
        int floor = new JSONObject(body).getInt("min_iv");
        if (floor != (changeFloor ? 0 : 100)) throw new AssertionError("wrong minimum for shared sightings");
        if (changeFloor) ShundoSniper.setMinIv(100, null); // Standard changed during the request.
        return "{\"v\":1,\"rows\":[[101,25,0,1,1,1800000000,15,15,15],"
                + "[100,25,0,2,2,1800000000,14,15,15],[99,25,0,3,3,1800000000,16,14,15]]}";
    }
}
