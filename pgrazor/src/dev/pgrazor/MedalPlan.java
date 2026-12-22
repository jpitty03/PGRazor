package dev.pgrazor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The trainer's medals with what is left to the next step, and the Pokédex, from one answer of the game (trainer_progress.cpp). Pure Java. */
final class MedalPlan {
    /** What helps with a medal. OTHER has no task: other people, battles by hand, or time. */
    enum Help {
        AUTOPILOT("Autopilot"), WALK("Auto-walk"), RAID("Auto-Raid"), GYM("Auto Gym"), ROCKET("Auto Rocket"), MAX("Auto Max"), GIFTS("Send & Open Gifts"),
        FEED("Remote Gym Feeding"), EVOLVE("Mass Evolve"), TRADE("Trade"), DAILIES("EZ Button Dailies"), TRAINING("Training battles"), HUNTER("Pokédex Hunter"), OTHER("");
        final String label;
        Help(String label) { this.label = label; }
    }
    static final String[] RANKS = {"No medal", "Bronze", "Silver", "Gold", "Platinum"};
    static final String[] REGIONS = {"Kanto", "Johto", "Hoenn", "Sinnoh", "Unova", "Kalos", "Alola", "Galar", "Hisui", "Paldea"};
    private static final int[][] SPANS = {{1, 151}, {152, 251}, {252, 386}, {387, 493}, {494, 649}, {650, 721}, {722, 807}, {810, 898}, {899, 905}, {906, 1025}};
    private static final String[] TYPES = {"Normal", "Fighting", "Flying", "Poison", "Ground", "Rock", "Bug", "Ghost", "Steel", "Fire", "Water", "Grass", "Electric", "Psychic", "Ice", "Dragon", "Dark", "Fairy"};

