package dev.pgrazor;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Turns the engine's status text into plain words for the player. Only for display: code that compares
 * a status must keep using the original. Pure Java.
 */
final class FriendlyStatus {
    private FriendlyStatus() {}

    private static final Map<String, String> TEXT = new HashMap<>();
    /** A game text key instead of a text, such as "bundle.general1.free.1_title". */
    private static final Pattern KEY = Pattern.compile("(?<![\\w./])[a-z][a-z0-9]*(?:[._][a-z0-9]+){2,}(?![\\w/])");

    // The map asks ten times a second for the same few texts.
    private static final Map<String, String> SEEN = new java.util.LinkedHashMap<String, String>(48, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > 32; }
    };

    static String of(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        synchronized (SEEN) {
            String text = SEEN.get(raw);
            if (text == null) SEEN.put(raw, text = plain(raw));
            return text;
        }
    }

    private static String plain(String raw) {
        StringBuilder out = new StringBuilder();
        for (String line : raw.split("\n", -1)) {
            if (out.length() > 0) out.append('\n');
            boolean first = true;
            for (String part : line.split("; ")) {
                if (!first) out.append(" · ");
                out.append(part(part)); first = false;
            }
        }
        return out.toString();
    }

    private static String part(String s) {
        String known = TEXT.get(s);
        if (known != null) return known;
        if (s.startsWith("EP: ")) return "Buddy points: " + s.substring(4);
        java.util.regex.Matcher key = KEY.matcher(s);
        if (!key.find()) return s;
        return key.replaceAll(key.group().contains("free") ? "the free box" : "a reward");
    }

    private static void say(String raw, String text) { TEXT.put(raw, text); }

    static {
        say("Waiting for game readiness", "Waiting for the map");
        say("Waiting for Autopilot support", "Getting ready");
        say("Initializing encounter support", "Getting ready");
        say("Waiting for inventory", "Reading your items");
        say("Out of red Poke Balls", "Out of Poké Balls");
        say("Pokemon storage full", "Pokémon storage is full");
        say("Item bag full", "Item bag is full");
        say("Waiting for Pokemon retry / new targets", "Looking for new Pokémon");
        say("Waiting for recent targets to expire", "Looking for new targets");
        say("Nearby Pokemon outside 40m catch range", "Pokémon near you are too far to catch");
        say("Watching nearby Pokemon and PokeStops", "Looking for Pokémon and PokéStops");
        say("Catching nearby Pokemon", "Catching a Pokémon");
        say("Spinning nearby PokeStop", "Spinning a PokéStop");
        say("Pokemon caught", "Caught it");
        say("Pokemon not caught", "It got away");
        say("PokeStop spun", "PokéStop spun");
        say("Spin unsuccessful", "The spin did not work");
        say("Request rejected", "The game refused it, trying again");
        say("Response timed out; resuming in 1 minute", "No answer from the game, trying again in 1 minute");
        say("Response timed out", "No answer from the game");
        say("resuming in 1 minute", "trying again in 1 minute");
        say("Paused: native Autopilot error", "Stopped after an error. Turn Autopilot off and on");
        say("Checking auto-transfer", "Checking your transfer rules");
        say("Transferring caught Pokemon", "Transferring the catch");
        say("Transfer error", "The transfer did not work");
        say("Kept: protected", "Kept by your rules");
        say("Caught", "Caught it");
        say("transfer inventory update timed out", "the transfer was not confirmed");
        say("Cleaning inventory", "Clearing old items");
        say("Pokemon catching disabled", "Catching is off");
        say("Autopilot actions unavailable", "Autopilot cannot act right now");
        say("Smart catch: waiting before throw", "Getting ready to throw");
        say("Smart catch: applying berry", "Feeding a berry");
        say("Smart catch: no regular balls available", "No regular balls left");
        say("Waiting for buddy data", "Waiting for your buddy");
        say("EP: waiting", "Buddy points: loading");
    }
}
