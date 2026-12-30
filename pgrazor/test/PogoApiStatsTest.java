package dev.pgrazor;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Offline checks for the PoGoAPI stats/moves/max-CP client: parsing bounds, dex-keyed objects,
 * 24-hour disk cache TTL and empty-on-error behaviour. Uses fixture files and an injected clock;
 * no network is contacted.
 */
public final class PogoApiStatsTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        check(args.length == 3, "Pass the stats, moves and max-CP fixture paths.");
        String statsJson = read(args[0]);
        String forms = "[{\"pokemon_id\":386,\"form\":\"Normal\",\"max_cp\":2000},{\"pokemon_id\":386,\"form\":\"Speed\",\"max_cp\":2300}]";
        check(PogoApiStats.parseMaxCp(forms).get(PogoApiStats.key(386,0))==2000,"alternate form must not overwrite Normal");
        String named = "[{\"pokemon_id\":1,\"form\":\"Normal\",\"fast_moves\":[\"Vine Whip\"],\"charged_moves\":[\"Power Whip\"]}]";
        check(Arrays.equals(PogoApiStats.parseMoves(named).get(PogoApiStats.key(1,0)),new String[]{"Vine Whip","Power Whip"}),"named moves");
        String movesJson = read(args[1]);
        String maxCpJson = read(args[2]);

        // --- parsing: valid entries kept, out-of-range / zero / id-less entries skipped ---
        Map<Long, PogoApiStats.Stats> stats = PogoApiStats.parseStats(statsJson);
        check(stats.size() == 3, "stats fixture yields three valid entries");
        PogoApiStats.Stats pikachu = stats.get(PogoApiStats.key(25, 0));
        check(pikachu != null && pikachu.attack == 192 && pikachu.defense == 174 && pikachu.stamina == 155,
            "default-form stats are read");
        PogoApiStats.Stats pikachuForm = stats.get(PogoApiStats.key(25, 1));
        check(pikachuForm != null && pikachuForm.attack == 200, "alternate form stats are read");
        check(stats.containsKey(PogoApiStats.key(16, 0)), "string dex ids are read");

        Map<Long, String[]> moves = PogoApiStats.parseMoves(movesJson);
        check(moves.size() == 3, "numeric and named moves");
        check(Arrays.equals(moves.get(PogoApiStats.key(25, 0)), new String[] {"221", "219", "340", "236"}),
            "quick and charge move ids are merged without duplicates");
        check(Arrays.equals(moves.get(PogoApiStats.key(16, 0)), new String[] {"219"}),
            "a single quick move is read");

        Map<Long, Integer> maxCp = PogoApiStats.parseMaxCp(maxCpJson);
        check(maxCp.size() == 3, "max-CP fixture yields three valid entries");
        check(maxCp.get(PogoApiStats.key(25, 0)) == 2545, "default-form max CP is read");
        check(maxCp.get(PogoApiStats.key(25, 1)) == 2600, "alternate-form max CP is read");

        check(PogoApiStats.parseStats("not json").isEmpty(), "garbage stats yield an empty map");
        check(PogoApiStats.parseMoves("{\"25\":").isEmpty(), "garbage moves yield an empty map");
        check(PogoApiStats.parseMaxCp("").isEmpty(), "empty max CP yields an empty map");
        check(PogoApiStats.parseMaxCp("{\"25\":2545,\"19-1\":1200}").size() == 2,
            "dex and dex-form keyed max CP objects are accepted");
        Map<Long, PogoApiStats.Stats> keyed = PogoApiStats.parseStats(
            "{\"133\":{\"base_attack\":150,\"base_defense\":170,\"base_stamina\":160}}");
        check(keyed.size() == 1 && keyed.get(PogoApiStats.key(133, 0)).attack == 150,
            "dex-keyed stats objects are accepted");

        // --- disk cache: seeded entries are served fresh for 24 hours without a request ---
        File directory = Files.createTempDirectory("pgrazor-pogoapi-test").toFile();
        final long[] clock = {1_700_000_000_000L};
        try {
            check(PogoApiStats.writeCache(directory, PogoApiStats.Kind.STATS, clock[0], "\"stats-1\"", statsJson),
                "stats cache write succeeds");
            check(PogoApiStats.writeCache(directory, PogoApiStats.Kind.MOVES, clock[0], "\"moves-1\"", movesJson),
                "moves cache write succeeds");
            check(PogoApiStats.writeCache(directory, PogoApiStats.Kind.MAX_CP, clock[0], "\"cp-1\"", maxCpJson),
                "max-CP cache write succeeds");

            PogoApiStats.install(directory, PogoApiStats.TTL_MS, () -> clock[0]);
            check(PogoApiStats.statsFor(25, 0) != null && PogoApiStats.statsFor(25, 0).attack == 192,
                "fresh stats disk entry is used");
            check(PogoApiStats.statsFor(25) != null && PogoApiStats.statsFor(25).stamina == 155,
                "default-form stats lookup works");
            check(Arrays.equals(PogoApiStats.movesFor(25, 0), new String[] {"221", "219", "340", "236"}),
                "fresh moves disk entry is used");
            check(PogoApiStats.maxCpFor(25, 1) == 2600, "fresh max-CP disk entry is used");
            check(PogoApiStats.maxCpFor(999, 0) == 0, "an unknown species reports zero max CP");

            clock[0] += 23L * 60 * 60 * 1000;
            check(PogoApiStats.statsFor(25, 0) != null, "memory entry stays valid for 23 hours");
            check(PogoApiStats.fresh(clock[0] - PogoApiStats.TTL_MS + 1, clock[0], PogoApiStats.TTL_MS),
                "an entry one millisecond younger than 24 hours is fresh");
            check(!PogoApiStats.fresh(clock[0] - PogoApiStats.TTL_MS, clock[0], PogoApiStats.TTL_MS),
                "an entry exactly 24 hours old is stale");

            char[] padding = new char[PogoApiStats.MAX_CP_BYTES + 1];
            Arrays.fill(padding, ' ');
            check(!PogoApiStats.writeCache(directory, PogoApiStats.Kind.MAX_CP, clock[0], "", maxCpJson + new String(padding)),
                "oversized max-CP bodies are refused");

            // Concurrency: a slow MOVES download must not block fresh STATS cache reads.
            check(PogoApiStats.writeCache(directory, PogoApiStats.Kind.MOVES,
                    clock[0] - PogoApiStats.TTL_MS - 1000, "\"moves-stale\"", movesJson),
                "stale moves cache write succeeds");
            PogoApiStats.install(directory, PogoApiStats.TTL_MS, () -> clock[0]);
            check(PogoApiStats.cachedMaxCpFor(25, 1) == 0, "UI lookup never opens a cold disk cache");
            PogoApiStats.maxCp();
            PogoApiStats.Fetcher savedFetcher = PogoApiStats.fetcher;
            CountDownLatch fetchStarted = new CountDownLatch(1);
            CountDownLatch fetchRelease = new CountDownLatch(1);
            PogoApiStats.fetcher = (kind, etag) -> {
                if (kind == PogoApiStats.Kind.MOVES) {
                    fetchStarted.countDown();
                    try { fetchRelease.await(10, TimeUnit.SECONDS); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                }
                return null;
            };
            try {
                Thread slow = new Thread(() -> PogoApiStats.movesFor(25, 0), "pogoapi-slow-moves");
                slow.start();
                check(fetchStarted.await(5, TimeUnit.SECONDS), "the slow moves fetch is in flight");
                long began = System.currentTimeMillis();
                check(PogoApiStats.statsFor(25, 0) != null && PogoApiStats.statsFor(25, 0).attack == 192,
                    "fresh stats are served while the moves fetch is blocked");
                check(System.currentTimeMillis() - began < 2000,
                    "a stats cache hit is not delayed by the moves download");
                check(PogoApiStats.cachedStatsFor(25, 0) != null
                        && PogoApiStats.cachedStatsFor(25, 0).attack == 192,
                    "cached-only stats lookup works without downloading");
                fetchRelease.countDown();
                slow.join(5000);
                check(!slow.isAlive(), "the slow moves load finishes after release");
                check(PogoApiStats.cachedMovesFor(25, 0).length == 4,
                    "cached-only moves lookup falls back to the stale disk entry");
                check(PogoApiStats.cachedMaxCpFor(25, 1) == 2600,
                    "cached-only max-CP lookup works without downloading");
            } finally {
                fetchRelease.countDown();
                PogoApiStats.fetcher = savedFetcher;
            }

            PogoApiStats.install(directory, 1, () -> clock[0] + PogoApiStats.TTL_MS);
            PogoApiStats.fetcher = (kind, etag) -> { throw new IllegalStateException("offline"); };
            try {
                check(PogoApiStats.statsFor(25, 0).attack == 192, "throwing fetch keeps stale stats");
                check(PogoApiStats.cachedStatsFor(25, 0).attack == 192, "offline stats available in memory");
            } finally {
                PogoApiStats.fetcher = savedFetcher;
            }
            check(PogoApiStats.parseMaxCp("{\"25\":4294967297}").isEmpty(), "wrapped CP rejected");
            check(PogoApiStats.parseMaxCp("[{\"dex\":25,\"cp\":1e30},{\"dex\":26,\"cp\":1.5}]").isEmpty(),
                "out of range or fractional CP rejected");

            // No cache directory: empty datasets, never a crash.
            PogoApiStats.install(null);
            check(PogoApiStats.stats().isEmpty(), "a missing cache directory yields no stats");
            check(PogoApiStats.statsFor(25, 0) == null, "a missing cache directory yields null stats");
            check(PogoApiStats.movesFor(25, 0).length == 0, "a missing cache directory yields no moves");
            check(PogoApiStats.maxCpFor(25, 0) == 0, "a missing cache directory yields zero max CP");
        } finally {
            File[] files = directory.listFiles();
            if (files != null) for (File file : files) file.delete();
            directory.delete();
        }
        System.out.println("PASS: PoGoAPI stats, moves, max CP and 24-hour cache");
    }
}
