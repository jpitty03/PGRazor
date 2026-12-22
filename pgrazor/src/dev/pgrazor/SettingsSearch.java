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

    /** The plain explanation of a row by its shown label, or null when it has none. */
    static String hint(String label) { return DESCRIPTIONS.get(normalize(cleanName(label))); }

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

    static final HashMap<String, String> DESCRIPTIONS = new HashMap<>();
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
        put(RENAMES, "High CP threshold (0–10000)", "High CP threshold");
        put(RENAMES, "High level threshold (0–50)", "High level threshold");
        put(RENAMES, "Priority", "Incubator priority");

        put(DESCRIPTIONS, "Auto-catch Galarian birds", "Best standard ball, Excellent curveball and a Razz Berry. When off, the walk waits for you.");
        put(DESCRIPTIONS, "Show button names", "A name next to each map button.");
        put(DESCRIPTIONS, "Show walking status", "Walking or standing, speed, cooldown and running tasks at the top of the map.");
        put(DESCRIPTIONS, "Hide buttons in game menus", "Only a small R stays, in the corner. Tap it to show the buttons there.");
        put(DESCRIPTIONS, "Follow the UI scale", "The joystick grows and shrinks with the UI scale in App.");
        put(DESCRIPTIONS, "Loop route", "Starts again at the first stop after the last one.");
        put(DESCRIPTIONS, "Global settings", "All accounts use the main account's settings.");
        put(DESCRIPTIONS, "Sync location", "All accounts use the main account's location.");
        put(DESCRIPTIONS, "Reset sign-in choices", "The game asks for your date of birth again.");
        put(DESCRIPTIONS, "Import PTC accounts (CSV)", "Adds many accounts from one file.");
        put(DESCRIPTIONS, "Location spoofing", "Uses a fake GPS position instead of your real one.");
        put(DESCRIPTIONS, "Coordinates & speed", "Type a latitude and longitude, and set your walk speed.");
        put(DESCRIPTIONS, "World map", "Pick a place or plan a walk on the map.");
        put(DESCRIPTIONS, "Show joystick", "A stick on the map to steer your walk.");
        put(DESCRIPTIONS, "Joystick radius", "How big the joystick is on screen.");
        put(DESCRIPTIONS, "Idle walking", "Walks a small circle when the joystick is idle. Speed 0 pauses it.");
        put(DESCRIPTIONS, "Game map tap", "Choose what a tap on the game map does.");
        put(DESCRIPTIONS, "Spawn booster (80 m)", "More Pokémon appear within 80 m of you. Can lag in busy areas.");
        put(DESCRIPTIONS, "Cooldown overlay", "Shows on the map how long to wait after a jump.");
        put(DESCRIPTIONS, "Skip teleport confirmation", "Jumps at once, without the cooldown warning.");
        put(DESCRIPTIONS, "Cooldown history", "See your recent actions and where they were.");
        put(DESCRIPTIONS, "Show local time", "Shows the time at your spoofed place.");
        put(DESCRIPTIONS, "Count encounters", "Counts the Pokémon this account met in the last 24 hours.");
        put(DESCRIPTIONS, "Show the count on the map", "Puts the encounter count on the map too.");
        put(DESCRIPTIONS, "Quick catch", "Skips the catch screens after a throw.");
        put(DESCRIPTIONS, "Faster catch summary", "Speeds up the catch screens after a throw.");
        put(DESCRIPTIONS, "Throw rating", "The throw quality for automatic throws.");
        put(DESCRIPTIONS, "Throw variety", "Picks a random throw quality each time. Replaces the throw rating.");
        put(DESCRIPTIONS, "Always curveball", "Curves every throw for a better catch chance.");
        put(DESCRIPTIONS, "Always hit", "Your throws never miss.");
        put(DESCRIPTIONS, "AR+ throw bonus", "Adds the AR+ catch bonus to your throws.");
        put(DESCRIPTIONS, "Block non-shiny", "Stops you from opening a Pokémon that is not shiny.");
        put(DESCRIPTIONS, "Show catch chance", "Shows the catch chance while you catch.");
        put(DESCRIPTIONS, "Catch preview", "Tells you caught, broke free or fled right away.");
        put(DESCRIPTIONS, "Auto ball", "Picks the cheapest ball that reaches your target chance. Never a Master Ball.");
        put(DESCRIPTIONS, "Auto ball target", "The catch chance Auto ball tries to reach.");
        put(DESCRIPTIONS, "Auto throw", "Throws the ball for you when an encounter opens.");
        put(DESCRIPTIONS, "Catch on map (tap Pokémon)", "Tap a Pokémon to catch it without its screen. Hold to open it.");
        put(DESCRIPTIONS, "Area catch", "One tap also catches every Pokémon around it.");
        put(DESCRIPTIONS, "Catch berries & overlay", "Feeds berries for you and shows a berry button.");
        put(DESCRIPTIONS, "Berry priority", "Which berries to use, in order.");
        put(DESCRIPTIONS, "Transfer new catches", "Sends away new catches below your cutoffs. This is permanent.");
        put(DESCRIPTIONS, "Keep IV at or above", "Catches with this IV or better stay.");
        put(DESCRIPTIONS, "Keep level at or above", "Catches at this level or higher stay. 0 turns it off.");
        put(DESCRIPTIONS, "Custom keep list", "Species you never transfer, in every form.");
        put(DESCRIPTIONS, "Keep-all overlay button", "A map button that keeps every catch for now.");
        put(DESCRIPTIONS, "Keep Great League PvP IVs", "Keeps catches that rank high in Great League.");
        put(DESCRIPTIONS, "Keep Ultra League PvP IVs", "Keeps catches that rank high in Ultra League.");
        put(DESCRIPTIONS, "Keep Master League PvP IVs", "Keeps catches that rank high in Master League.");
        put(DESCRIPTIONS, "Evolve before transferring", "Evolves new catches first, for XP and the Pokédex.");
        put(DESCRIPTIONS, "Evolve stages", "Evolve one time, or as far as it goes.");
        put(DESCRIPTIONS, "Max candy per evolution", "Skips evolutions that cost more candy than this.");
        put(DESCRIPTIONS, "Evolve applies to", "Every catch you transfer, or only species you pick.");
        put(DESCRIPTIONS, "Evolve species", "The species to evolve first.");
        put(DESCRIPTIONS, "Encounter IV display", "Shows level and IV while you catch.");
        put(DESCRIPTIONS, "Pokémon stats IV display", "Shows level and IV on the Pokémon screen.");
        put(DESCRIPTIONS, "Storage list IV display", "Shows level and IV in your Pokémon box.");
        put(DESCRIPTIONS, "Mass Evolve", "Evolves everything you have candy for.");
        put(DESCRIPTIONS, "Rename Pokémon", "Puts IVs, level or PvP ranks in Pokémon names, with a preview and undo.");
        put(DESCRIPTIONS, "Keep names I gave", "Skips Pokémon with a nickname that is not from here.");
        put(DESCRIPTIONS, "Storage clean-up", "Finds spare Pokémon with weak IVs and tags them, so you can check and transfer them.");
        put(DESCRIPTIONS, "Keep the best", "The best IVs of each species and form stay.");
        put(DESCRIPTIONS, "IV at most", "Pokémon with better IVs stay.");
        put(DESCRIPTIONS, "Keep PvP ranks", "The best Great or Ultra League IV rank, evolutions included.");
        put(DESCRIPTIONS, "Export owned Pokemon", "Saves your Pokémon list to a file for PvPoke or a sheet.");
        put(DESCRIPTIONS, "Autopilot button", "Lets Autopilot run. Turning Autopilot on from the map turns this on too.");
        put(DESCRIPTIONS, "Autopilot status", "Shows Autopilot and a Stop button in the live card on the map.");
        put(DESCRIPTIONS, "Ball by catch chance", "Throws the cheapest ball that reaches your target chance.");
        put(DESCRIPTIONS, "Catch chance target", "The catch chance Autopilot tries to reach.");
        put(DESCRIPTIONS, "Standard ball", "The ball Autopilot throws first.");
        put(DESCRIPTIONS, "Highest ball", "Autopilot never throws a better ball, except for the Ultra Ball rules.");
        put(DESCRIPTIONS, "Standard berry", "Up to 3 berries in order. Uses the first one in your bag.");
        put(DESCRIPTIONS, "Ultra Ball + Golden Razz for shinies", "Best ball and berry for shinies.");
        put(DESCRIPTIONS, "Ultra Ball + Golden Razz for IV 90%+", "Best ball and berry for very high IV.");
        put(DESCRIPTIONS, "Ultra Ball + Golden Razz for legendary & mythical", "Best ball and berry for rare Pokémon.");
        put(DESCRIPTIONS, "High CP threshold", "Uses an Ultra Ball above this CP. 0 turns it off.");
        put(DESCRIPTIONS, "High level threshold", "Uses an Ultra Ball above this level. 0 turns it off.");
        put(DESCRIPTIONS, "Curveball", "Autopilot curves its throws.");
        put(DESCRIPTIONS, "Catch speed", "How long Autopilot waits before each throw. Slower looks more natural.");
        put(DESCRIPTIONS, "Auto-spin Gym discs", "Also spins Gyms while Autopilot runs.");
        put(DESCRIPTIONS, "Candy species (Pinap)", "These species get Pinap berries for more candy.");
        put(DESCRIPTIONS, "Catch only shinies", "Opens every Pokémon, but throws only at shinies.");
        put(DESCRIPTIONS, "Catch only backgrounds", "Throws only at Pokémon with a special background.");
        put(DESCRIPTIONS, "Catch only", "Catches only the species you pick.");
        put(DESCRIPTIONS, "Auto on/off triggers", "Pauses Autopilot at your catch or spin limits, then goes on later.");
        put(DESCRIPTIONS, "Nearby", "Pokémon, raids and places around you, from the game and every feed.");
        put(DESCRIPTIONS, "LivePokeMap", "Nearby Pokémon, stops, gyms, raids and Power Spots.");
        put(DESCRIPTIONS, "PoGoCoordinates", "Finds Pokémon by IV, PvP rank and more.");
        put(DESCRIPTIONS, "Hot raids", "Busy raids in the whole world.");
        put(DESCRIPTIONS, "Nearby Pokémon", "Autopilot catches Pokémon around you.");
        put(DESCRIPTIONS, "Nearby PokéStops", "Autopilot spins PokéStops around you.");
        put(DESCRIPTIONS, "Push notifications", "Sends a notification when Autopilot does something.");
        put(DESCRIPTIONS, "Nearby Power Spots (Max Particles)", "Collects Max Particles as you pass Power Spots.");
        put(DESCRIPTIONS, "Stop on cooldown (estimated)", "Autopilot waits until the cooldown ends.");
        put(DESCRIPTIONS, "Auto-off timer", "Turns Autopilot off by itself after this time.");
        put(DESCRIPTIONS, "Quick spin", "Spins a PokéStop as soon as you open it.");
        put(DESCRIPTIONS, "Area spin", "Tap one PokéStop to spin every stop in range.");
        put(DESCRIPTIONS, "Show rewards", "Shows the items, Stardust and Candy you got on the map.");
        put(DESCRIPTIONS, "Exchange gifts with Mateo", "Trades gifts with Mateo on Routes for you. Never trades Pokémon.");
        put(DESCRIPTIONS, "Auto Lucky Egg", "Uses a Lucky Egg when none is active.");
        put(DESCRIPTIONS, "Auto Star Piece", "Uses a Star Piece when none is active.");
        put(DESCRIPTIONS, "Auto-transfer items", "Throws away items over the limits you set.");
        put(DESCRIPTIONS, "Smart battling", "Picks counters and attacks, and shields or dodges when it helps.");
        put(DESCRIPTIONS, "Smart healing", "Heals your team between battles.");
        put(DESCRIPTIONS, "Heal timing", "Before a battle, after it, or both.");
        put(DESCRIPTIONS, "Heal threshold", "Heals when HP is below this.");
        put(DESCRIPTIONS, "Healing items", "Save your big potions, or always heal fully.");
        put(DESCRIPTIONS, "Revive fainted Pokémon", "Also uses Revives on your team.");
        put(DESCRIPTIONS, "Gym Slotter & Berry Feeder", "Puts your tagged defenders in gyms and feeds them.");
        put(DESCRIPTIONS, "Battle until defeated", "Battles the same gym again until it falls.");
        put(DESCRIPTIONS, "Remote Gym Feeding", "Feeds spare berries to the gyms you defend.");
        put(DESCRIPTIONS, "Auto-Raid", "Joins and battles raids one after another.");
        put(DESCRIPTIONS, "Auto Rocket", "Finds Team Rocket stops, battles and catches the shadow.");
        put(DESCRIPTIONS, "Auto Max", "Goes to Power Spots and clears Max Battles.");
        put(DESCRIPTIONS, "Auto Gym", "Battles gyms in an area, then leaves a defender.");
        put(DESCRIPTIONS, "EZ Button Dailies", "Shop box, gifts, buddy hearts, Mega, raid pass and other dailies in one go.");
        put(DESCRIPTIONS, "Trade", "Trades tagged Pokémon between your accounts.");
        put(DESCRIPTIONS, "PokéStop Tour", "Walks a list of PokéStops to stamp or spin them.");
        put(DESCRIPTIONS, "Auto quick attack", "Taps the fast attack for you.");
        put(DESCRIPTIONS, "Auto charged attack", "Uses the charged attack when it is ready.");
        put(DESCRIPTIONS, "Auto Max attack", "Uses Max attacks in Max Battles for you.");
        put(DESCRIPTIONS, "Auto dodge", "Dodges attacks for you.");
        put(DESCRIPTIONS, "Auto shield", "Uses your shields in Rocket battles.");
        put(DESCRIPTIONS, "Auto incubate", "Puts eggs in the unlimited incubator for you.");
        put(DESCRIPTIONS, "Egg Preview", "Shows what each egg hatches into, with IVs from level 30. Experimental.");
        put(DESCRIPTIONS, "Incubator priority", "Hatch short eggs or long eggs first.");
        put(DESCRIPTIONS, "Auto open gifts", "Opens gifts from your friends.");
        put(DESCRIPTIONS, "Auto send gifts", "Sends a gift back to your friends.");
        put(DESCRIPTIONS, "Add an owned sticker", "Puts one of your stickers on each gift.");
        put(DESCRIPTIONS, "Pin postcards for Vivillon medal", "Counts each postcard for the medal, then clears it from your book.");
        put(DESCRIPTIONS, "Send & Open Gifts", "Sends and opens all your gifts in one go.");
        put(DESCRIPTIONS, "Friends", "Add friends by code, or remove inactive ones.");
        put(DESCRIPTIONS, "Run the Buddy Emotion Engine", "Pets, feeds and plays with your buddy for hearts.");
        put(DESCRIPTIONS, "Open gifts your buddy brings back", "Opens the presents that your buddy finds.");
        put(DESCRIPTIONS, "Show EP overlay", "Shows your buddy's mood points on the map.");
        put(DESCRIPTIONS, "Feeding priority", "Which berries your buddy gets, in order.");
        put(DESCRIPTIONS, "Reserve per berry", "Always keeps this many of each berry.");
        put(DESCRIPTIONS, "Shiny Sniper", "Goes to spawns near and far and catches the shiny ones. Needs a Discord sign-in.");
        put(DESCRIPTIONS, "Shiny Scanner (Experimental)", "Checks Pokémon around you and tells you if one is shiny.");
        put(DESCRIPTIONS, "Research", "Claims, deletes and catches your field research.");
        put(DESCRIPTIONS, "Halloween 2026", "Options for the Halloween event.");
        put(DESCRIPTIONS, "Go Wild November 2026", "Options for GO Wild Area.");
        put(DESCRIPTIONS, "Dark theme", "Dark or light colours for all of PGRazor.");
        put(DESCRIPTIONS, "Training battles", "Fights the Team Leaders again and again, for the Ace Trainer medal.");
        put(DESCRIPTIONS, "Medal planner", "Every medal with what is left to the next step, and the task that helps.");
        put(DESCRIPTIONS, "Pokédex Hunter", "Shows the species you miss, and finds and catches them. Needs a Discord sign-in.");
        put(DESCRIPTIONS, "Daily plan", "Runs dailies, gifts, raids and other tasks one after another, now or every day at a set time.");
        put(DESCRIPTIONS, "Task history", "Your last 50 task runs: time, result, XP, catches and stops.");
        put(DESCRIPTIONS, "Alert when a task ends", "A phone notification when a task ends, or waits because the bag or storage is full.");
        put(DESCRIPTIONS, "Dark game menus", "Turns light game screens dark and their text light. New; some pictures can look different.");
        put(DESCRIPTIONS, "Dim game menus", "Darkens the bag, storage and other bright game screens.");
        put(DESCRIPTIONS, "UI scale", "Makes the map buttons bigger or smaller.");
        put(DESCRIPTIONS, "Overlay positions", "Move the map buttons, or put them all back.");
        put(DESCRIPTIONS, "Lucky Egg on Ultra and Best Friends", "Doubles the XP when a friendship levels up.");
        put(DESCRIPTIONS, "Skip cutscenes", "Skips long animations and the daily warning screens.");
        put(DESCRIPTIONS, "Bulk transfer any Pokémon", "Pick many Pokémon at once, also shiny and legendary.");
        put(DESCRIPTIONS, "Conceal username", "Shows a fake name in screenshots and streams.");
        put(DESCRIPTIONS, "Replacement name", "The name that others see on your screen.");
        put(DESCRIPTIONS, "Lower resolution", "Draws the map at half sharpness. Menus stay sharp.");
        put(DESCRIPTIONS, "Limit to 20 FPS", "Fewer frames per second. Saves the most battery.");
        put(DESCRIPTIONS, "Minimal graphics", "Hides buildings, sky, shadows and most effects.");
        put(DESCRIPTIONS, "Hide the 3D world", "Shows menus only. Good when tasks play for you.");
        put(DESCRIPTIONS, "Proximity pocket mode", "Screen off after 5 s in your pocket. PGRazor goes on.");
        put(DESCRIPTIONS, "Live map sharing", "Shows your position and catches on the PGRazor live map.");
        put(DESCRIPTIONS, "Profiles", "Save your play settings under a name and use them again with two taps.");
        put(DESCRIPTIONS, "Accounts", "Switch, add or manage your game accounts.");
        put(DESCRIPTIONS, "Export / import settings", "Save all your settings to a file, or load them.");
        put(DESCRIPTIONS, "Run log / export", "What PGRazor did, to read or to send.");
        put(DESCRIPTIONS, "Diagnostics", "Technical details to send with a bug report.");
        put(DESCRIPTIONS, "Reset order", "Puts the entries back in their first order.");
        put(DESCRIPTIONS, "Sample camera (10s)", "Records how the camera moves, for a bug report.");
        put(DESCRIPTIONS, "Capture catch/spin (60s)", "Records catches and spins, for a bug report.");
        put(DESCRIPTIONS, "Keep legendary / mythical / Ultra Beasts", "The rarest Pokémon always stay.");
        put(DESCRIPTIONS, "Keep shiny Pokemon", "Shinies always stay.");
        put(DESCRIPTIONS, "Keep event Pokemon", "Pokémon caught in an event stay.");
        put(DESCRIPTIONS, "Keep background Pokemon", "Pokémon with a special background stay.");
        put(DESCRIPTIONS, "Keep XXS", "The smallest size stays.");
        put(DESCRIPTIONS, "Keep XXL", "The biggest size stays.");
        put(DESCRIPTIONS, "Keep 0% IV (0/0/0)", "The rare \"nundo\" stays.");
        put(DESCRIPTIONS, "Keep costume Pokemon", "Pokémon that wear a costume stay.");
        put(DESCRIPTIONS, "Keep shadow Pokemon", "Shadow Pokémon stay.");
        put(DESCRIPTIONS, "Keep Dynamax Pokemon", "Pokémon that can Dynamax stay.");
        put(DESCRIPTIONS, "Keep Gigantamax Pokemon", "Pokémon that can Gigantamax stay.");
        put(DESCRIPTIONS, "Keep raid Pokemon", "Pokémon from raids stay.");
        put(DESCRIPTIONS, "Keep research Pokemon", "Pokémon from research stay.");


        put(SYNONYMS, "Location spoofing", "fake gps mock location teleport");
        put(SYNONYMS, "Coordinates & speed", "destination lat lon latitude longitude kmh walking speed");
        put(SYNONYMS, "World map", "destination map place search pin route");
        put(SYNONYMS, "Auto Rocket", "team go rocket grunt leader shadow invasion battle");
        put(SYNONYMS, "Auto Max", "max battle dynamax gigantamax power spot powerspot max particles mp station");
        put(SYNONYMS, "Auto Gym", "gym battle attack defender place team coins");
        put(SYNONYMS, "EZ Button Dailies", "daily tasks easy free box buddy hearts streak incense adventure");
        put(SYNONYMS, "Trade", "trading swap exchange accounts tag lucky automation");
        put(SYNONYMS, "PokéStop Tour", "stamp rally gpx spin stops");
        put(SYNONYMS, "Auto ball", "ball pokeball great ultra catch rate");
        put(SYNONYMS, "Auto throw", "throw catch automatic");
        put(SYNONYMS, "Transfer new catches", "transfer iv appraise candy auto");
        put(SYNONYMS, "Keep IV at or above", "iv cutoff threshold percent transfer keep minimum slider");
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
        put(SYNONYMS, "Profiles", "preset community day raid hour overnight mode save load switch configuration");
        put(SYNONYMS, "Training battles", "pvp trainer battle team leader blanche candela spark ace trainer medal practice combat");
        put(SYNONYMS, "Medal planner", "medals badges platinum gold silver bronze progress goals achievements");
        put(SYNONYMS, "Pokédex Hunter", "pokedex missing species dex complete uncaught collection region kanto johto");
        put(SYNONYMS, "Daily plan", "planner schedule queue routine timer order sequence every day automatic start");
        put(SYNONYMS, "Task history", "report log runs results statistics stats");
        put(SYNONYMS, "Alert when a task ends", "notification notify sound finished done stopped full bag storage push");
        put(SYNONYMS, "Dark game menus", "dark mode night theme invert inventory bag storage profile shop game screens");
        put(SYNONYMS, "Dim game menus", "dark mode night brightness inventory profile game screens");
        put(SYNONYMS, "UI scale", "size resize scale overlays");
        put(SYNONYMS, "Joystick radius", "joystick size diameter scale larger smaller");
        put(SYNONYMS, "Limit to 20 FPS", "fps frames battery performance");
        put(SYNONYMS, "Lower resolution", "resolution battery performance graphics");
        put(SYNONYMS, "Minimal graphics", "low graphics quality battery performance shadows buildings roads sky effects lag low end");
        put(SYNONYMS, "Hide the 3D world", "map battery performance lag low end black unattended");
        put(SYNONYMS, "Proximity pocket mode", "pocket proximity sensor screen off blackout battery");
        put(SYNONYMS, "Export / import settings", "backup restore settings");
        put(SYNONYMS, "Run log / export", "log txt diagnostics export");
        put(SYNONYMS, "Rename Pokémon", "nickname name iv tag label rank template");
        put(SYNONYMS, "Storage clean-up", "cleanup duplicates spare transfer weak iv full storage box tag review delete");
        put(SYNONYMS, "Export owned Pokemon", "dump storage pvpoke csv json backup");
        put(SYNONYMS, "Shiny Scanner (Experimental)", "shiny scan scanner notification");
        put(SYNONYMS, "Shiny Sniper", "shiny sniper shundo teleport walk to each pokémon walking non-shiny zorua species background");
    }
}
