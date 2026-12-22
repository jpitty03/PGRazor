package dev.pgrazor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The options inside each task's own dialog, by the task's row name on the Automations page, so that
 * settings search finds them too. Pure Java. Add a new dialog option here.
 */
final class TaskOptions {
    private TaskOptions() {}

    static final Map<String, String[]> ALL = new LinkedHashMap<>();

    static {
        ALL.put("EZ Button Dailies", new String[]{"Free Shop box", "Buddy hearts", "Cycle tagged buddies (max 20 swaps)", "Buddy tag", "Free Mega Evolution",
            "Free Raid Pass", "Max Particles", "Research stamp", "Daily Route", "Team Leader training", "Daily Incense walk", "Auto-catch Galarian birds", "Multi-account"});
        ALL.put("Auto-Raid", new String[]{"Raid tiers", "Raid bosses", "Per-boss limits", "Maximum raids", "Minimum players in lobby", "Lobby wait",
            "Travel to raids", "Stay within", "Stop after catching a shiny (it still counts toward the maximum)", "Use the free daily raid pass",
            "Use Premium Battle passes", "Use a Razz Berry on bonus catches", "Use a Golden Razz Berry on bonus catches", "Multi-account"});
        ALL.put("Auto Rocket", new String[]{"Battle", "Grunts", "Maximum battles", "Travel to stops", "Stay within", "Caught Pokémon", "Multi-account"});
        ALL.put("Auto Max", new String[]{"Battles", "Bosses", "Maximum battles", "Minimum trainers", "Travel to Power Spots", "Stay within",
            "Add a Pokémon to the Power Spot", "Collect Max Particles", "Multi-account"});
        ALL.put("Auto Gym", new String[]{"Gym list", "Area", "Travel to gyms", "Gyms to take down", "Place defenders (also fills open gyms)", "Defender tag",
            "No tagged Pokémon: place lowest CP", "Feed berries to your defenders", "Multi-account"});
        ALL.put("PokéStop Tour", new String[]{"Stamp PokéStops", "Max distance from start", "Time between teleports"});
        ALL.put("Rename Pokémon", new String[]{"Name", "Tagged Pokémon", "Keep names I gave", "Put old names back"});
        ALL.put("Pokédex Hunter", new String[]{"Hunt these", "Pokédex by region"});
        ALL.put("Training battles", new String[]{"Number of battles"});
        ALL.put("Daily plan", new String[]{"Start every day", "Time limit", "Add a step"});
        ALL.put("Storage clean-up", new String[]{"Keep the best", "IV at most", "Keep PvP ranks", "Take the tag off"});
    }
}
