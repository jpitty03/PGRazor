package dev.pgrazor;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** What the stop details say, from the same RocketLineups that Smart battling uses; no network. */
public final class RocketCatchesTest {
    static int checks;
    static void eq(Object expected, Object actual) { checks++; if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual); }
    static void has(String text, String part) { checks++; if (!text.contains(part)) throw new AssertionError(part + " missing in: " + text); }
    static void lacks(String text, String part) { checks++; if (text.contains(part)) throw new AssertionError(part + " found in: " + text); }

    static String mon(String name, int dex, boolean catchable, boolean shiny) {
        return "{\"name\":\"" + name + "\",\"image\":\"https://x/pm" + dex + ".icon.png\",\"types\":[\"water\"],\"isEncounter\":" + catchable + ",\"canBeShiny\":" + shiny + "}";
    }
    static final String LAST = mon("Gyarados", 130, false, false);
    static final String LIST = "[" + String.join(",",
        RocketLineupsTest.foe("Water-type Female Grunt", mon("Mudkip", 258, true, false) + "," + mon("Krabby", 98, true, false), mon("Krabby", 98, true, true), LAST),
        RocketLineupsTest.foe("Water-type Male Grunt", mon("Magikarp", 129, true, true), LAST, LAST),
        RocketLineupsTest.foe("Male Grunt", mon("Bulbasaur", 1, true, false), LAST, LAST),
        RocketLineupsTest.foe("Arlo", LAST, LAST, LAST),
        RocketLineupsTest.foe("Giovanni", mon("Persian", 53, false, false), LAST, mon("Zekrom", 644, true, true))) + "]";
    static final String ROTATED = "[" + RocketLineupsTest.foe("Giovanni", mon("Persian", 53, false, false), LAST, mon("Lugia", 249, true, true)) + "]";

    static RocketLineupsTest.Fake web() { RocketLineupsTest.Fake web = new RocketLineupsTest.Fake(); web.body = LIST; return web; }

    static void wording(File dir) {
        RocketLineupsTest.Fake web = web();
        RocketLineups lineups = web.start(); lineups.refresh(dir);
        String female = RocketCatches.text(lineups, "t11f", web.now);
        has(female, "Water-type Female Grunt (you get one):\nMudkip, Krabby ✨\n✨ can be shiny");
        lacks(female, "Gyarados"); lacks(female, "Magikarp"); lacks(female, "Offline"); lacks(female, "Old list");
        has(RocketCatches.text(lineups, "t11m", web.now), "Water-type Male Grunt:\nMagikarp ✨");
        lacks(RocketCatches.text(lineups, "t0m", web.now), "shiny");
        has(RocketCatches.text(lineups, "giovanni", web.now), "Giovanni:\nZekrom ✨");
        has(RocketCatches.text(lineups, "arlo", web.now), "none listed");
        has(RocketCatches.text(lineups, "t10m", web.now), "isn't in the lineup list");
        has(RocketCatches.text(lineups, "", web.now), "unknown");
    }

    static void sameUpdateAsSmartBattling(File dir) {
        RocketLineupsTest.Fake web = web();
        RocketLineups lineups = web.start();
        lineups.refresh(dir);                                     // a stop is opened
        lineups.refresh(dir);                                     // Smart battling polls for the battle there
        eq(1, web.calls);
        has(lineups.config(), "/644."); has(RocketCatches.text(lineups, "giovanni", web.now), "Zekrom");
        web.body = ROTATED; web.etag = "b"; web.now += RocketLineups.REFRESH_MS;
        lineups.refresh(dir); lineups.refresh(dir);
        eq(2, web.calls);
        has(lineups.config(), "/249."); has(RocketCatches.text(lineups, "giovanni", web.now), "Lugia");
        lacks(lineups.config(), "/644."); lacks(RocketCatches.text(lineups, "giovanni", web.now), "Zekrom");
    }

    static void savedListStaysWhileOffline(File dir) {
        RocketLineupsTest.Fake web = web();
        web.start().refresh(dir);
        web.online = false; web.now += RocketLineupsTest.DAY; web.calls = 0;
        RocketLineups lineups = web.start();                      // restarted without a connection
        for (int stop = 0; stop < 50; stop++) {
            lineups.refresh(dir);
            String text = RocketCatches.text(lineups, "giovanni", web.now);
            has(text, "Zekrom ✨"); has(text, "Offline: couldn't check"); lacks(text, "Old list");
            web.now += 1000;
        }
        eq(1, web.calls);
        web.online = true; web.now += RocketLineups.RETRY_MS;
        lineups.refresh(dir);
        eq(2, web.calls);
        String back = RocketCatches.text(lineups, "giovanni", web.now);
        has(back, "Zekrom ✨"); lacks(back, "Offline");
    }

    static void oldListIsMarked(File dir) {
        RocketLineupsTest.Fake web = web();
        RocketLineups lineups = web.start(); lineups.refresh(dir);
        web.online = false; web.now += 8 * RocketLineupsTest.DAY; lineups.refresh(dir);
        String text = RocketCatches.text(lineups, "giovanni", web.now);
        eq(true, text.startsWith("Old list, probably wrong by now.")); has(text, "Zekrom"); has(text, "Offline");
        eq("", lineups.config());                                 // Smart battling does not use it any more
    }

    static void withoutAnyList(File dir) {
        RocketLineupsTest.Fake web = web(); web.online = false;
        List<Runnable> queued = new ArrayList<>();
        RocketLineups lineups = new RocketLineups(web, () -> web.now, queued::add);
        lineups.refresh(dir);
        has(RocketCatches.text(lineups, "giovanni", web.now), "loading");
        queued.remove(0).run();
        has(RocketCatches.text(lineups, "giovanni", web.now), "couldn't load");
        web.online = true; web.now += RocketLineups.RETRY_MS; lineups.refresh(dir);
        queued.remove(0).run();                                   // the open dialog reads this on its next tick
        has(RocketCatches.text(lineups, "giovanni", web.now), "Zekrom");
    }

    public static void main(String[] args) throws Exception {
        RocketLineupsTest.inTemp(RocketCatchesTest::wording);
        RocketLineupsTest.inTemp(RocketCatchesTest::sameUpdateAsSmartBattling);
        RocketLineupsTest.inTemp(RocketCatchesTest::savedListStaysWhileOffline);
        RocketLineupsTest.inTemp(RocketCatchesTest::oldListIsMarked);
        RocketLineupsTest.inTemp(RocketCatchesTest::withoutAnyList);
        System.out.println("RocketCatches: " + checks + " checks passed");
    }
}
