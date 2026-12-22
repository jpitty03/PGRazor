package dev.pgrazor;

import java.util.HashMap;
import java.util.Map;

/**
 * Which icon stands for which feature, by the name the user sees. Pure Java, so a test can check
 * that every icon exists and that every setting has one.
 */
final class FeatureIcons {
    private FeatureIcons() {}

    /** Settings row name to icon. */
    static final Map<String, String> ROWS = new HashMap<>();
    /** Dialog title (or its start) to icon and family. */
    static final Map<String, Mark> DIALOGS = new HashMap<>();

    /** An option in a choice dialog (its first line, or the start of it) to icon and family. */
    static final Map<String, Mark> CHOICES = new HashMap<>();

    static final class Mark {
        final String icon; final Hue hue;
        Mark(String icon, Hue hue) { this.icon = icon; this.hue = hue; }
    }

    /** The icon for a settings row, or {@code fallback} when the row has none of its own. */
    static String row(String name, String fallback) {
        String key = SettingsSearch.normalize(name), icon = ROWS.get(key);
        if (icon != null) return icon;
        for (String metric : new String[]{"encounters", "catches", "pokestops spun"}) if (key.startsWith(metric + " (")) return "gauge";
        return fallback;
    }

    /** The icon and colour for a dialog title, or null. The longest matching start wins. */
    static Mark dialog(CharSequence title) { return longest(DIALOGS, title); }

    /** The icons for the options of a choice dialog, or null unless every option has one. */
    static Mark[] choices(String[] labels) {
        Mark[] marks = new Mark[labels.length];
        for (int i = 0; i < labels.length; i++) {
            int split = labels[i].indexOf('\n');
            marks[i] = longest(CHOICES, split < 0 ? labels[i] : labels[i].substring(0, split));
            if (marks[i] == null) return null;
        }
        return marks;
    }

    private static Mark longest(Map<String, Mark> map, CharSequence title) {
        String key = SettingsSearch.normalize(title == null ? "" : title.toString());
        Mark best = null; int length = 0;
        for (Map.Entry<String, Mark> e : map.entrySet())
            if (e.getKey().length() > length && key.startsWith(e.getKey())) { best = e.getValue(); length = e.getKey().length(); }
        return best;
    }

    private static void rows(String icon, String... names) { for (String n : names) ROWS.put(SettingsSearch.normalize(n), icon); }
    private static void dialogs(String icon, Hue hue, String... titles) {
        for (String t : titles) DIALOGS.put(SettingsSearch.normalize(t), new Mark(icon, hue));
    }

    private static void choices(String icon, Hue hue, String... labels) {
        for (String l : labels) CHOICES.put(SettingsSearch.normalize(l), new Mark(icon, hue));
    }

