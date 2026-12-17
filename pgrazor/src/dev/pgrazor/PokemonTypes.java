package dev.pgrazor;

/** The game's Pokémon types by HoloPokemonType number (1 Normal .. 18 Fairy), with their usual colours. */
final class PokemonTypes {
    private PokemonTypes() {}

    static final String[] NAMES = {"", "Normal", "Fighting", "Flying", "Poison", "Ground", "Rock", "Bug", "Ghost", "Steel",
        "Fire", "Water", "Grass", "Electric", "Psychic", "Ice", "Dragon", "Dark", "Fairy"};
    private static final int[] COLORS = {0xff9e9e9e, 0xffa8a77a, 0xffc22e28, 0xffa98ff3, 0xffa33ea1, 0xffe2bf65, 0xffb6a136,
        0xffa6b91a, 0xff735797, 0xffb7b7ce, 0xffee8130, 0xff6390f0, 0xff7ac74c, 0xfff7d02c, 0xfff95587, 0xff96d9d6,
        0xff6f35fc, 0xff705746, 0xffd685ad};

    static boolean valid(int type) { return type >= 1 && type <= 18; }
    static String name(int type) { return valid(type) ? NAMES[type] : ""; }
    static int color(int type) { return valid(type) ? COLORS[type] : COLORS[0]; }
}
