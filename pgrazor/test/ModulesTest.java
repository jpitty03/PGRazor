package dev.pgrazor;

import org.json.*;

public final class ModulesTest {
    static void check(boolean condition) { if (!condition) throw new AssertionError(); }

    private static void persistence(ModuleCatalog catalog, ModuleCatalog feedsOnly) {
        ModuleCatalog.Session<String> session = new ModuleCatalog.Session<>();
        long hour = ModuleCatalog.Session.LIFETIME_MS;
        long renewal = hour - ModuleCatalog.Session.RENEW_EARLY_MS;
        check(renewal == 55 * 60_000L);
        check(session.due(0) == ModuleCatalog.Action.NONE);
        check(session.finish(session.begin(), catalog, 0));
        check(session.due(renewal) == ModuleCatalog.Action.NONE); // browsing alone opts into nothing
        session.choose(ModuleCatalog.Id.FEEDS, true);
        session.choose(ModuleCatalog.Id.PVP, true);
        int choices = session.selected();
        session = new ModuleCatalog.Session<>();
        session.restore(choices);
        check(!session.loaded() && session.installed() == null && session.offer() == null);
        check(session.due(0) == ModuleCatalog.Action.CHECK_ACCESS);
        int auth = session.begin();
        check(session.due(1) == ModuleCatalog.Action.NONE);
        check(session.finish(auth, catalog, 10));
        check(session.due(11) == ModuleCatalog.Action.RESTORE_PVP);
        int pack = session.beginDownload();
        check(session.due(12) == ModuleCatalog.Action.NONE);
        check(session.finishDownload(pack, "restored", 13));
        check(session.due(10 + renewal - 1) == ModuleCatalog.Action.NONE);
        check(session.due(10 + renewal) == ModuleCatalog.Action.CHECK_ACCESS);
        long now = renewal + 11;
        check(session.finish(session.begin(), catalog, now));
        check("restored".equals(session.installed()) && !session.expired(10 + hour));
        check(session.due(now + renewal - 1) == ModuleCatalog.Action.NONE);
        now += renewal;
        check(session.finish(session.begin(), null, now));
        session.failed(now, 0);
        check(session.due(now + 59_999) == ModuleCatalog.Action.NONE);
        check(session.due(now + 60_000) == ModuleCatalog.Action.CHECK_ACCESS);
        session.failed(now + 60_000, 0);
        check(session.due(now + 179_999) == ModuleCatalog.Action.NONE);
        check(session.due(now + 180_000) == ModuleCatalog.Action.CHECK_ACCESS);
        session.failed(now + 180_000, 240_000);
        check(session.expired(now + 300_000));
        session.expire();
        check(!session.loaded() && session.installed() == null && session.selected() == choices);
        check(session.due(now + 419_999) == ModuleCatalog.Action.NONE);
        check(session.due(now + 420_000) == ModuleCatalog.Action.CHECK_ACCESS);
        check(session.finish(session.begin(), catalog, now + 420_000));
        int cancelled = session.beginDownload();
        session.choose(ModuleCatalog.Id.PVP, false);
        session.removePvp();
        check(!session.finishDownload(cancelled, "cancelled", now + 420_001));
        check(session.due(now + 420_002) == ModuleCatalog.Action.NONE);
        check(session.selected() == ModuleCatalog.Id.FEEDS.bit);
        session.choose(ModuleCatalog.Id.PVP, true);
        check(session.finish(session.begin(), feedsOnly, now + 420_003));
        check(!session.wants(ModuleCatalog.Id.PVP) && session.wants(ModuleCatalog.Id.FEEDS));
        int signedOut = session.begin();
        session.clear();
        check(!session.finish(signedOut, catalog, now + 420_004));
        check(session.selected() == 0 && session.due(Long.MAX_VALUE) == ModuleCatalog.Action.NONE);
        session.restore(128);
        check(session.selected() == 0);
    }

