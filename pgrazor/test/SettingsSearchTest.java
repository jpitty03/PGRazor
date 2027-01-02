package dev.pgrazor;

import java.util.List;

/** Host-JVM checks for the settings search catalogue. No Android runtime is involved. */
public final class SettingsSearchTest {
    public static void main(String[] args) {
        normalization();
        cleanNames();
        ranking();
        catchingLabels();
        transferCutoffs();
        matching();
        synonyms();
        discord();
        emptyQueries();
        System.out.println("SettingsSearch: normalization, cleaning, ranking, synonyms, multi-token, category and empty states pass");
    }

    private static void normalization() {
        eq("pokemon go", SettingsSearch.normalize("  Pokémon GO  "));
        eq("pokemon", SettingsSearch.normalize("POKÉMON"));
        eq("favorites", SettingsSearch.normalize("Favorites"));
        eq("", SettingsSearch.normalize(null));
        eq("", SettingsSearch.normalize("   "));
    }

    private static void cleanNames() {
        eq("Throw rating", SettingsSearch.cleanName("Throw rating: Great"));
        eq("Evolve stages", SettingsSearch.cleanName("Evolve: all available stages"));
        eq("Evolve applies to", SettingsSearch.cleanName("Applies to: current transfer rules"));
        eq("Evolve species", SettingsSearch.cleanName("Selected species (3)"));
        eq("Autoball threshold", SettingsSearch.cleanName("  Autoball threshold: 90%  "));
        eq("", SettingsSearch.cleanName(null));
    }

    private static void ranking() {
        SettingsSearch search = new SettingsSearch();
        int first = search.add("Autoball threshold", "Catching", "Catching", 1);
        int exact = search.add("Autoball", "Catching", "Catching", 1);
        search.add("Standard ball", "Catching", "Catching", 1);
        eq("0", Integer.toString(first));
        eq("1", Integer.toString(exact));
        eq("3", Integer.toString(search.size()));

        List<SettingsSearch.Entry> hits = search.find("autoball");
        eq("3", Integer.toString(hits.size()));
        eq("Autoball", hits.get(0).name);
        eq("Autoball threshold", hits.get(1).name);
        // Description matches rank after every name match, so a broader row stays last.
        eq("Standard ball", hits.get(2).name);
        eq("1", Integer.toString(hits.get(0).page));

        // A token that is not in a name still matches its description or synonyms.
        List<SettingsSearch.Entry> descriptionHits = search.find("cheapest ball");
        eq("1", Integer.toString(descriptionHits.size()));
        eq("Autoball", descriptionHits.get(0).name);
    }

    private static void transferCutoffs() {
        SettingsSearch search = new SettingsSearch();
        search.add("Keep IV at or above", "Transfer on catch", "Pokémon & Transfer", 2);
        search.add("Keep level at or above", "Transfer on catch", "Pokémon & Transfer", 2);
        search.add("Keep shiny Pokémon", "Always keep", "Pokémon & Transfer", 2);
        search.add("Shiny minimum IV", "Always keep", "Pokémon & Transfer", 2);
        eq("Keep level at or above", single(search.find("level slider")));
        eq("Keep IV at or above", single(search.find("iv slider")));
        eq("Keep shiny Pokémon", search.find("keep shiny pokemon").get(0).name);
        eq("Shiny minimum IV", single(search.find("shiny minimum IV")));
    }

    private static void catchingLabels() {
        SettingsSearch search = new SettingsSearch();
        search.add("Autoball threshold", "Catch chance & ball choice", "Catch & Collect", 1);
        search.add("Autoball threshold", "Catching", "Autopilot", 2);
        search.add("Autoball", "Catching", "Autopilot", 2);
        search.add("Auto-spin Gyms", "Catching", "Autopilot", 2);
        search.add("Ultra Ball by CP", "Catching", "Autopilot", 2);
        search.add("Ultra Ball by level", "Catching", "Autopilot", 2);
        eq("2", Integer.toString(search.find("auto ball target").size()));
        eq("2", Integer.toString(search.find("catch chance target").size()));
        eq("Autoball threshold", single(search.find("autopilot autoball threshold")));
        eq("Autoball threshold", single(search.find("collect autoball threshold")));
        eq("Autoball", single(search.find("ball by catch chance")));
        eq("Auto-spin Gyms", single(search.find("auto-spin gym discs")));
        eq("Ultra Ball by CP", single(search.find("high CP threshold")));
        eq("Ultra Ball by level", single(search.find("high level threshold")));
    }

