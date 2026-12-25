package dev.pgrazor;

import java.net.URI;
import org.json.JSONException;

public final class IPlateauDataTest {
    private static final long NOW = 1800000000000L;
    private static final String ID = "15476627317670202884";
    private static final String ROW = "{\"id\":\"" + ID + "\",\"pokemonId\":615,\"name\":\"Cryogonal\","
            + "\"expiresAt\":1800000300,\"lat\":45.125,\"lon\":-91.75}";

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static IPlateauData parse(String rows, String extra) throws JSONException {
        return new IPlateauData("{\"pokemon\":[" + rows + "]" + extra + "}", NOW);
    }

    public static void main(String[] args) throws Exception {
        IPlateauData feed = parse(ROW + "," + ROW + ",null", ",\"limited\":true,\"refreshSeconds\":2");
        check(feed.rows.size() == 1 && feed.limited && feed.refreshMs == 30000, "deduplicate and limit polling");
        IPlateauSession session = new IPlateauSession();
        long original = session.generation();
        check(!session.connected() && session.begin(original, 1000), "requires access");
        session.accept(feed, 1000);
        check(session.connected() && session.latest(30999) == feed, "enable monitor source");
        check(!session.begin(original, 30999) && session.latest(31000) == null, "expire before rechecking");
        check(session.pin(ID, NOW + 31000) == feed.rows.get(0), "pin still valid between refreshes");
        session.retryLater(429, 120000, 31000);
        check(session.pin(ID, NOW + 32000) == null, "no cached pins after a failed read");
        check(session.connected() && session.latest(32000) == null && !session.due(150999), "respect Retry-After");
        check(session.begin(original, 151000), "resume after backoff");
        session.accept(feed, 151000);
        session.disconnect(IPlateauSession.SIGN_IN);
        check(!session.connected() && session.latest(151001) == null && session.pin(ID, NOW) == null, "disable and clear on sign-out");
        check(!session.begin(original, 151001) && session.begin(session.generation(), 151001), "ignore queued refresh");
        IPlateauData.Spawn spawn = feed.rows.get(0);
        check(ID.equals(spawn.id) && spawn.dex == 615 && "Cryogonal".equals(spawn.name), "preserve full unsigned ID");
        check(spawn.lat == 45.125 && spawn.lon == -91.75 && spawn.expires == NOW + 300000, "coordinates and expiry");
        check(parse(ROW, ",\"stale\":true").rows.isEmpty(), "stale");
        check(parse("", ",\"refreshSeconds\":90").refreshMs == 90000, "longer server interval");
        check(parse(ROW.replace(ID, "18446744073709551615"), "").rows.size() == 1, "max uint64");
        for (String invalid : new String[]{ "0", "00", "-1", "1e4", "18446744073709551616", "map-marker" }) {
            check(parse(ROW.replace(ID, invalid), "").rows.isEmpty(), invalid);
        }
        for (String bad : new String[] { ROW.replace("\"" + ID + "\"", ID), ROW.replace("615", "1.5"),
                ROW.replace("1800000300", "1800000000"), ROW.replace("1800000300", "1800000300000"),
                ROW.replace("45.125", "null"), ROW.replace("-91.75", "181"), ROW.replace("615", "0") }) {
            check(parse(bad + "," + ROW, "").rows.size() == 1 && parse(bad, "").rows.isEmpty(), bad);
        }
        for (String error : new String[]{"<html>", "{\"error\":\"sign in\"}", "{\"pokemon\":{}}"}) {
            try { new IPlateauData(error, NOW); throw new AssertionError(error); }
            catch (JSONException expected) {}
        }
        check(IPlateauData.site(URI.create(IPlateauData.HUNDOS)), "monitor origin");
        check(!IPlateauData.site(URI.create(IPlateauData.SITE + ".example.org/")), "lookalike origin");
        URI monitor = URI.create(IPlateauData.SITE + "/list?sort=expiry");
        String mapLink = IPlateauData.SITE + "/id/pokemon/" + ID + "/17";
        String id = IPlateauData.monitorPin(monitor, URI.create(mapLink));
        check(ID.equals(id) && feed.find(id, NOW) == spawn, "monitor pin preserves the 20-digit encounter");
        check(feed.find(id, spawn.expires) == null, "expired record");
        check(feed.find("15476627317670202885", NOW) == null, "never substitute a nearby ID");
        check(IPlateauData.monitorPin(URI.create(IPlateauData.SITE + "/"), URI.create(mapLink)) == null, "world map navigation");
        check(IPlateauData.monitorPin(URI.create("https://example.org/list"), URI.create(mapLink)) == null, "foreign source");
        for (String bad : new String[]{ IPlateauData.SITE + "/", mapLink.replace(".ca", ".ca.example.org"),
                mapLink.replace("https:", "http:"), mapLink.replace(ID, "18446744073709551616"),
                mapLink.replace(ID, "0"), mapLink.replace("pokemon", "gym"), mapLink + "/next" }) {
            check(IPlateauData.monitorPin(monitor, URI.create(bad)) == null, bad);
        }
        String pin = "https://maps.google.com/maps/place/45.125,-91.75";
        String directions = "https://www.google.com/maps/dir/?api=1&destination=45.125%2C-91.75";
        for (String link : new String[] {pin, directions}) {
            double[] point = IPlateauData.destination(URI.create(link));
            check(point != null && point[0] == spawn.lat && point[1] == spawn.lon, link);
        }
        for (String bad : new String[] { pin.replace("https", "http"), pin.replace(".com", ".com.example.org"),
                pin.replace("45.125", "91"), pin.replace(".com", ".com:80"), pin + "/more",
                directions + "&destination=1,2", directions.replace("www.", "name@www.") }) {
            check(IPlateauData.destination(URI.create(bad)) == null, bad);
        }
    }
}
