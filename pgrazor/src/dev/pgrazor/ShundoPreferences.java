package dev.pgrazor;

import java.util.Properties;

/** Backups can contain a subset of settings, including only the older Sniper keys. */
final class ShundoPreferences {
    private ShundoPreferences() {}

    static void prepareImport(Properties incoming, Properties merged) {
        if (incoming.containsKey("shundoGap") && !incoming.containsKey("shundoGapMs"))
            merged.remove("shundoGapMs");
        if (incoming.containsKey("shundoMinIv") && !incoming.containsKey("shundoHunt"))
            merged.remove("shundoHunt");
    }
}
