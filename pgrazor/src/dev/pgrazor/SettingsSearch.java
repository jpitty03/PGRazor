package dev.pgrazor;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The settings search catalogue: pure Java, no Android types, so it runs under the host JVM test
 * suite. The panel registers a view target for each entry; this class owns only the text and the
 * match order.
 *
 * <p>Every entry keeps one pre-normalised haystack (name, description, category, group and
 * synonyms), so a keystroke is a substring scan over a small list rather than a view walk. Matching
 * is case-insensitive, accent-insensitive ({@code pokemon} finds {@code Pokémon}) and requires every
 * query word to appear, which keeps multi-word searches precise.
 */
final class SettingsSearch {
    static final class Entry {
        final int id;
        final String name, description, category, group;
        final int page;
        private final String normalizedName, normalizedDescription, haystack;

        private Entry(int id, String name, String description, String category, String group, int page) {
            this.id = id; this.name = name; this.description = description;
            this.category = category; this.group = group; this.page = page;
            this.normalizedName = normalize(name);
            this.normalizedDescription = normalize(description);
            this.haystack = this.normalizedName + ' ' + this.normalizedDescription + ' '
                + normalize(category) + ' ' + normalize(group) + ' ' + normalize(synonyms(name));
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern COUNT = Pattern.compile("\\s*\\(\\d+\\)$");

    int add(String name, String group, String category, int page) {
        int id = entries.size();
        entries.add(new Entry(id, name, describe(name, group, category), category, group, page));
        return id;
    }

    int size() { return entries.size(); }

    /** All matches in display order: exact name, name prefix, name substring, then text matches. */
    List<Entry> find(String query) {
        String wanted = normalize(query);
        if (wanted.isEmpty() || entries.isEmpty()) return Collections.emptyList();
        String[] tokens = wanted.split(" ");
        ArrayList<Entry> hits = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            boolean all = true;
            for (int t = 0; t < tokens.length; t++) {
                if (!entry.haystack.contains(tokens[t])) { all = false; break; }
            }
            if (all) hits.add(entry);
        }
        final String whole = wanted;
        Collections.sort(hits, new Comparator<Entry>() {
            public int compare(Entry a, Entry b) {
                int rank = rank(a, whole) - rank(b, whole);
                if (rank != 0) return rank;
                int length = a.normalizedName.length() - b.normalizedName.length();
                if (length != 0) return length;
                return a.normalizedName.compareTo(b.normalizedName);
            }
        });
        return hits;
    }

    private static int rank(Entry entry, String query) {
        if (entry.normalizedName.equals(query)) return 0;
        if (entry.normalizedName.startsWith(query)) return 1;
        if (entry.normalizedName.contains(query)) return 2;
        if (entry.normalizedDescription.startsWith(query)) return 3;
        if (entry.normalizedDescription.contains(query)) return 4;
        return 5;
    }

    /** Lowercase, strip accents and collapse spaces; {@code Pokémon} and {@code pokemon} compare equal. */
    static String normalize(String value) {
        if (value == null || value.isEmpty()) return "";
        String lower = value.toLowerCase(Locale.ROOT).trim();
        String folded = Normalizer.normalize(lower, Normalizer.Form.NFD);
        return SPACES.matcher(MARKS.matcher(folded).replaceAll("")).replaceAll(" ");
    }

    /** The setting name without its current value: {@code "Throw rating: Great"} becomes {@code "Throw rating"}. */
    static String cleanName(String raw) {
        if (raw == null) return "";
        String name = SPACES.matcher(raw.trim()).replaceAll(" ");
        int split = name.indexOf(": ");
        if (split > 0) name = name.substring(0, split);
        name = COUNT.matcher(name).replaceAll("");
        String renamed = RENAMES.get(normalize(name));
        return renamed == null ? name : renamed;
    }

    private static String describe(String name, String group, String category) {
        String text = DESCRIPTIONS.get(normalize(name));
        if (text != null) return text;
        if ("quick menu entries".equals(normalize(group))) return "Show " + name + " in the quick menu.";
        if (group != null && !group.isEmpty()) return group + " option.";
        return category;
    }