    static {
        rows("pin", "Location spoofing", "Coordinates & speed", "Overlay positions");
        rows("map", "World map", "Catch on map (tap Pokémon)", "Hide the 3D world");
        rows("game", "Show joystick");
        rows("walk", "Idle walking", "Show walking status");
        rows("target", "Game map tap", "Always hit", "Auto ball target", "Catch chance target");
        rows("radar", "Spawn booster (80 m)", "Area catch", "Area spin", "Shiny Scanner (Experimental)");
        rows("clock", "Task history", "Cooldown overlay", "Cooldown history", "Show local time", "Auto-off timer", "Stop on cooldown (estimated)", "Heal timing");
        rows("bolt", "Skip teleport confirmation", "Quick catch", "Faster catch summary", "Skip cutscenes", "Catch speed", "Auto quick attack", "High level threshold");
        rows("gauge", "Count encounters", "Heal threshold", "Limit to 20 FPS", "High CP threshold", "Auto on/off triggers");
        rows("hash", "Show the count on the map", "Show catch chance", "Encounter IV display", "Pokémon stats IV display", "Storage list IV display", "Keep level at or above", "Keep 0% IV (0/0/0)");
        rows("star", "Throw rating", "Keep legendary / mythical / Ultra Beasts", "Ultra Ball + Golden Razz for legendary & mythical", "Ultra Ball + Golden Razz for IV 90%+");
        rows("spin", "Throw variety", "Quick spin", "Auto-spin Gym discs", "Nearby PokéStops", "Reset order", "Reset map buttons", "Reset today's record", "Max candy per evolution");
        rows("curve", "Always curveball", "Curveball");
        rows("grid", "AR+ throw bonus", "Autopilot button", "Keep-all overlay button");
        rows("sparkle", "Block non-shiny", "Catch only shinies", "Ultra Ball + Golden Razz for shinies", "Keep shiny Pokemon", "Shiny Sniper", "Show rewards");
        rows("check", "Catch preview", "EZ Button Dailies");
        rows("ball", "Auto-catch Galarian birds", "Auto ball", "Auto throw", "Ball by catch chance", "Standard ball", "Highest ball", "Nearby Pokémon", "Catch only");
        rows("berry", "Catch berries & overlay", "Berry priority", "Standard berry", "Candy species (Pinap)", "Feeding priority", "Remote Gym Feeding");
        rows("trash", "Transfer new catches", "Auto-transfer items");
        rows("sliders", "Profiles", "Keep IV at or above");
        rows("clipboard", "Show button names", "Show the start guide", "Custom keep list", "Evolve species", "Research", "Keep research Pokemon", "Run log / export", "Evolve applies to");
        rows("shield", "Keep Great League PvP IVs", "Keep Ultra League PvP IVs", "Keep Master League PvP IVs", "Auto shield", "Auto Gym", "Gym Slotter & Berry Feeder", "Keep Dynamax Pokemon");
        rows("evolve", "Evolve before transferring", "Evolve stages", "Mass Evolve");
        rows("clipboard", "Rename Pokémon", "Name");
        rows("clock", "Put old names back");
        rows("shield", "Keep names I gave");
        rows("ball", "Pokémon", "Tagged Pokémon");
        rows("box", "Storage clean-up"); rows("star", "Medal planner"); rows("ball", "Pokédex Hunter", "Hunt these"); rows("pin", "Pokédex by region");
        rows("shield", "Keep PvP ranks");
        rows("sparkle", "Keep the best");
        rows("sliders", "IV at most");
        rows("clock", "Take the tag off");
        rows("clipboard", "Copy search text");
        rows("box", "Bulk transfer any Pokémon", "Reserve per berry", "Healing items");
        rows("save", "Export owned Pokemon", "Export / import settings");
        rows("calendar", "Daily plan", "Start every day", "Time limit", "Add a step", "Keep event Pokemon", "Halloween 2026", "Go Wild November 2026");
        rows("map", "Keep background Pokemon", "Catch only backgrounds");
        rows("size", "Joystick radius", "UI scale", "Keep XXS", "Keep XXL");
        rows("user", "Keep costume Pokemon", "Replacement name");
        rows("moon", "Keep shadow Pokemon", "Dark theme", "Dim game menus", "Dark game menus", "Proximity pocket mode");
        rows("max", "Keep Gigantamax Pokemon", "Auto Max", "Auto Max attack", "Nearby Power Spots (Max Particles)");
        rows("bell", "Alert when a task ends", "Autopilot status", "Push notifications");
        rows("egg", "Auto Lucky Egg", "Lucky Egg on Ultra and Best Friends", "Auto incubate", "Egg Preview");
        rows("star", "Auto Star Piece", "Add an owned sticker");
        rows("sword", "Smart battling", "Battle until defeated");
        rows("fire", "Auto charged attack");
        rows("walk", "Auto dodge");
        rows("heart", "Smart healing", "Revive fainted Pokémon", "Run the Buddy Emotion Engine", "Show EP overlay");
        rows("raid", "Auto-Raid", "Keep raid Pokemon");
        rows("flag", "Auto Rocket");
        rows("route", "PokéStop Tour", "Incubator priority");
        rows("gift", "Exchange gifts with Mateo", "Auto open gifts", "Auto send gifts", "Send & Open Gifts", "Open gifts your buddy brings back");
        rows("pin", "Pin postcards for Vivillon medal");
        rows("users", "Friends", "Trade", "Accounts");
        rows("eyeoff", "Hide buttons in game menus", "Conceal username", "Minimal graphics");
        rows("battery", "Lower resolution");
        rows("cloud", "Live map sharing");
        // Options in the task dialogs.
        rows("star", "Raid tiers", "Battles", "Min IV", "Catch only shiny", "Use Premium Battle passes");
        rows("raid", "Raid bosses", "Bosses", "Free Raid Pass", "Per-boss limits");
        rows("hash", "Maximum raids", "Maximum battles", "Gyms to take down", "Encounter limit");
        rows("users", "Minimum players in lobby", "Minimum trainers", "Multi-account", "Auto-accept requests", "Share my friend code");
        rows("clock", "Lobby wait", "Time between teleports", "Extra wait after cooldown", "Inactive");
        rows("walk", "Travel", "Travel to raids", "Travel to stops", "Travel to gyms", "Travel to Power Spots", "Walk to each Pokémon", "Daily Incense walk", "Visit only");
        rows("radar", "Stay within", "Area", "Max distance from start", "Scan for shinies", "PGRazor feed", "Speed");
        rows("sword", "Battle", "Team Leader training", "Training battles", "Number of battles");
        rows("user", "Grunts", "Trade with");
        rows("ball", "Caught Pokémon", "Species", "Catch non-shiny too (needed for Zorua)", "Catch reward Pokémon", "Auto-catch research encounters", "Throws (Autopilot rating, curveball)");
        rows("sparkle", "Stop after catching a shiny (it still counts toward the maximum)");
        rows("check", "Use the free daily raid pass", "Research stamp", "Auto-claim completed field research", "Stamp PokéStops");
        rows("berry", "Nanab Berry reserve (0–1000)", "Razz Berry reserve (0–1000)", "Use a Razz Berry on bonus catches", "Use a Golden Razz Berry on bonus catches", "Feed berries to your defenders", "Also feed surplus Pinap berries", "Auto-feed berries to your Gym defenders", "Feed remote Gyms", "Berries (Autopilot feeds one)");
        rows("shield", "Place defenders (also fills open gyms)", "Auto-deploy to open Gym slots", "Run Gym Slotter & Berry Feeder");
        rows("clipboard", "Gym list", "Defender tag", "Buddy tag", "Auto-claim Special research", "Auto-claim Timed research", "Auto-claim weekly, pass and other tasks");
        rows("gauge", "No tagged Pokémon: place lowest CP", "No tagged Pokémon", "Level");
        rows("max", "Collect Max Particles", "Max Particles");
        rows("box", "Add a Pokémon to the Power Spot", "Free Shop box", "Open even when item bag is full");
        rows("heart", "Buddy hearts");
        rows("spin", "Cycle tagged buddies (max 20 swaps)", "Spin PokéStops (waits for cooldown)");
        rows("evolve", "Free Mega Evolution", "Evolve a new catch, then transfer");
        rows("route", "Daily Route");
        rows("map", "LivePokeMap (sign-in)", "LivePokeMap area", "Backgrounds only", "Snapshots (buddy or wild)", "Import GPX");
        rows("search", "PoGoCoordinates (slow)", "PoGoCoordinates");
        rows("radar", "Nearby"); rows("map", "LivePokeMap"); rows("fire", "Hot raids");
        rows("bell", "Phone notification", "Show gym automation overlay");
        rows("pause", "Stop walking when found", "Hold it (pause checks until caught or dismissed)");
        rows("trash", "Auto-delete selected tasks", "Remove this tag after each confirmed evolution");
        rows("play", "Complete tasks automatically");
        rows("bolt", "LivePokeMap refresh");
        rows("route", "Route", "Routes to walk"); rows("pin", "Stops"); rows("spin", "Loop route"); rows("save", "Save this route");
        rows("raid", "Raids"); rows("flag", "Rocket"); rows("max", "Max Battles"); rows("shield", "Gyms"); rows("map", "Show the overlay");
        rows("moon", "Background"); rows("target", "Tap on an item"); rows("back", "Reset the overlay");
        rows("sliders", "Global settings"); rows("pin", "Sync location", "PokéStops"); rows("user", "Add account", "Reset sign-in choices"); rows("box", "Import PTC accounts (CSV)");
        rows("bolt", "Quick attack"); rows("fire", "Charged attack"); rows("walk", "Dodge"); rows("shield", "Shield"); rows("max", "Max attack");
        rows("size", "Follow the UI scale"); rows("users", "Join our Discord");
        rows("bug", "Diagnostics", "Sample camera (10s)", "Capture catch/spin (60s)");

        dialogs("pin", Hue.MOVE, "Coordinates", "Go to", "Travel", "Teleport", "Edit location", "Find a place", "Nearby here");
        dialogs("star", Hue.MOVE, "Favorites", "Add to Favorites", "Rename");
        dialogs("fire", Hue.MOVE, "Hotspots", "Browse by category");
        dialogs("map", Hue.MOVE, "World map");
        dialogs("clock", Hue.AUTO, "Task history");
        dialogs("sliders", Hue.APP, "Profiles", "Save profile", "Rename profile");
        dialogs("clock", Hue.MOVE, "Teleport cooldown", "Cooldown", "Record action", "Extra wait", "Time between");
        dialogs("walk", Hue.MOVE, "Auto-walk", "Autowalk", "Route run", "Walk speed", "Start “");
        dialogs("route", Hue.MOVE, "Walk Routes", "In-game Routes", "GPX routes", "Choose a route", "Saved routes", "Save route", "Stop route", "PokéStop Tour");
        dialogs("radar", Hue.EXPLORE, "Feeds", "Nearby", "Live", "PoGoCoordinates", "Hot raids", "Search radius", "Auto refresh");
        dialogs("sliders", Hue.EXPLORE, "Filters", "Filter presets", "Minimum IV", "Min IV", "Raid tiers");
        dialogs("sparkle", Hue.CATCH, "Shiny Sniper", "Shiny Scanner", "Shiny");
        dialogs("spin", Hue.EXPLORE, "Autopilot");
        dialogs("ball", Hue.CATCH, "Standard ball", "Highest ball", "Catch");
        dialogs("berry", Hue.CATCH, "Berry", "Standard berry", "Candy species", "Feeding priority", "Reserve per berry");
        dialogs("trash", Hue.KEEP, "Auto-transfer", "Delete", "Remove");
        dialogs("shield", Hue.KEEP, "Custom keep list", "Keep");
        dialogs("evolve", Hue.KEEP, "Batch evolution", "Mass Evolve", "Selected species");
        dialogs("clipboard", Hue.KEEP, "Rename Pokémon", "Name", "Your own template", "Pokémon to rename", "Put back");
        dialogs("box", Hue.KEEP, "Storage clean-up", "Keep the best", "IV at most", "Keep PvP ranks", "Tag", "Take the tag off?");
        dialogs("raid", Hue.BATTLE, "Auto-Raid", "Travel to raids");
        dialogs("flag", Hue.BATTLE, "Auto Rocket");
        dialogs("max", Hue.BATTLE, "Auto Max", "Max Battles");
        dialogs("shield", Hue.BATTLE, "Auto Gym", "Gym");
        dialogs("berry", Hue.BATTLE, "Remote Gym Feeding");
        dialogs("heart", Hue.SOCIAL, "Buddy");
        dialogs("gift", Hue.SOCIAL, "Send & Open Gifts");
        dialogs("users", Hue.SOCIAL, "Friends", "Trade");
        dialogs("play", Hue.AUTO, "Automation");
        dialogs("check", Hue.AUTO, "EZ Button Dailies", "Daily");
        dialogs("clipboard", Hue.AUTO, "Research");
        dialogs("sword", Hue.BATTLE, "Training battles");
        dialogs("star", Hue.KEEP, "Medal planner"); dialogs("ball", Hue.CATCH, "Pokédex Hunter");
        dialogs("calendar", Hue.AUTO, "Daily plan", "Steps", "Add a step", "Time limit", "Choose a tour");
        dialogs("calendar", Hue.EXPLORE, "Events", "Halloween", "Go Wild");
        dialogs("user", Hue.APP, "Accounts", "Add account", "Import PTC", "Conceal username", "Set up");
        dialogs("eyeoff", Hue.APP, "Hide overlay");
        dialogs("sliders", Hue.APP, "Overlay");
        dialogs("cloud", Hue.APP, "Live map sharing");
        dialogs("sparkle", Hue.APP, "What's new", "What’s new");
        dialogs("save", Hue.APP, "Export", "Settings backup");

        choices("radar", Hue.EXPLORE, "Nearby");
        choices("map", Hue.EXPLORE, "LivePokeMap", "Show on map");
        choices("search", Hue.EXPLORE, "PoGoCoordinates");
        choices("fire", Hue.BATTLE, "Hot raids");
        choices("save", Hue.MOVE, "Save route", "Export route");
        choices("box", Hue.MOVE, "Import GPX");
        choices("route", Hue.MOVE, "Saved routes");
        choices("pin", Hue.MOVE, "Teleport");
        choices("walk", Hue.MOVE, "Walk");
        choices("clipboard", Hue.APP, "Rename");
        choices("trash", Hue.BATTLE, "Delete");
        choices("ball", Hue.CATCH, "Catch / ball throw");
        choices("berry", Hue.CATCH, "Berry feeding");
        choices("spin", Hue.EXPLORE, "PokéStop spin");
        choices("shield", Hue.BATTLE, "Gym placement / feeding");
        choices("sword", Hue.BATTLE, "Gym battle");
        choices("curve", Hue.APP, "Accessory action");
        choices("moon", Hue.EXPLORE, "Halloween 2026");
        choices("calendar", Hue.EXPLORE, "Go Wild November 2026");
    }
}