    private static void independentRemoval(ModuleCatalog both) {
        ModuleCatalog.Session<String> session = new ModuleCatalog.Session<>();
        check(session.finish(session.begin(), both, 0));
        session.choose(ModuleCatalog.Id.FEEDS, true);
        session.choose(ModuleCatalog.Id.PVP, true);
        check(session.finishDownload(session.beginDownload(), "analyzer", 1));

        // A late refresh must not restore the feed bundle after its trash action.
        int refresh = session.begin();
        session.choose(ModuleCatalog.Id.FEEDS, false);
        check(session.finish(refresh, both, 2));
        check(session.selected() == ModuleCatalog.Id.PVP.bit);
        check("analyzer".equals(session.installed()));
        check(session.version(ModuleCatalog.Id.FEEDS) != null); // still available to enable

        session.choose(ModuleCatalog.Id.FEEDS, true);
        session.choose(ModuleCatalog.Id.PVP, false);
        session.removePvp();
        check(session.installed() == null && session.offer() != null);
        check(session.selected() == ModuleCatalog.Id.FEEDS.bit);
        check(session.due(3) == ModuleCatalog.Action.NONE);
        session.choose(ModuleCatalog.Id.FEEDS, false);
        check(session.selected() == 0 && session.due(Long.MAX_VALUE) == ModuleCatalog.Action.NONE);
    }

    // Coin Bag is a server grant with no download: it survives restarts as a choice and
    // is dropped when a fresh catalog stops offering it.
    private static void coinBag() throws Exception {
        JSONObject coin = new JSONObject().put("id", "coinbag").put("api", 1)
            .put("version", "1.0.0").put("min_app", "0.3.35");
        ModuleCatalog offered = ModuleCatalog.parse(new JSONObject().put("api", 1)
            .put("modules", new JSONArray().put(coin)).toString(), "v0.3.35");
        check("1.0.0".equals(offered.versions.get(ModuleCatalog.Id.COINBAG)) && offered.pvp == null);
        ModuleCatalog none = ModuleCatalog.parse(new JSONObject().put("api", 1)
            .put("modules", new JSONArray()).toString(), "v0.3.35");
        ModuleCatalog.Session<String> session = new ModuleCatalog.Session<>();
        session.restore(ModuleCatalog.Id.COINBAG.bit | 128);
        check(session.selected() == ModuleCatalog.Id.COINBAG.bit);
        check(session.due(0) == ModuleCatalog.Action.CHECK_ACCESS);
        check(session.finish(session.begin(), offered, 1) && session.wants(ModuleCatalog.Id.COINBAG));
        check(session.due(2) == ModuleCatalog.Action.NONE);
        check(session.finish(session.begin(), none, 3) && !session.wants(ModuleCatalog.Id.COINBAG));
    }