    private static void matching() {
        SettingsSearch catalogue = new SettingsSearch();
        catalogue.add("Dark theme", "Interface", "Display & Performance", 4);
        catalogue.add("Location spoofing", "Location & movement", "Location & Map", 0);
        catalogue.add("Show joystick", "Location & movement", "Location & Map", 0);

        List<SettingsSearch.Entry> theme = catalogue.find("DARK");
        eq("1", Integer.toString(theme.size()));
        eq("Dark theme", theme.get(0).name);

        // Category text is searchable.
        List<SettingsSearch.Entry> performance = catalogue.find("performance");
        eq("1", Integer.toString(performance.size()));
        eq("Dark theme", performance.get(0).name);

        // Group text is searchable, and every token must match.
        List<SettingsSearch.Entry> movement = catalogue.find("location movement");
        eq("2", Integer.toString(movement.size()));
        List<SettingsSearch.Entry> joystick = catalogue.find("movement joystick");
        eq("1", Integer.toString(joystick.size()));
        eq("Show joystick", joystick.get(0).name);
        catalogue.add("Walking speed", "Location & movement", "Location & Map", 0);
        catalogue.add("World map", "Location & movement", "Location & Map", 0);
        eq("Walking speed", single(catalogue.find("custom speed")));
        eq("Walking speed", single(catalogue.find("kmh slider")));
        eq("World map", single(catalogue.find("coordinates")));

        catalogue.add("Skip cutscenes", "Interface", "Display & Performance", 4);
        eq("Skip cutscenes", single(catalogue.find("stamp rally")));
        catalogue.add(SettingsSearch.cleanName("Overlay scale: 50%"), "Interface", "Display & Performance", 4);
        catalogue.add(SettingsSearch.cleanName("Settings scale: 100%"), "Interface", "Display & Performance", 4);
        eq("Overlay scale", single(catalogue.find("overlay scale")));
        eq("Settings scale", single(catalogue.find("font size")));
        eq("2", Integer.toString(catalogue.find("ui scale").size()));

        // Case and accents fold for every surface, including names.
        SettingsSearch accented = new SettingsSearch();
        accented.add("Pokémon stats IV display", "Display", "Catching", 2);
        eq("1", Integer.toString(accented.find("POKEMON").size()));
        eq("1", Integer.toString(accented.find("pokémon").size()));
    }

    private static void synonyms() {
        SettingsSearch search = new SettingsSearch();
        search.add("Location spoofing", "Location & movement", "Location & Map", 0);
        search.add("Dark theme", "Interface", "Display & Performance", 4);
        search.add("Autopilot status", "Autopilot", "Autopilot", 3);
        eq("Location spoofing", single(search.find("fake gps")));
        eq("Location spoofing", single(search.find("mock location")));
        eq("Dark theme", single(search.find("light mode")));
        eq("Autopilot status", single(search.find("hide banner")));
    }

    private static void discord() {
        SettingsSearch search = new SettingsSearch();
        search.add("Manage modules", "", "Modules", 10);
        search.add("Discord account", "Discord", "Accounts & Backup", 9);
        eq("Discord account", search.find("discord").get(0).name);
        for (String query : new String[]{"discord login", "sign in with discord", "log out", "join server"})
            eq("Discord account", single(search.find(query)));

        eq("Sign in with Discord", DiscordState.from(false, false, "").shortcut);
        eq("Signing in…", DiscordState.from(false, true, "old error").action);
        eq("Retry Discord sign-in", DiscordState.from(false, false, "timeout").action);
        eq("Sign out of Discord", DiscordState.from(true, true, "").action);
        for (DiscordState state : DiscordState.values()) {
            if (!state.showShortcut(false, false) || state.showShortcut(true, false)
                    || state.showShortcut(false, true) != (state == DiscordState.SIGNED_IN))
                throw new AssertionError(state);
        }
    }

    private static void emptyQueries() {
        SettingsSearch search = new SettingsSearch();
        search.add("Autoball", "Catching", "Catching", 1);
        eq("0", Integer.toString(search.find("").size()));
        eq("0", Integer.toString(search.find("   ").size()));
        eq("0", Integer.toString(search.find(null).size()));
        eq("0", Integer.toString(search.find("helicopter").size()));
        eq("1", Integer.toString(search.find("ball").size()));
    }

    private static String single(List<SettingsSearch.Entry> hits) {
        eq("1", Integer.toString(hits.size()));
        return hits.get(0).name;
    }

    private static void eq(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
    }
}
