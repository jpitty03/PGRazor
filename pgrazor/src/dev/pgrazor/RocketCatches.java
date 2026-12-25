package dev.pgrazor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One entry per named form, in slot order. A later slot may add shiny eligibility. */
final class RocketCatches {
    static final class Entry {
        final String name;
        final int dex;
        final boolean shiny;

        Entry(RocketLineups.Option option, Entry earlier) {
            name = option.name;
            dex = earlier != null && earlier.dex > 0 ? earlier.dex : option.dex;
            shiny = option.shiny || (earlier != null && earlier.shiny);
        }
    }

    final List<Entry> entries = new ArrayList<>();
    final String opponent, message;
    final boolean offline, stale;
    final long checked;

    RocketCatches(RocketLineups.Snapshot list, boolean failing, String key, long now) {
        offline = failing;
        stale = list != null && !list.current(now);
        checked = list == null ? 0 : list.confirmedMs;
        String who = "";
        if (list != null && !key.isEmpty()) {
            for (String name : list.opponents.keySet()) {
                if (RocketLineups.key(name).equals(key)) { who = name; break; }
            }
        }
        opponent = who;
        if (key.isEmpty()) message = "The game hasn't identified this opponent.";
        else if (list == null) message = failing ? "Couldn't load the lineup." : "Loading possible catches…";
        else if (who.isEmpty()) message = "This opponent isn't in the lineup list.";
        else {
            Map<String, Entry> unique = new LinkedHashMap<>();
            for (List<RocketLineups.Option> slot : list.opponents.get(who)) {
                for (RocketLineups.Option o : slot) {
                    if (o.catchable && !o.name.isEmpty()) unique.put(o.name, new Entry(o, unique.get(o.name)));
                }
            }
            entries.addAll(unique.values());
            message = entries.isEmpty() ? "No catches listed for this opponent." : "";
        }
    }
}
