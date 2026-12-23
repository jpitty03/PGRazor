package dev.pgrazor;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

/** Offline RocketLineups checks with a ScrapedDuck-shaped fixture, a fake source and a fake clock; no network. */
public final class RocketLineupsTest {
    static int checks;
    static void eq(Object expected, Object actual) {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
    static String mon(int dex, String form, String... types) {
        StringBuilder t = new StringBuilder();
        for (String type : types) t.append(t.length() == 0 ? "\"" : ",\"").append(type).append('"');
        return "{\"name\":\"n" + dex + "\",\"image\":\"https://x/pm" + dex + form + ".icon.png\",\"types\":[" + t + "],\"isEncounter\":" + (dex == 104)
            + ",\"canBeShiny\":" + (dex == 104) + "}";
    }
    static String foe(String name, String a, String b, String c) {
        return "{\"name\":\"" + name + "\",\"firstPokemon\":[" + a + "],\"secondPokemon\":[" + b + "],\"thirdPokemon\":[" + c + "]}";
    }
    static String same(String name) { String m = mon(1, "", "grass"); return foe(name, m, m, m); }

    static final long DAY = 24L * 60 * 60 * 1000, START = 1_796_263_200_000L;
    static final String CLIFF = foe("Cliff", mon(104, "", "ground"), mon(143, "", "normal") + "," + mon(110, ".fGALARIAN", "poison", "fairy"), mon(248, "", "rock", "dark"));
    static final String CLIFF_CONFIG = "cliff:104.5/143.1,110.4.18/248.6.17";

    /** ScrapedDuck as the app sees it: a body with an ETag, "not modified" for that ETag, or no connection. */
    static final class Fake implements RocketLineups.Source {
        String body = "[" + CLIFF + "]", etag = "a"; boolean online = true; int calls; long now = START;
        @Override public RaidLineup.Fetched get(String url, String known) throws Exception {
            calls++;
            if (!online) throw new java.io.IOException("offline");
            return known.equals(etag) ? new RaidLineup.Fetched(null, etag, true) : new RaidLineup.Fetched(body, etag, false);
        }
        RocketLineups start() { return new RocketLineups(this, () -> now, Runnable::run); }
    }

    static String config(String json) throws Exception {
        Fake web = new Fake(); web.body = json;
        File dir = Files.createTempDirectory("rocket-lineups").toFile();
        RocketLineups lineups = web.start();
        lineups.refresh(dir);
        clean(dir);
        return lineups.config();
    }
    static void clean(File dir) { File[] files = dir.listFiles(); if (files != null) for (File f : files) f.delete(); dir.delete(); }

    static void parsing() throws Exception {
        eq(CLIFF_CONFIG, config("[" + CLIFF + "]"));
        String one = ":1.12/1.12/1.12";
        eq("giovanni" + one + ";sierra" + one + ";t9m" + one + ";t11f" + one + ";t0m" + one + ";decoyf" + one,
            config("[" + String.join(",", same("Giovanni"), same("Sierra"), same("Steel-type Male Grunt"), same("Water-type Female Grunt"),
                same("Male Grunt"), same("Decoy Female Grunt"), same("Cosmic-type Male Grunt"), same("Jessie")) + "]"));
        // An opponent that cannot be read completely is left out, and a repeated one counts once.
        String broken = foe("Arlo", mon(88, "", "poison"), mon(208, "", "plasma"), mon(65, "", "psychic"));
        String empty = foe("Sierra", mon(674, "", "fighting"), "", mon(350, "", "water"));
        eq(CLIFF_CONFIG, config("[" + CLIFF + "," + broken + "," + empty + "," + CLIFF + "]"));
        for (String bad : new String[] {"[]", "[" + broken + "]", "{}", "404: Not Found"}) eq("", config(bad));
    }

    static void options(File dir) {
        Fake web = new Fake();
        RocketLineups lineups = web.start();
        eq(true, lineups.snapshot() == null);
        lineups.refresh(dir);
        List<List<RocketLineups.Option>> cliff = lineups.snapshot().opponents.get("Cliff");
        eq(3, cliff.size());
        eq("n104", cliff.get(0).get(0).name); eq(true, cliff.get(0).get(0).catchable); eq(true, cliff.get(0).get(0).shiny);
        eq(false, cliff.get(1).get(1).catchable);
    }

    static void runningSessionLosesConnection(File dir) {
        Fake web = new Fake();
        RocketLineups lineups = web.start();
        lineups.refresh(dir);
        web.online = false;
        web.now = START + 7 * DAY; lineups.refresh(dir);
        eq(CLIFF_CONFIG, lineups.config());
        web.now++;
        eq("", lineups.config());                                // no new download needed for it to run out
        web.now = START + 30 * DAY; lineups.refresh(dir);
        eq("", lineups.config());                                // a failed refresh does not make it younger
        eq(START, lineups.snapshot().confirmedMs);
        web.online = true; web.body = "[" + same("Cliff") + "]"; web.etag = "b";
        web.now += DAY; lineups.refresh(dir);
        eq("cliff:1.12/1.12/1.12", lineups.config());
    }

    static void coldStartWithSavedFile(File dir) {
        Fake web = new Fake();
        web.start().refresh(dir);
        web.online = false;
        web.now = START + DAY;
        RocketLineups recent = web.start(); recent.refresh(dir);
        eq(CLIFF_CONFIG, recent.config());
        web.now = START + 8 * DAY;
        RocketLineups old = web.start(); old.refresh(dir);
        eq("", old.config());
        web.online = true; web.now += DAY; old.refresh(dir);      // "not modified" makes the old file current again
        eq(CLIFF_CONFIG, old.config());
    }

    static void notModifiedIsSavedAsConfirmation(File dir) {
        Fake web = new Fake();
        RocketLineups lineups = web.start();
        lineups.refresh(dir);
        web.now = START + 6 * DAY; lineups.refresh(dir);          // 304
        eq(START + 6 * DAY, lineups.snapshot().confirmedMs);
        web.online = false; web.now = START + 12 * DAY;
        eq(CLIFF_CONFIG, lineups.config());
        RocketLineups restarted = web.start(); restarted.refresh(dir);
        eq(CLIFF_CONFIG, restarted.config());
        web.now = START + 14 * DAY;
        eq("", restarted.config());
    }

    static void unusableAnswersAndFiles(File dir) throws Exception {
        Fake web = new Fake();
        RocketLineups lineups = web.start();
        lineups.refresh(dir);
        web.body = "[]"; web.etag = "b"; web.now = START + DAY; lineups.refresh(dir);
        eq(CLIFF_CONFIG, lineups.config()); eq(START, lineups.snapshot().confirmedMs);
        web.now = START - DAY;                                    // confirmed in the future: the clock is wrong
        eq("", lineups.config());
        File[] files = dir.listFiles(); eq(1, files.length);
        Files.write(files[0].toPath(), "{\"lineups\":\"[]\"".getBytes("UTF-8"));
        web = new Fake();
        RocketLineups restarted = web.start(); restarted.refresh(dir);
        eq(CLIFF_CONFIG, restarted.config());
    }

    static void asksOnlyWhenDue(File dir) {
        Fake web = new Fake();
        RocketLineups lineups = web.start();
        lineups.refresh(dir); lineups.refresh(dir);
        web.now += RocketLineups.REFRESH_MS - 1; lineups.refresh(dir);
        eq(1, web.calls);
        web.online = false; web.now++; lineups.refresh(dir);
        eq(2, web.calls);
        web.now += RocketLineups.RETRY_MS - 1; lineups.refresh(dir);
        eq(2, web.calls);
        web.now++; lineups.refresh(dir);                          // soon after a failure
        eq(3, web.calls);
        web.now += RocketLineups.RETRY_MS; lineups.refresh(dir);  // then less and less often
        eq(3, web.calls);
        web.now += RocketLineups.RETRY_MS; lineups.refresh(dir);
        eq(4, web.calls);
        for (int i = 0; i < 100; i++) { web.now += RocketLineups.REFRESH_MS; lineups.refresh(dir); }
        eq(104, web.calls);                                       // but never less often than when it works
    }

    interface Check { void run(File dir) throws Exception; }
    static void inTemp(Check check) throws Exception {
        File dir = Files.createTempDirectory("rocket-lineups").toFile();
        try { check.run(dir); } finally { clean(dir); }
    }

    public static void main(String[] args) throws Exception {
        parsing();
        inTemp(RocketLineupsTest::options);
        inTemp(RocketLineupsTest::runningSessionLosesConnection);
        inTemp(RocketLineupsTest::coldStartWithSavedFile);
        inTemp(RocketLineupsTest::notModifiedIsSavedAsConfirmation);
        inTemp(RocketLineupsTest::unusableAnswersAndFiles);
        inTemp(RocketLineupsTest::asksOnlyWhenDue);
        System.out.println("RocketLineups: " + checks + " checks passed");
    }
}