    private static final class Kind {
        final String title, unit, stat; final Help help;
        Kind(String title, String unit, String stat, Help help) { this.title = title; this.unit = unit; this.stat = stat; this.help = help; }
    }
    /** By the game's name of the medal, without "Badge". A medal that is not here is shown under that name, without a number. */
    private static final Map<String, Kind> KINDS = new LinkedHashMap<>();
    private static void kind(String badge, String title, String unit, String stat, Help help) { KINDS.put(badge, new Kind(title, unit, stat, help)); }
    static {
        kind("TravelKm", "Jogger", "km walked", "KmWalked", Help.WALK);
        for (int i = 0; i < REGIONS.length; i++)
            kind(i == 0 ? "PokedexEntries" : "PokedexEntriesGen" + (i < 8 ? String.valueOf(i + 1) : i == 8 ? "8A" : "9"), REGIONS[i], "Pokédex entries", "dex" + i, Help.HUNTER);
        kind("CaptureTotal", "Collector", "Pokémon caught", "NumPokemonCaptured", Help.AUTOPILOT);
        kind("EvolvedTotal", "Scientist", "Pokémon evolved", "NumEvolutions", Help.EVOLVE);
        kind("HatchedTotal", "Breeder", "eggs hatched", "NumEggsHatched", Help.WALK);
        kind("PokestopsVisited", "Backpacker", "PokéStops spun", "PokeStopVisits", Help.AUTOPILOT);
        kind("UniquePokestops", "Sightseer", "different PokéStops", "UniquePokestopsVisited", Help.WALK);
        kind("BigMagikarp", "Fisher", "big Magikarp", "BigMagikarpCaught", Help.AUTOPILOT);
        kind("SmallRattata", "Youngster", "tiny Rattata", "SmallRattataCaught", Help.AUTOPILOT);
        kind("BattleAttackWon", "Battle Girl", "gym battles won", "NumBattleAttackWon", Help.GYM);
        kind("BattleTrainingWon", "Ace Trainer", "training battles", "NumBattleTrainingWon", Help.TRAINING);
        for (int i = 0; i < TYPES.length; i++) kind("Type" + TYPES[i], TYPES[i] + " type", TYPES[i] + " Pokémon caught", "type" + i, Help.AUTOPILOT);
        kind("RaidBattleWon", "Champion", "raids won", "NumRaidBattleWon", Help.RAID);
        kind("LegendaryBattleWon", "Battle Legend", "legendary raids won", "NumLegendaryBattleWon", Help.RAID);
        kind("BerriesFed", "Berry Master", "berries fed in gyms", "NumBerriesFed", Help.FEED);
        kind("HoursDefended", "Gym Leader", "hours in gyms", "TotalDefendedMs", Help.GYM);
        kind("ChallengeQuests", "Pokémon Ranger", "research tasks done", "NumChallengeQuestsCompleted", Help.DAILIES);
        kind("MaxLevelFriends", "Idol", "best friends", "NumMaxLevelFriends", Help.GIFTS);
        kind("Trading", "Gentleman", "trades", "NumTrades", Help.TRADE);
        kind("TradingDistance", "Pilot", "km of trades", "TradeAccumulatedDistanceKm", Help.TRADE);
        kind("GreatLeague", "Great League", "battles won", "", Help.OTHER);
        kind("UltraLeague", "Ultra League", "battles won", "", Help.OTHER);
        kind("MasterLeague", "Master League", "battles won", "", Help.OTHER);
        kind("Photobomb", "Cameraman", "surprise photos", "NumPhotobombSeen", Help.OTHER);
        kind("PokemonPurified", "Purifier", "Pokémon purified", "NumPokemonPurified", Help.DAILIES);
        kind("RocketGruntsDefeated", "Hero", "Rocket grunts beaten", "NumGruntsDefeated", Help.ROCKET);
        kind("RocketGiovanniDefeated", "Ultra Hero", "wins against Giovanni", "", Help.ROCKET);
        kind("BuddyBest", "Best Buddy", "best buddies", "NumBestBuddies", Help.DAILIES);
        kind("7DayStreaks", "Triathlete", "7-day streaks", "SevenDayStreaks", Help.DAILIES);
        kind("UniqueRaidBossesDefeated", "Rising Star", "different raid bosses", "UniqueRaidBossesDefeated", Help.RAID);
        kind("RaidsWithFriends", "Rising Star Duo", "raids won with friends", "RaidsWonWithFriends", Help.OTHER);
        kind("PokemonCaughtAtYourLures", "Picnicker", "Pokémon helped with your lures", "PokemonCaughtAtYourLures", Help.OTHER);
        kind("Wayfarer", "Wayfarer", "Wayfarer agreements", "NumWayfarerAgreement", Help.OTHER);
        kind("TotalMegaEvos", "Successor", "Mega Evolutions", "NumTotalMegaEvolutions", Help.DAILIES);
        kind("UniqueMegaEvos", "Mega Evolution Guru", "different Mega Evolutions", "NumUniqueMegaEvolutions", Help.DAILIES);
        kind("TrainersReferred", "Friend Finder", "trainers referred", "NumPlayersReferred", Help.OTHER);
        kind("PokestopsScanned", "PokéStop scans", "PokéStops scanned", "NumPokestopsArVideoScanned", Help.OTHER);
        kind("RouteAccepted", "Routes made", "routes accepted", "NumRoutesAccepted", Help.OTHER);
        kind("TotalRoutePlay", "Routes followed", "routes completed", "NumTotalRoutePlay", Help.WALK);
        kind("UniqueRoutePlay", "Different routes", "different routes completed", "NumUniqueRoutePlay", Help.WALK);
        kind("PartyChallengesCompleted", "Party challenges", "party challenges done", "NumPartyChallengesCompleted", Help.OTHER);
        kind("PartyBoostsContributed", "Party power", "party boosts", "NumPartyBoostsContributed", Help.OTHER);
        kind("BreadBattlesEntered", "Max Battles joined", "Max Battles joined", "NumBreadBattlesEntered", Help.MAX);
        kind("BreadBattlesWon", "Max Battles won", "Max Battles won", "NumBreadBattlesWon", Help.MAX);
        kind("BreadBattlesDoughWon", "Gigantamax battles won", "Gigantamax battles won", "NumBreadBattlesDoughWon", Help.OTHER);
        kind("CheckIns", "Check-ins", "check-ins", "NumCheckIns", Help.OTHER);
        kind("WorldwidePokemon", "Worldwide Pokémon", "Pokémon from far away", "NumWorldwidePokemonCaught", Help.OTHER);
        kind("Pikachu", "Pikachu Fan", "Pikachu caught", "", Help.AUTOPILOT);
        kind("Unown", "Unown", "Unown letters", "", Help.OTHER);
        kind("CaptureSmallPokemon", "XXS Pokémon", "XXS Pokémon caught", "", Help.AUTOPILOT);
        kind("CaptureLargePokemon", "XXL Pokémon", "XXL Pokémon caught", "", Help.AUTOPILOT);
        kind("MewEncounter", "Mew", "Mew met", "", Help.OTHER);
    }

    static final class Medal {
        final String title, unit; final Help help; final int[] goals;
        /** Steps reached. */
        final int rank;
        /** -1 when the game does not give the number. */
        final double value;
        Medal(String title, String unit, Help help, int[] goals, int rank, double value) { this.title = title; this.unit = unit; this.help = help; this.goals = goals; this.rank = rank; this.value = value; }
        boolean done() { return rank >= goals.length; }
        int next() { return done() ? goals[goals.length - 1] : goals[rank]; }
        /** 0 to 1 on the way to the next step; -1 when unknown. */
        double part() { return done() ? 1 : value < 0 ? -1 : Math.min(1, value / next()); }
        String step() { return RANKS[Math.min(rank, RANKS.length - 1)]; }
        String line() {
            if (done()) return value < 0 ? unit : number(value) + " " + unit;
            String goal = goals.length == RANKS.length - 1 ? RANKS[rank + 1] : "next step";
            return value < 0 ? goal + " at " + number(next()) + " " + unit
                : number(value) + " of " + number(next()) + " " + unit + " · " + number(Math.max(0, Math.ceil(next() - value))) + " to " + goal;
        }
    }

