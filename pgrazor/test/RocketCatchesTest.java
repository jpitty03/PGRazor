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

    static RocketCatches read(RocketLineups lineups, String key, long now) {
        return new RocketCatches(lineups.snapshot(), lineups.failing(), key, now);
    }

    static void entry(RocketCatches catches, int i, String name, int dex, boolean shiny) {
        RocketCatches.Entry entry = catches.entries.get(i);
        eq(name, entry.name); eq(dex, entry.dex); eq(shiny, entry.shiny);
    }

    static void catchesByOpponent(File dir) {
        RocketLineupsTest.Fake web = web();
        RocketLineups lineups = web.start(); lineups.refresh(dir);
        RocketCatches female = read(lineups, "t11f", web.now);
        eq("Water-type Female Grunt", female.opponent);
        eq("", female.message); eq(false, female.offline); eq(false, female.stale);
        eq(web.now, female.checked);
        eq(2, female.entries.size());
        entry(female, 0, "Mudkip", 258, false);
        entry(female, 1, "Krabby", 98, true);
        entry(read(lineups, "t11m", web.now), 0, "Magikarp", 129, true);
        entry(read(lineups, "t0m", web.now), 0, "Bulbasaur", 1, false);
        entry(read(lineups, "giovanni", web.now), 0, "Zekrom", 644, true);
        has(read(lineups, "arlo", web.now).message, "No catches");
        has(read(lineups, "t10m", web.now).message, "isn't in the lineup list");
        has(read(lineups, "", web.now).message, "hasn't identified");
    }

    static void namesSurviveMissingOrSharedIcons(File dir) {
        RocketLineupsTest.Fake web = web();
        web.body = LIST.replace(mon("Bulbasaur", 1, true, false),
            mon("Rattata", 19, true, true) + "," + mon("Alolan Rattata", 19, true, false)
                + "," + mon("Unknown", 1, true, false).replace("pm1.icon.png", ""));
        RocketLineups lineups = web.start(); lineups.refresh(dir);
        RocketCatches catches = read(lineups, "t0m", web.now);
        eq(3, catches.entries.size());
        entry(catches, 0, "Rattata", 19, true);
        entry(catches, 1, "Alolan Rattata", 19, false);
        entry(catches, 2, "Unknown", 0, false);
    }

    static void sameUpdateAsSmartBattling(File dir) {
        RocketLineupsTest.Fake web = web();
        RocketLineups lineups = web.start();
        lineups.refresh(dir);                                     // a stop is opened
        lineups.refresh(dir);                                     // Smart battling polls for the battle there
        eq(1, web.calls);
        has(lineups.config(), "/644."); entry(read(lineups, "giovanni", web.now), 0, "Zekrom", 644, true);
        web.body = ROTATED; web.etag = "b"; web.now += RocketLineups.REFRESH_MS;
        lineups.refresh(dir); lineups.refresh(dir);
        eq(2, web.calls);
        has(lineups.config(), "/249."); entry(read(lineups, "giovanni", web.now), 0, "Lugia", 249, true);
        lacks(lineups.config(), "/644."); eq(1, read(lineups, "giovanni", web.now).entries.size());
    }

    static void savedListStaysWhileOffline(File dir) {
        RocketLineupsTest.Fake web = web();
        long savedAt = web.now;
        web.start().refresh(dir);
        web.online = false; web.now += RocketLineupsTest.DAY; web.calls = 0;
        RocketLineups lineups = web.start();                      // restarted without a connection
        for (int stop = 0; stop < 50; stop++) {
            lineups.refresh(dir);
            RocketCatches result = read(lineups, "giovanni", web.now);
            entry(result, 0, "Zekrom", 644, true); eq(true, result.offline); eq(false, result.stale);
            eq(savedAt, result.checked);
            web.now += 1000;
        }
        eq(1, web.calls);
        web.online = true; web.now += RocketLineups.RETRY_MS;
        lineups.refresh(dir);
        eq(2, web.calls);
        RocketCatches back = read(lineups, "giovanni", web.now);
        entry(back, 0, "Zekrom", 644, true); eq(false, back.offline); eq(web.now, back.checked);
    }

    static void oldListIsMarked(File dir) {
        RocketLineupsTest.Fake web = web();
        RocketLineups lineups = web.start(); lineups.refresh(dir);
        web.online = false; web.now += 8 * RocketLineupsTest.DAY; lineups.refresh(dir);
        RocketCatches result = read(lineups, "giovanni", web.now);
        eq(true, result.stale); entry(result, 0, "Zekrom", 644, true); eq(true, result.offline);
        eq("", lineups.config());                                 // Smart battling does not use it any more
    }

    static void withoutAnyList(File dir) {
        RocketLineupsTest.Fake web = web(); web.online = false;
        List<Runnable> queued = new ArrayList<>();
        RocketLineups lineups = new RocketLineups(web, () -> web.now, queued::add);
        lineups.refresh(dir);
        has(read(lineups, "giovanni", web.now).message, "Loading");
        queued.remove(0).run();
        has(read(lineups, "giovanni", web.now).message, "Couldn't load");
        web.online = true; web.now += RocketLineups.RETRY_MS; lineups.refresh(dir);
        queued.remove(0).run();                                   // the open dialog reads this on its next tick
        entry(read(lineups, "giovanni", web.now), 0, "Zekrom", 644, true);
    }

    public static void main(String[] args) throws Exception {
        RocketLineupsTest.inTemp(RocketCatchesTest::catchesByOpponent);
        RocketLineupsTest.inTemp(RocketCatchesTest::namesSurviveMissingOrSharedIcons);
        RocketLineupsTest.inTemp(RocketCatchesTest::sameUpdateAsSmartBattling);
        RocketLineupsTest.inTemp(RocketCatchesTest::savedListStaysWhileOffline);
        RocketLineupsTest.inTemp(RocketCatchesTest::oldListIsMarked);
        RocketLineupsTest.inTemp(RocketCatchesTest::withoutAnyList);
        System.out.println("RocketCatches: " + checks + " checks passed");
    }
}
