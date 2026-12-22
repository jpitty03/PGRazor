package dev.pgrazor;

import java.util.Arrays;
import org.json.JSONException;
import org.json.JSONObject;

/** Medal steps, their order, and the missing species. */
public final class MedalPlanTest {
    private static void expect(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void same(Object want, Object got) { expect(want.equals(got), "expected " + want + " but got " + got); }
    private static String medal(String name, int rank, String goals) { return "{\"id\":1,\"name\":\"Badge" + name + "\",\"rank\":" + rank + ",\"goals\":[" + goals + "]}"; }
    private static MedalPlan plan(String stats, String dex, String... medals) throws JSONException {
        return MedalPlan.of(new JSONObject("{\"token\":1,\"stats\":{" + stats + "},\"medals\":[" + String.join(",", medals) + "],\"dex\":\"" + dex + "\"}"));
    }
    private static String zeros(int n) { char[] c = new char[n]; Arrays.fill(c, '0'); return new String(c); }

    public static void main(String[] args) throws Exception {
        String four = "10,100,1000,10000";
        MedalPlan p = plan("\"KmWalked\":950.5,\"NumPokemonCaptured\":12000,\"NumRaidBattleWon\":15,\"TotalDefendedMs\":7200000", "3170f",
            medal("RaidBattleWon", 1, four), medal("CaptureTotal", 4, four), medal("GreatLeague", 0, four), medal("TravelKm", 2, four), medal("HoursDefended", 0, four), medal("NewThing", 0, "5"), medal("NoGoals", 0, ""));
        StringBuilder order = new StringBuilder();
        for (MedalPlan.Medal m : p.medals) order.append(m.title).append(',');
        // Unknown medals keep their order after the known ones; the finished one is last, the one without goals is left out.
        same("Jogger,Gym Leader,Champion,Great League,New thing,Collector,", order.toString());
        same("950 of 1,000 km walked · 50 to Gold", p.medals.get(0).line()); same("Silver", p.medals.get(0).step());
        same("2 of 10 hours in gyms · 8 to Bronze", p.medals.get(1).line());
        same("Bronze at 10 battles won", p.medals.get(3).line());
        expect(p.medals.get(5).done() && p.medals.get(5).line().equals("12,000 Pokémon caught"), "finished medal");
        same(1, p.done());

        // Without the game's rank the number decides.
        same(2, plan("\"NumTrades\":100", "0", medal("Trading", -1, four)).medals.get(0).rank);
        // Types: with and without the empty first number.
        StringBuilder types = new StringBuilder(); for (int i = 1; i <= 18; i++) types.append(i > 1 ? "," : "").append(i);
        for (String list : new String[]{types.toString(), "0," + types}) {
            MedalPlan t = plan("\"NumPokemonCaughtByType\":[" + list + "]", "0", medal("TypeNormal", 0, four), medal("TypeFairy", 1, four));
            same(18.0, t.medals.get(0).title.equals("Fairy type") ? t.medals.get(0).value : t.medals.get(1).value);
            same(1.0, t.medals.get(0).title.equals("Normal type") ? t.medals.get(0).value : t.medals.get(1).value);
        }

        // The Pokédex: 1 caught, 2 seen, 3 caught and shiny, 4 new, 5 all.
        same(3, p.caughtTotal()); expect(p.caught(1) && !p.caught(2) && p.seen(2) && !p.seen(4) && p.caught(5) && !p.caught(6), "species");
        same(Arrays.asList(2, 4), p.missing(0)); same(0, p.missing(3).size());
        same(MedalPlan.Way.EVOLVE, MedalPlan.Way.of(2)); same(MedalPlan.Way.WILD, MedalPlan.Way.of(4)); same(MedalPlan.Way.SPECIAL, MedalPlan.Way.of(150));
        MedalPlan full = plan("", zeros(1025), medal("PokedexEntriesGen8A", 0, "7"));
        int all = 0, byWay = 0;
        for (int i = 0; i < MedalPlan.REGIONS.length; i++) { same(MedalPlan.size(i), full.missing(i).size()); all += MedalPlan.size(i); }
        for (MedalPlan.Way way : MedalPlan.Way.values()) byWay += full.missing(way).size();
        same(1023, all); same(1025, byWay);  // Meltan and Melmetal belong to no region
        same("0 of 7 Pokédex entries · 7 to next step", full.medals.get(0).line()); same("Hisui", full.medals.get(0).title);

        try { plan("", "xyz"); throw new AssertionError("bad Pokédex accepted"); } catch (JSONException expected) { }
        System.out.println("MedalPlan tests passed");
    }
}