    final List<Medal> medals;
    /** One hex digit for each species from #1: 1 seen, 2 caught, 4 shiny, 8 lucky. */
    final String dex;

    private MedalPlan(List<Medal> medals, String dex) { this.medals = medals; this.dex = dex; }

    static MedalPlan of(JSONObject answer) throws JSONException {
        String dex = answer.getString("dex");
        if (!dex.matches("[0-9a-f]{1,2000}")) throw new JSONException("Pokédex");
        JSONObject stats = answer.getJSONObject("stats"); JSONArray rows = answer.getJSONArray("medals");
        List<Medal> out = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i); JSONArray g = row.getJSONArray("goals");
            if (g.length() == 0) continue;
            int[] goals = new int[g.length()]; for (int k = 0; k < goals.length; k++) goals[k] = g.getInt(k);
            String badge = row.getString("name").replaceFirst("^Badge", "");
            Kind kind = KINDS.get(badge);
            double value = kind == null ? -1 : value(kind.stat, stats, dex);
            int rank = row.optInt("rank", -1);
            if (rank < 0) { rank = 0; while (rank < goals.length && value >= goals[rank]) rank++; }
            out.add(new Medal(kind == null ? words(badge) : kind.title, kind == null ? "" : kind.unit, kind == null ? Help.OTHER : kind.help, goals, Math.min(rank, goals.length), value));
        }
        // The nearest step first; medals without a number after them, finished ones last.
        Collections.sort(out, (a, b) -> a.done() != b.done() ? (a.done() ? 1 : -1) : Double.compare(b.part(), a.part()));
        return new MedalPlan(out, dex);
    }
    private static double value(String stat, JSONObject stats, String dex) {
        if (stat.isEmpty()) return -1;
        if (stat.startsWith("dex")) return caught(dex, Integer.parseInt(stat.substring(3)));
        if (stat.startsWith("type")) {
            JSONArray byType = stats.optJSONArray("NumPokemonCaughtByType"); int i = Integer.parseInt(stat.substring(4));
            // One number per type in the order of TYPES, after an empty one for "no type".
            return byType == null || byType.length() == 0 ? -1 : byType.optDouble(byType.length() > TYPES.length ? i + 1 : i, 0);
        }
        double v = stats.optDouble(stat, -1);
        return stat.equals("TotalDefendedMs") && v >= 0 ? Math.floor(v / 3_600_000) : v;
    }
    /** "UniqueRaidBosses" to "Unique raid bosses". */
    static String words(String badge) {
        String s = badge.replaceAll("(?<=[a-z0-9])(?=[A-Z])", " ").toLowerCase(Locale.US);
        return s.isEmpty() ? "Medal" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
    static String number(double v) { return String.format(Locale.US, "%,d", (long) Math.floor(v)); }

    int done() { int n = 0; for (Medal m : medals) if (m.done()) n++; return n; }

    // ---- the Pokédex
    static int first(int region) { return SPANS[region][0]; }
    static int size(int region) { return SPANS[region][1] - SPANS[region][0] + 1; }
    private static int mark(String dex, int id) { return id < 1 || id > dex.length() ? 0 : Character.digit(dex.charAt(id - 1), 16); }
    boolean caught(int id) { return (mark(dex, id) & 2) != 0; }
    boolean seen(int id) { return (mark(dex, id) & 1) != 0; }
    static int caught(String dex, int region) { int n = 0; for (int id = SPANS[region][0]; id <= SPANS[region][1]; id++) if ((mark(dex, id) & 2) != 0) n++; return n; }
    int caughtTotal() { int n = 0; for (int id = 1; id <= dex.length(); id++) if (caught(id)) n++; return n; }
    List<Integer> missing(int region) { List<Integer> ids = new ArrayList<>(); for (int id = SPANS[region][0]; id <= SPANS[region][1]; id++) if (id <= dex.length() && !caught(id)) ids.add(id); return ids; }

    /** How a missing species is usually found. */
    enum Way {
        WILD("Wild", "First stages. Most of them spawn somewhere in the world."),
        EVOLVE("Evolved", "Later stages. Most come from evolving; some spawn too."),
        SPECIAL("Legendary, Mythical and Ultra Beasts", "From raids and research. They almost never spawn.");
        final String label, hint;
        Way(String label, String hint) { this.label = label; this.hint = hint; }
        static Way of(int id) {
            for (int c : new int[]{PokemonCategories.LEGENDARY, PokemonCategories.MYTHICAL, PokemonCategories.ULTRA_BEAST}) if (PokemonCategories.matches(c, id, false)) return SPECIAL;
            return PokemonCategories.matches(PokemonCategories.STAGE_2, id, false) || PokemonCategories.matches(PokemonCategories.STAGE_3, id, false) ? EVOLVE : WILD;
        }
    }
    List<Integer> missing(Way way) { List<Integer> ids = new ArrayList<>(); for (int id = 1; id <= dex.length(); id++) if (!caught(id) && Way.of(id) == way) ids.add(id); return ids; }
}