    public static void main(String[] args) throws Exception {
        if (args.length >= 1) {
            String reply = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(args[0])), "UTF-8");
            ModuleCatalog catalog = ModuleCatalog.parse(reply, "v0.3.35-modules.1");
            check("1.0.0".equals(catalog.versions.get(ModuleCatalog.Id.FEEDS)));
            check("1.0.0".equals(catalog.versions.get(ModuleCatalog.Id.PVP)));
            check(ModuleCatalog.parse(reply, "v0.3.34").versions.isEmpty());
            if (args.length == 2) {
                String data = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(args[1])), "UTF-8");
                check(catalog.pvp.verify(data).getJSONArray("chart").length() == 18);
            }
        }
        JSONObject item = new JSONObject().put("id", "feeds").put("api", 1)
            .put("version", "1.0.0").put("min_app", "0.3.35");
        JSONArray modules = new JSONArray().put(item);
        JSONObject root = new JSONObject().put("api", 1).put("modules", modules);
        ModuleCatalog feeds = ModuleCatalog.parse(root.toString(), "v0.3.35-preview");
        check(feeds.versions.size() == 1);
        ModuleCatalog.Session<String> session = new ModuleCatalog.Session<>();
        int signedOut = session.begin();
        session.clear();
        int current = session.begin();
        check(!session.finish(signedOut, feeds, 1) && session.loading() && !session.loaded());
        check(session.finish(current, feeds, 10) && !session.loading());
        check("1.0.0".equals(session.version(ModuleCatalog.Id.FEEDS)));
        check(!session.finish(current, null, 11));
        // A network failure must not extend a previous grant.
        check(session.finish(session.begin(), null, 20));
        check(!session.expired(10 + ModuleCatalog.Session.LIFETIME_MS - 1));
        check(session.expired(10 + ModuleCatalog.Session.LIFETIME_MS));
        session.clear();
        check(!session.loaded() && session.version(ModuleCatalog.Id.FEEDS) == null);
        check(ModuleCatalog.parse(root.toString(), "v0.3.9").versions.isEmpty());
        item.put("api", 2);
        check(ModuleCatalog.parse(root.toString(), "v0.4.0").versions.isEmpty());
        item.put("api", 1).put("id", "unknown");
        check(ModuleCatalog.parse(root.toString(), "v0.4.0").versions.isEmpty());
        item.put("id", "pvp");
        ModuleCatalog pvp = ModuleCatalog.parse(root.toString(), "v0.3.35");
        check(session.finish(session.begin(), feeds, 100));
        check(session.finish(session.begin(), pvp, 200));
        check(session.version(ModuleCatalog.Id.FEEDS) == null && "1.0.0".equals(session.version(ModuleCatalog.Id.PVP)));
        check(session.offer() == null && session.installed() == null);
        String rules = "{\"api\":1,\"id\":\"pvp\",\"version\":\"1.0.0\"}";
        StringBuilder hash = new StringBuilder();
        for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(rules.getBytes("UTF-8")))
            hash.append(String.format("%02x", b & 255));
        item.put("sha256", hash.toString());
        ModuleCatalog ready = ModuleCatalog.parse(root.toString(), "v0.3.35");
        ModuleCatalog both = ModuleCatalog.parse(new JSONObject().put("api", 1).put("modules",
            new JSONArray().put(item).put(new JSONObject(item.toString()).put("id", "feeds"))).toString(), "v0.3.35");
        persistence(both, feeds);
        independentRemoval(both);
        check(ready.pvp.cached(null) == null && ready.pvp.cached("") == null);
        check(ready.pvp.cached(rules) != null && ready.pvp.cached(rules + " ") == null);
        check(session.finish(session.begin(), ready, 300));
        check(session.offer().verify(rules).getString("id").equals("pvp"));
        try {
            session.offer().verify(rules + " ");
            throw new AssertionError("Tampered rules accepted");
        } catch (IllegalArgumentException expected) {}
        try {
            new ModuleCatalog.PvpDownload("2.0.0", hash.toString()).verify(rules);
            throw new AssertionError("Wrong version accepted");
        } catch (IllegalArgumentException expected) {}
        int cancelled = session.beginDownload();
        session.removePvp();
        check(!session.finishDownload(cancelled, "old", 301) && session.installed() == null);
        int pending = session.beginDownload();
        session.clear();
        check(session.finish(session.begin(), ready, 310));
        int fresh = session.beginDownload();
        check(!session.finishDownload(pending, "old", 311) && session.downloading());
        check(session.finishDownload(fresh, null, 312) && session.installed() == null);
        check(session.finishDownload(session.beginDownload(), "preview", 313));
        check(session.finish(session.begin(), ready, 314) && "preview".equals(session.installed()));
        try {
            session.beginDownload();
            throw new AssertionError("Duplicate download started");
        } catch (IllegalStateException expected) {}
        item.put("sha256", new StringBuilder(hash).reverse().toString());
        check(session.finish(session.begin(), ModuleCatalog.parse(root.toString(), "v0.3.35"), 315));
        check(session.installed() == null);
        check(session.finishDownload(session.beginDownload(), "updated", 316));
        check(session.finish(session.begin(), feeds, 317) && session.installed() == null && session.offer() == null);
        check(session.finish(session.begin(), ready, 318));
        check(!session.finishDownload(session.beginDownload(), "late", 318 + ModuleCatalog.Session.LIFETIME_MS));
        check(session.installed() == null);
        modules.put(item);
        try {
            ModuleCatalog.parse(root.toString(), "v0.3.35");
            throw new AssertionError("Duplicate ID accepted");
        } catch (IllegalArgumentException expected) {}
        coinBag();
        check(SharingPolicy.accepts(false, "encounter", "wild", "18446744073709551615"));
        for (String id : new String[]{"0", "", "pokemon:4", "18446744073709551616", "foo"})
            check(!SharingPolicy.accepts(false, "encounter", "wild", id));
        for (String type : new String[]{"feed", "catch", "raid", "pos", "snapshot"})
            check(!SharingPolicy.accepts(false, type, "wild", "5"));
        check(!SharingPolicy.accepts(false, "encounter", "reward", "5"));
        check(!SharingPolicy.accepts(true, "feed", "wild", "5"));
        check(SharingPolicy.accepts(true, "pos", "", ""));
    }
}