    private static String synonyms(String name) {
        String value = SYNONYMS.get(normalize(name));
        return value == null ? "" : value;
    }

    private static final HashMap<String, String> DESCRIPTIONS = new HashMap<>();
    private static final HashMap<String, String> RENAMES = new HashMap<>();
    private static final HashMap<String, String> SYNONYMS = new HashMap<>();
    private static void put(HashMap<String, String> map, String key, String value) { map.put(normalize(key), value); }

    static {
        put(RENAMES, "Evolve", "Evolve stages");
        put(RENAMES, "Applies to", "Evolve applies to");
        put(RENAMES, "Selected species", "Evolve species");
        put(RENAMES, "Encounter", "Encounter IV display");
        put(RENAMES, "Pokémon stats screen", "Pokémon stats IV display");
        put(RENAMES, "Pokémon storage list", "Storage list IV display");
        put(RENAMES, "Heal", "Heal timing");
        put(RENAMES, "Heal when", "Heal threshold");
        put(RENAMES, "Items", "Healing items");
        put(RENAMES, "Priority", "Incubator priority");

        put(DESCRIPTIONS, "Location spoofing", "Use the spoofed location instead of the device GPS.");
        put(DESCRIPTIONS, "Walking speed", "Adjust your speed in km/h or set it to zero to pause walking.");
        put(DESCRIPTIONS, "World map", "Pick a destination, walk route or nearby point on the map.");
        put(DESCRIPTIONS, "Show joystick", "Show the on-screen movement joystick.");
        put(DESCRIPTIONS, "Joystick radius", "Follows overlay scale by default, or set a custom 32 to 96 dp radius.");
        put(DESCRIPTIONS, "Idle walking", "Walk in a circle when the joystick is idle. Speed 0 pauses it.");
        put(DESCRIPTIONS, "Game map tap", "Choose what a single or double tap on the game map does.");
        put(DESCRIPTIONS, "Spawn booster (80 m)", "Load nearby Pokémon sooner. Can cause lag in busy areas.");
        put(DESCRIPTIONS, "Cooldown overlay", "Show the estimated catch cooldown timer on the map.");
        put(DESCRIPTIONS, "Skip teleport confirmation", "Teleport right away without the cooldown dialog.");
        put(DESCRIPTIONS, "Cooldown history", "Review recent cooldown actions and locations.");
        put(DESCRIPTIONS, "Show local time", "Show the wall-clock time at the spoofed coordinates.");
        put(DESCRIPTIONS, "Count encounters", "Count wild encounters for this account in a rolling 24 hours.");
        put(DESCRIPTIONS, "Show the count on the map", "Show the encounter count next to the PGRazor title.");
        put(DESCRIPTIONS, "Quick catch", "Speed up or skip the catch summary after a throw.");
        put(DESCRIPTIONS, "Faster catch summary", "Speed up or skip the catch summary after a throw.");
        put(DESCRIPTIONS, "Throw rating", "Set the throw quality used for automatic throws.");
        put(DESCRIPTIONS, "Throw variety", "Pick a random throw quality for each throw.");
        put(DESCRIPTIONS, "Always curveball", "Curve every automatic throw.");
        put(DESCRIPTIONS, "Always hit", "Make automatic throws always land.");
        put(DESCRIPTIONS, "AR+ throw bonus", "Apply the AR+ throw bonus to automatic throws.");
        put(DESCRIPTIONS, "Show catch chance", "Show the catch chance during an encounter.");
        put(DESCRIPTIONS, "Catch preview", "Show caught, broke free or fled as soon as the result is known.");
        put(DESCRIPTIONS, "Autoball", "Pick the cheapest ball with a high enough catch chance.");
        put(DESCRIPTIONS, "Autoball threshold", "Minimum catch chance for Autoball.");
        put(DESCRIPTIONS, "Auto throw", "Throw automatically using your ball, berry and throw settings.");
        put(DESCRIPTIONS, "Catch on map (tap Pokémon)", "Catch a tapped wild, lure or incense Pokémon without opening it. Hold one to open it instead.");
        put(DESCRIPTIONS, "Area catch", "Tapping a Pokémon also catches every Pokémon around it.");
        put(DESCRIPTIONS, "Catch berries & overlay", "Use berries automatically and show the berry picker overlay.");
        put(DESCRIPTIONS, "Berry priority", "Choose the berry order for automatic catching.");
        put(DESCRIPTIONS, "Transfer new catches", "Transfer new catches below the IV cutoff after the catch summary.");
        put(DESCRIPTIONS, "Keep IV at or above", "Keep catches at or above the chosen IV percentage.");
        put(DESCRIPTIONS, "Keep level at or above", "Keep catches at or above a level from 1 to 50. Set 0 to turn off.");
        put(DESCRIPTIONS, "Custom keep list", "Keep specific species, including all forms, from auto-transfer.");
        put(DESCRIPTIONS, "Keep-all overlay button", "Show a floating Keep All button that holds every catch.");
        put(DESCRIPTIONS, "Keep Great League PvP IVs", "Keep catches that rank well in Great League.");
        put(DESCRIPTIONS, "Keep Ultra League PvP IVs", "Keep catches that rank well in Ultra League.");
        put(DESCRIPTIONS, "Keep Master League PvP IVs", "Keep catches that rank well in Master League.");
        put(DESCRIPTIONS, "Evolve before transferring", "Evolve new catches before applying transfer rules.");
        put(DESCRIPTIONS, "Evolve stages", "Try one or all available evolution stages.");
        put(DESCRIPTIONS, "Evolve applies to", "Apply evolution to every transfer, selected species only or new Pokédex entries only.");
        put(DESCRIPTIONS, "Evolve species", "Choose the species to evolve before transferring.");
        put(DESCRIPTIONS, "Encounter IV display", "Show level, IVs and PvP rank on the catch screen.");
        put(DESCRIPTIONS, "Pokémon stats IV display", "Show IV details on the Pokémon stats screen.");
        put(DESCRIPTIONS, "Storage list IV display", "Show IV details in the Pokémon storage list.");
        put(DESCRIPTIONS, "Mass Evolve", "Evolve many Pokémon in one run.");
        put(DESCRIPTIONS, "Export owned Pokemon", "Export owned Pokémon to JSON, PvPoke CSV, and a CSV with Candy and Candy XL counts.");
        put(DESCRIPTIONS, "Autopilot button", "Show the Autopilot button and status on the map.");
        put(DESCRIPTIONS, "Autopilot status", "Show the status pill under the Autopilot button. When off, it still shows while Autopilot is paused.");
        put(DESCRIPTIONS, "Standard ball", "Ball Autopilot throws when Autoball is off.");
        put(DESCRIPTIONS, "Standard berry", "Up to 3 berries in order; Autopilot uses the first one in stock.");
        put(DESCRIPTIONS, "Ultra Ball by CP", "Use an Ultra Ball at or above this CP.");
        put(DESCRIPTIONS, "Ultra Ball by level", "Use an Ultra Ball at or above this level.");
        put(DESCRIPTIONS, "Curveball", "Curve Autopilot throws.");
        put(DESCRIPTIONS, "Catch speed", "How long Autopilot waits before each throw and scan, or Ludicrous: as fast as the server answers.");
        put(DESCRIPTIONS, "Auto-spin Gyms", "Spin nearby Gym discs during Autopilot.");
        put(DESCRIPTIONS, "Candy species (Pinap)", "Species that receive Pinap berries.");
        put(DESCRIPTIONS, "Catch only shinies", "Open every Pokémon but throw only at shinies.");
        put(DESCRIPTIONS, "Catch only backgrounds", "Throw only at Pokémon with a location or special background.");
        put(DESCRIPTIONS, "Catch only", "Catch only the selected species.");
        put(DESCRIPTIONS, "Nearby Pokémon", "Let Autopilot catch nearby Pokémon.");
        put(DESCRIPTIONS, "Nearby PokéStops", "Let Autopilot spin nearby PokéStops.");
        put(DESCRIPTIONS, "Push notifications", "Notify when Autopilot acts.");
        put(DESCRIPTIONS, "Nearby Power Spots (Max Particles)", "Let Autopilot collect Max Particles at Power Spots within 30 m, without opening them.");
        put(DESCRIPTIONS, "Stop on cooldown (estimated)", "Pause Autopilot during the estimated cooldown.");
        put(DESCRIPTIONS, "Quick spin", "Spin PokéStops automatically.");
        put(DESCRIPTIONS, "Area spin", "Tap a PokéStop to spin it and every PokéStop in range, without opening it.");
        put(DESCRIPTIONS, "Show rewards", "The game's item bubbles over tapped stops and its Stardust and Candy toasts after catches on the map.");
        put(DESCRIPTIONS, "Auto Lucky Egg", "Use a Lucky Egg whenever none is active.");
        put(DESCRIPTIONS, "Auto Star Piece", "Use a Star Piece whenever none is active.");
        put(DESCRIPTIONS, "Auto-transfer items", "Trim inventory items down to limits you choose.");
        put(DESCRIPTIONS, "Smart battling", "Counters, swaps, the better charged attack, and smarter shields and dodges.");
        put(DESCRIPTIONS, "Smart healing", "Heal and revive automatically between battles.");
        put(DESCRIPTIONS, "Heal timing", "Choose when Smart healing runs.");
        put(DESCRIPTIONS, "Heal threshold", "Choose how much HP missing starts healing.");
        put(DESCRIPTIONS, "Healing items", "Use smart potion choices or heal fully.");
        put(DESCRIPTIONS, "Revive fainted Pokémon", "Revive fainted Pokémon during Smart healing.");
        put(DESCRIPTIONS, "Gym Slotter & Berry Feeder", "Place tagged defenders and feed gyms, nearby or remote.");
        put(DESCRIPTIONS, "Battle until defeated", "Repeat a gym battle until the gym is defeated.");
        put(DESCRIPTIONS, "Remote Gym Feeding", "Feed the gyms you defend once with surplus berries.");
        put(DESCRIPTIONS, "Auto-Raid", "Find and complete nearby raids.");
        put(DESCRIPTIONS, "Auto Rocket", "Walk to Team GO Rocket stops, battle and catch the shadow Pokémon.");
        put(DESCRIPTIONS, "Auto Max", "Go to Power Spots, join Max Battles of the chosen tiers, battle and catch the boss.");
        put(DESCRIPTIONS, "Auto PvP (Preview)", "Check team weaknesses and league CP limits. Automatic battles are unavailable.");
        put(DESCRIPTIONS, "Manage modules", "Browse, download or remove optional features with Discord.");
        put(DESCRIPTIONS, "Auto Gym", "Battle gyms in an area and place defenders.");
        put(DESCRIPTIONS, "EZ Button Dailies", "Run your daily tasks in one go.");
        put(DESCRIPTIONS, "Daily Incense Session", "Walk nearby Routes or follow a heading during Daily Adventure Incense.");
        put(DESCRIPTIONS, "Trade", "Trade tagged Pokémon between your accounts.");
        put(DESCRIPTIONS, "PokéStop Tour", "Visit a GPX list of PokéStops to stamp or spin them.");
        put(DESCRIPTIONS, "Auto quick attack", "Use fast attacks automatically in battles.");
        put(DESCRIPTIONS, "Auto charged attack", "Use charged attacks automatically in battles.");
        put(DESCRIPTIONS, "Auto Max attack", "Use Max attacks automatically in Dynamax battles.");
        put(DESCRIPTIONS, "Auto dodge", "Dodge automatically in battles.");
        put(DESCRIPTIONS, "Auto shield", "Use shields automatically in Team Rocket battles.");
        put(DESCRIPTIONS, "Auto incubate", "Hatch eggs with the unlimited incubator.");
        put(DESCRIPTIONS, "Egg Preview", "Show the Pokémon and IVs each egg will hatch into.");
        put(DESCRIPTIONS, "Incubator priority", "Hatch the shortest or longest distance egg first.");
        put(DESCRIPTIONS, "Auto open gifts", "Open friend gifts automatically.");
        put(DESCRIPTIONS, "Auto send gifts", "Send friend gifts automatically.");
        put(DESCRIPTIONS, "Add an owned sticker", "Add an owned sticker when sending gifts.");
        put(DESCRIPTIONS, "Send & Open Gifts", "Open and send friend gifts in one batch.");
        put(DESCRIPTIONS, "Friends", "Add friends by code or from the pool, or prune inactive ones.");
        put(DESCRIPTIONS, "Run the Buddy Emotion Engine", "Build buddy mood with snapshots and petting.");
        put(DESCRIPTIONS, "Open gifts your buddy brings back", "Open gifts returned by your buddy.");
        put(DESCRIPTIONS, "Show EP overlay", "Show the buddy excitement status overlay.");
        put(DESCRIPTIONS, "Feeding priority", "Choose the berry order used by the buddy engine.");
        put(DESCRIPTIONS, "Reserve per berry", "Keep this many of each berry before feeding.");
        put(DESCRIPTIONS, "Shiny Sniper", "Walk or teleport to spawns and catch the shiny ones.");
        put(DESCRIPTIONS, "Shiny Scanner (Experimental)", "Check nearby wild Pokémon for shinies without catching.");
        put(DESCRIPTIONS, "Research", "Auto-claim, delete and catch field research.");
        put(DESCRIPTIONS, "Halloween 2026", "Event preferences for Halloween 2026.");
        put(DESCRIPTIONS, "Go Wild November 2026", "Event preferences for GO Wild Area 2026.");
        put(DESCRIPTIONS, "Dark theme", "Switch the whole interface between the dark and light palette.");
        put(DESCRIPTIONS, "Overlay scale", "Resize the joystick, quick menu and map overlays.");
        put(DESCRIPTIONS, "Settings scale", "Resize text and controls in settings, dialogs and pickers.");
        put(DESCRIPTIONS, "Lucky Egg on Ultra and Best Friends", "Use a Lucky Egg to double the friendship XP when you reach Ultra or Best Friends.");
        put(DESCRIPTIONS, "Skip cutscenes", "Skip repeatable cutscenes, hatch animations, Stamp Rally introductions, the daily Stay Aware screen, and speed and weather warnings.");
        put(DESCRIPTIONS, "Bulk transfer any Pokémon", "Multi-select and transfer shiny, lucky, legendary and mythical Pokémon.");
        put(DESCRIPTIONS, "Conceal username", "Replace your trainer name on game screens with PGRazor or a custom alphanumeric name.");
        put(DESCRIPTIONS, "Replacement name", "Custom 1 to 24 letter or digit name shown when Conceal username is on.");
        put(DESCRIPTIONS, "Lower resolution", "Draw the map and Pokémon at half resolution.");
        put(DESCRIPTIONS, "Limit to 20 FPS", "Cap the game at 20 frames per second.");
        put(DESCRIPTIONS, "Minimal graphics", "Hides scenery and sky while keeping normal view distance.");
        put(DESCRIPTIONS, "Discord account", "Sign in with Discord or sign out of member features.");
        put(SYNONYMS, "Discord account", "login log in logout log out signin signout join server membership connect disconnect");
        put(DESCRIPTIONS, "Accounts", "Switch, add or manage game accounts.");
        put(DESCRIPTIONS, "Export / import settings", "Back up or restore every saved setting.");
        put(DESCRIPTIONS, "Run log / export", "Open the run log and export it as text.");
        put(DESCRIPTIONS, "Diagnostics", "Camera and catch or spin capture diagnostics.");

        put(DESCRIPTIONS, "Keep legendary / mythical / Ultra Beasts (except Meltan)", "Protects these species except Meltan, which has its own rule.");
        put(DESCRIPTIONS, "Keep Meltan", "Protect Meltan from auto-transfer independently of other mythical Pokémon.");
        put(DESCRIPTIONS, "Keep shiny Pokémon", "Protect shinies that meet your IV cutoff.");
        put(DESCRIPTIONS, "Shiny minimum IV", "Set 0% to keep every shiny when shiny protection is on.");
        put(DESCRIPTIONS, "Keep event Pokemon", "Never auto-transfer Pokémon caught during an event.");
        put(DESCRIPTIONS, "Keep background Pokemon", "Never auto-transfer Pokémon with a special background.");
        put(DESCRIPTIONS, "Keep XXS", "Never auto-transfer XXS Pokémon.");
        put(DESCRIPTIONS, "Keep XXL", "Never auto-transfer XXL Pokémon.");
        put(DESCRIPTIONS, "Keep 0% IV (0/0/0)", "Never auto-transfer a 0% IV Pokémon.");
        put(DESCRIPTIONS, "Keep costume Pokemon", "Never auto-transfer costume Pokémon.");
        put(DESCRIPTIONS, "Keep shadow Pokemon", "Never auto-transfer shadow Pokémon.");
        put(DESCRIPTIONS, "Keep Dynamax Pokemon", "Never auto-transfer Dynamax Pokémon.");
        put(DESCRIPTIONS, "Keep Gigantamax Pokemon", "Never auto-transfer Gigantamax Pokémon.");
        put(DESCRIPTIONS, "Keep raid Pokemon", "Never auto-transfer Pokémon caught in raids.");
        put(DESCRIPTIONS, "Keep research Pokemon", "Never auto-transfer research encounters.");
        put(DESCRIPTIONS, "Keep Max Battle Pokemon", "Never auto-transfer Pokémon caught in Max Battles, or new Pokémon with an unknown origin.");

        put(SYNONYMS, "Location spoofing", "fake gps mock location teleport");
        put(SYNONYMS, "Walking speed", "custom speed kmh slider manual entry pause resume");
        put(SYNONYMS, "World map", "map place search pin route coordinates lat lon latitude longitude");
        put(SYNONYMS, "Auto Rocket", "team go rocket grunt leader shadow invasion battle");
        put(SYNONYMS, "Auto Max", "max battle dynamax gigantamax power spot powerspot max particles mp station");
        put(SYNONYMS, "Auto Gym", "gym battle attack defender place team coins tagged favorites");
        put(SYNONYMS, "Gym Slotter & Berry Feeder", "defender tag tagged favorites deploy");
        put(SYNONYMS, "EZ Button Dailies", "daily tasks easy free box buddy hearts streak incense adventure routes heading direction");
        put(SYNONYMS, "Daily Incense Session", "adventure walk routes fallback heading direction compass bearing galarian birds");
        put(SYNONYMS, "Trade", "trading swap exchange accounts tag lucky automation");
        put(SYNONYMS, "PokéStop Tour", "stamp rally gpx spin stops");
        put(SYNONYMS, "Autoball", "ball by catch chance pokeball great ultra catch rate");
        put(SYNONYMS, "Autoball threshold", "target");
        put(SYNONYMS, "Ultra Ball by CP", "high CP threshold");
        put(SYNONYMS, "Ultra Ball by level", "high level threshold");
        put(SYNONYMS, "Auto throw", "throw catch automatic");
        put(SYNONYMS, "Transfer new catches", "transfer iv appraise candy auto");
        put(SYNONYMS, "Keep level at or above", "level cutoff threshold transfer keep minimum slider");
        put(SYNONYMS, "Keep IV at or above", "iv cutoff threshold percent transfer keep minimum slider");
        put(SYNONYMS, "Shiny minimum IV", "shiny iv cutoff threshold percent transfer keep");
        put(SYNONYMS, "Keep Meltan", "meltan 808 mythical nut mystery box");
        put(SYNONYMS, "Custom keep list", "keep species list transfer");
        put(SYNONYMS, "Keep Great League PvP IVs", "pvp rank great league");
        put(SYNONYMS, "Keep Ultra League PvP IVs", "pvp rank ultra league");
        put(SYNONYMS, "Keep Master League PvP IVs", "pvp rank master league");
        put(SYNONYMS, "Encounter IV display", "iv overlay catch screen stats");
        put(SYNONYMS, "Pokémon stats IV display", "iv overlay stats screen");
        put(SYNONYMS, "Storage list IV display", "iv overlay storage list");
        put(SYNONYMS, "Autopilot button", "auto catch go plus virtual vgp vgp+ overlay");
        put(SYNONYMS, "Autopilot status", "auto catch banner hide status pill overlay virtual go plus vgp");
        put(SYNONYMS, "Nearby Power Spots (Max Particles)", "max particles mp power spot powerspot dynamax collect vgp");
        put(SYNONYMS, "Quick spin", "pokestop spin stop");
        put(SYNONYMS, "Area spin", "radius spin pokestop stops range nearby");
        put(SYNONYMS, "Smart battling", "charged attack shield dodge counter swap raid rocket");
        put(SYNONYMS, "Catch speed", "ludicrous turbo fast quick parallel autopilot");
        put(SYNONYMS, "Auto Lucky Egg", "xp boost double xp egg");
        put(SYNONYMS, "Auto Star Piece", "stardust boost dust");
        put(SYNONYMS, "Catch preview", "caught fled broke free result toast");
        put(SYNONYMS, "Smart healing", "heal potion revive");
        put(SYNONYMS, "Auto incubate", "egg incubator hatch");
        put(SYNONYMS, "Egg Preview", "egg hatch species ivs predict what will hatch");
        put(SYNONYMS, "Send & Open Gifts", "vivillon scatterbug postcard pin unpin medal");
        put(SYNONYMS, "Friends", "friend code add bulk pool share accept request prune remove inactive delete");
        put(SYNONYMS, "Dark theme", "light mode appearance");
        put(SYNONYMS, "Bulk transfer any Pokémon", "mass transfer multi select multiselect batch release shiny lucky legendary mythical ultra beast mega special");
        put(SYNONYMS, "Conceal username", "hide trainer player name streamer incognito mask");
        put(SYNONYMS, "Replacement name", "conceal username custom alphanumeric trainer name");
        put(SYNONYMS, "Overlay scale", "ui scale size resize joystick quick menu overlays");
        put(SYNONYMS, "Settings scale", "ui scale size resize text font zoom menus dialogs");
        put(SYNONYMS, "Joystick radius", "joystick size diameter scale larger smaller");
        put(SYNONYMS, "Limit to 20 FPS", "fps frames battery performance");
        put(SYNONYMS, "Lower resolution", "resolution battery performance graphics");
        put(SYNONYMS, "Minimal graphics", "low graphics quality battery performance shadows buildings roads sky effects lag low end");
        put(SYNONYMS, "Hide the 3D world", "map battery performance lag low end black unattended");
        put(SYNONYMS, "Proximity pocket mode", "pocket proximity sensor screen off blackout battery");
        put(SYNONYMS, "Export / import settings", "backup restore settings");
        put(SYNONYMS, "Run log / export", "log txt diagnostics export");
        put(SYNONYMS, "Export owned Pokemon", "dump storage pvpoke csv json backup");
        put(SYNONYMS, "Shiny Scanner (Experimental)", "shiny scan scanner notification");
        put(SYNONYMS, "Shiny Sniper", "shiny sniper shundo teleport walk walking movement travel interval catch non-shinies non-shiny zorua species exclude family backgrounds berry priority override berries pinap silver candy auto transfer settings keep rules encounter id");
    }
}
