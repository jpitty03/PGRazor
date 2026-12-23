package dev.pgrazor;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The shadow Pokémon a Team GO Rocket grunt or leader may leave to catch, as text for the stop details. */
final class RocketCatches {
    private RocketCatches() {}

    /** {@code key} is who stands at the stop, as {@link RocketLineups#key} names them. */
    static String text(RocketLineups lineups, String key, long now) {
        if (key.isEmpty()) return "Possible catches: unknown, the game didn't say who is here.";
        RocketLineups.Snapshot list = lineups.snapshot();
        boolean failing = lineups.failing();
        if (list == null) return failing ? "Possible catches: couldn't load the lineup list." : "Possible catches: loading…";
        String who = null;
        for (String name : list.opponents.keySet()) if (RocketLineups.key(name).equals(key)) { who = name; break; }
        boolean current = list.current(now);
        StringBuilder out = new StringBuilder(current ? "Possible catches" : "Old list, probably wrong by now. Possible catches");
        if (who == null) out.append(": this opponent isn't in the lineup list.");
        else {
            Map<String, Boolean> catches = catches(list.opponents.get(who));
            out.append(" from ").append(who).append(catches.size() > 1 ? " (you get one):\n" : ":\n");
            if (catches.isEmpty()) out.append("none listed");
            String separator = "";
            for (Map.Entry<String, Boolean> c : catches.entrySet()) {
                out.append(separator).append(c.getKey()).append(c.getValue() ? " ✨" : ""); separator = ", ";
            }
            if (catches.containsValue(true)) out.append("\n✨ can be shiny");
        }
        String day = new SimpleDateFormat("MMM d", Locale.getDefault()).format(new Date(list.confirmedMs));
        return out.append("\nLeekDuck via ScrapedDuck, last checked ").append(day).append('.')
            .append(failing ? " Offline: couldn't check for a newer list." : "")
            .append(current ? " Lineups rotate, so this may be out of date." : "").toString();
    }

    /** Name -> can be shiny, in slot order. The same Pokémon may stand in several slots. */
    private static Map<String, Boolean> catches(List<List<RocketLineups.Option>> slots) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (List<RocketLineups.Option> slot : slots) for (RocketLineups.Option o : slot)
            if (o.catchable && !o.name.isEmpty()) out.merge(o.name, o.shiny, Boolean::logicalOr);
        return out;
    }
}
