package dev.pgrazor;

/** Offline RocketLineups parser checks on a small ScrapedDuck-shaped fixture; no network. */
public final class RocketLineupsTest {
    static int checks;
    static void eq(Object expected, Object actual) {
        checks++;
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
    static String mon(int dex, String form, String... types) {
        StringBuilder t = new StringBuilder();
        for (String type : types) t.append(t.length() == 0 ? "\"" : ",\"").append(type).append('"');
        return "{\"name\":\"x\",\"image\":\"https://x/pm" + dex + form + ".icon.png\",\"types\":[" + t + "]}";
    }
    static String foe(String name, String a, String b, String c) {
        return "{\"name\":\"" + name + "\",\"firstPokemon\":[" + a + "],\"secondPokemon\":[" + b + "],\"thirdPokemon\":[" + c + "]}";
    }

    public static void main(String[] args) throws Exception {
        eq("giovanni", RocketLineups.key("Giovanni"));
        eq("sierra", RocketLineups.key("Sierra"));
        eq("t9m", RocketLineups.key("Steel-type Male Grunt"));
        eq("t11f", RocketLineups.key("Water-type Female Grunt"));
        eq("t0m", RocketLineups.key("Male Grunt"));
        eq("decoyf", RocketLineups.key("Decoy Female Grunt"));
        eq("", RocketLineups.key("Cosmic-type Male Grunt"));
        eq("", RocketLineups.key("Jessie"));

        String cliff = foe("Cliff", mon(104, "", "ground"), mon(143, "", "normal") + "," + mon(110, ".fGALARIAN", "poison", "fairy"), mon(248, "", "rock", "dark"));
        eq("cliff:104.5/143.1,110.4.18/248.6.17", RocketLineups.parse("[" + cliff + "]"));
        // An opponent that is unknown or cannot be read completely is left out, and a repeated one counts once.
        String broken = foe("Arlo", mon(88, "", "poison"), mon(208, "", "plasma"), mon(65, "", "psychic"));
        String empty = foe("Sierra", mon(674, "", "fighting"), "", mon(350, "", "water"));
        String giovanni = foe("Giovanni", mon(53, "", "normal"), mon(68, "", "fighting"), mon(644, "", "dragon", "electric"));
        eq("cliff:104.5/143.1,110.4.18/248.6.17;giovanni:53.1/68.2/644.16.13",
            RocketLineups.parse("[" + cliff + "," + broken + "," + empty + "," + cliff + "," + foe("Jessie", mon(1, "", "grass"), mon(1, "", "grass"), mon(1, "", "grass")) + "," + giovanni + "]"));
        for (String bad : new String[] {"[]", "[" + broken + "]", "{}", "404: Not Found"}) {
            boolean refused = false;
            try { RocketLineups.parse(bad); } catch (Exception expected) { refused = true; }
            eq(true, refused);
        }
        System.out.println("RocketLineups: " + checks + " checks passed");
    }
}
