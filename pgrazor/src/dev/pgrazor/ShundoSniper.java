package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Shiny Sniper: walks or teleports to wild Pokémon from the feeds (100% IV by default;
 * a lower Min IV widens the search for players who want shinies whatever their IVs), has the
 * native half (shundo.cpp) open each one in a background encounter to see whether it is shiny, and catches
 * only shinies, or with "Catch non-shiny too" everything that matches. A
 * shiny is held in its encounter where it was found until the cooldown estimate there reaches zero (an
 * open encounter outlives the spawn timer), then caught; after that the search goes on. Autopilot can run alongside walking searches. It is never saved as on: it is off
 * after every restart.
 */
public final class ShundoSniper {
    private ShundoSniper() {}
    static final long MIN_LEFT_MS = 150_000, RESULT_TIMEOUT_MS = 180_000, POGO_MS = 30_000,
        SETTLE_MS = 2_000, RETRY_MS = 60_000;
    // Every start waits this long before the first move, whatever the gap, so the card can show where
    // the first spawn is (and the player can stop) before anything moves.
    static final long START_DELAY_MS = 3_000;
    static final int MAX_CANDIDATES = 6000, RECENT = 8, MAX_SPECIES = 500;
    // The shortest time between two teleports, chosen by the user (seconds; 0 = right away).
    static final int[] GAPS = {0, 10, 30, 60, 90};
    static final String[] GAP_LABELS = {"Right away", "10 seconds", "30 seconds", "60 seconds", "90 seconds"};
    // A spawn with an encounter id is checked in about 2 s, so "Right away" can mean hundreds of teleports an
    // hour: a new install starts at 10 seconds.
    static final int DEFAULT_GAP = 10;
    // How far from where the sniper started a spawn may be, in km; 0 is no limit.
    static final int[] MAX_KMS = {0, 1, 5, 10, 25, 50, 100, 500};
    static final String[] MAX_KM_LABELS = {"No limit", "1 km", "5 km", "10 km", "25 km", "50 km", "100 km", "500 km"};
    // Below 100% IV, LivePokeMap uses a local search around the player's current position. So does PogoMap.fr,
    // unless a max distance is set: it then searches all of it.
    static final int[] MIN_IVS = {100, 90, 80, 0};
    static final String[] MIN_IV_LABELS = {"100% only", "90% or more", "80% or more", "Any IV"};
    // Nearby can also poll the shared endpoint four times a minute.
    static final long SHARED_MS = 60_000;
    // The PGRazor feed: one server polls LivePokeMap's whole-map 100% IV list and publishes it as a compact
    // file, {"v":1,"fetched_ms":..,"interval_s":..,"hundos":[[encounter_id,dex,form,lat,lon,despawn_ms,cp,level],..]},
    // so no LivePokeMap sign-in is needed. About 130 KB gzipped; ShundoPacing decides how often it is read.
    // It is read through SniperAccess (GET /v1/sniper/feed on the PGRazor Live server), which serves it to
    // signed-in members of the PGRazor Discord server only.

    /**
     * One spawn from a feed; coordinates are NaN until PoGoCoordinates reveals them. A spot is a
     * spawn listed without an encounter id: its encounter field holds a spot key ("s" + 16 hex digits) and
     * native finds it by species and place, then checks its IVs.
     */
    static final class Target {
        final String key, encounter, name, source, revealCode; final int dex; long expiresAt; final boolean spot; double lat, lon;
        ShundoPacing.Timer timer;
        Target(String key, String encounter, int dex, String name, String source, double lat, double lon, long expiresAt, String revealCode) {
            this(key, encounter, dex, name, source, lat, lon, expiresAt, revealCode, false);
        }
        Target(String key, String encounter, int dex, String name, String source, double lat, double lon, long expiresAt, String revealCode, boolean spot) {
            this.key = key; this.encounter = encounter; this.dex = dex; this.name = name; this.source = source;
            this.lat = lat; this.lon = lon; this.expiresAt = expiresAt; this.revealCode = revealCode; this.spot = spot;
            timer = ShundoPacing.Timer.fromFeed(spot ? "spot" : null, expiresAt);
        }
        boolean located() { return CooldownState.valid(lat, lon); }
    }

    private static final Object LOCK = new Object();
    private static volatile boolean enabled;
    private static boolean useFeed = true, useLive = true, usePogo = true, usePogoMap = true, usePlateau;
    private static String plateauNote = "";
    private static IPlateauData plateauSnapshot;
    private static long plateauGeneration;
    // The species to search for (dex numbers); empty means every species.
    private static final ShundoSpeciesFilter filter = new ShundoSpeciesFilter(MAX_SPECIES);
    private static final java.util.TreeSet<Integer> species = filter.chosen;
    // Never searched for, whatever the species list says.
    private static final java.util.TreeSet<Integer> excluded = filter.excluded;
    // Exclude a Pokémon's whole evolution family once the sniper has caught it.
    private static boolean excludeCaught;
    private static int gapSeconds = DEFAULT_GAP;
    private static boolean walkToTargets;
    private static volatile boolean encounterIdOnly;
    private static int maxKm;
    private static int minIv;
    // Minutes waited past the cooldown estimate before a held catch: the estimate is not the server's timer,
    // and a catch on the dot fled (Community Day report). Only the sniper uses it.
    static final int[] EXTRA_MINS = {0, 1, 2, 3, 5};
    static final int DEFAULT_EXTRA_MIN = 2;
    private static int extraMin = DEFAULT_EXTRA_MIN;
    // Catch every match, shiny or not; off means shinies only. Zorua is searched for only while this is on.
    private static boolean catchAll;
    private static boolean useTransferRules;
    // Empty keeps the original Golden Razz then Razz order. Scoped to Sniper catches only.
    private static String berryOverride = "";
    // Only a Pokémon with a location or special background is caught: a shiny, or with catchAll any match.
    private static boolean backgroundsOnly;
    // Spawns this session opened and left because they were not shiny: turning catchAll on offers them again.
    private static final ArrayDeque<Target> passed = new ArrayDeque<>();
    private static int liveIntervalSeconds = ShundoPacing.LIVE_DEFAULT_S;
    // The part of the map a 100% IV LivePokeMap read asks for; a max distance narrows it further.
    private static String liveArea = ShundoPacing.LIVE_WORLD;
    private static long lastTeleport;  // when the last teleport was made, ms
    // Where the player was when this run found the map, and when its first move may happen.
    private static double startLat = Double.NaN, startLon = Double.NaN;
    private static long startAt;
    // The PGRazor feed is the server's file plus moonani's list, which each phone reads itself (moonani
    // blocks server addresses); both are counted and shown as one feed.
    private static volatile String feedNote = "";
    // With the Live map sharers' encounters, also counted in the same feed.
    private static volatile int serverSeen, moonaniSeen, sharedSeen, sharedBelowFloor;
    private static volatile boolean moonaniDown, sharedDown;
    private static volatile String readinessWait = "";
    // The spawn being checked: the request number and encounter id native reads, and when it was sent.
    private static long request, targetSince, nextPick, nextLive, nextPogo, nextPogoMap, nextMoonani, nextShared, lastFeed, lastLive, liveGen;
    private static boolean feedFailed;
    private static final ShundoPacing.EmptyStops emptyStops = new ShundoPacing.EmptyStops();
    private static Target target;
    // Keep a queued move or an unfinished walk separate from the encounter exposed by config().
    private static Target destination;
    // A mode change applies to the next selection, including while an encounter is held.
    private static boolean walkingTarget;
    private static ShundoWalk walk;
    // A Pokémon to catch, held in its encounter (heldShiny: a shiny); go once a catch here needs no cooldown.
    private static boolean holding, go, heldShiny, heldBackground;
    // The wild Pokemon the last "not found" saw, and where: the same ones seen again after a jump of over
    // 1 km mean the game stopped following teleports (seen after some fresh launches; a restart fixes it).
    private static Set<String> lastMissingSeen = new HashSet<>();
    private static double lastMissingLat = Double.NaN, lastMissingLon = Double.NaN;
    private static final Map<String, Target> candidates = new LinkedHashMap<>();
    // Spawns already picked (encounter id -> its despawn time, ms), so each is checked once. An id is only
    // kept until shortly after its spawn despawns (it cannot appear again) and is saved per account, so a
    // game restart does not check live spawns twice.
    private static final Map<String, Long> attempted = new LinkedHashMap<>();
    // Where spawns already picked were (dex, lat, lon, despawn), so a spot that a feed with ids (or another
    // spot feed) already sent the sniper to is not checked twice. In memory only; ids cover restarts.
    private static final ArrayDeque<double[]> triedPlaces = new ArrayDeque<>();
    static final int MAX_TRIED_PLACES = 2000;
    static final double SAME_SPAWN_KM = 0.05;
    static final long SAME_SPAWN_MS = 180_000;
    static final long TRIED_GRACE_MS = 5 * 60_000, TRIED_UNKNOWN_MS = 60 * 60_000;
    static final String TRIED_FILE = "shundo-tried.txt";
    private static boolean triedLoaded;
    private static final ArrayDeque<String> recent = new ArrayDeque<>();
    private static int checked, shinies, caught, visits, missed;
    private static double targetKm;
    // The on-map card (ShundoOverlay): shown once the sniper is started; its close button stops the
    // sniper and hides it.
    private static volatile boolean overlayShown;
    private static String status = "";
    private static volatile String liveNote = "", pogoNote = "", pogoMapNote = "";
    private static ScheduledExecutorService worker;
    private static SniperSharing session; // identity protects a restarted run from late network replies
    private static LiveFeedClient live;
    private static PogoFeedClient pogo;
    private static PogoMapClient pogoMap;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static volatile JSONObject speciesNames;  // dex number -> name, loaded once on the worker

    public static void read(Properties p) {
        synchronized (LOCK) {
            useFeed = !"false".equals(p.getProperty("shundoFeed"));
            useLive = !"false".equals(p.getProperty("shundoLive"));
            usePogo = !"false".equals(p.getProperty("shundoPogo"));
            usePogoMap = !"false".equals(p.getProperty("shundoPogoMap"));
            usePlateau = "true".equals(p.getProperty("shundoIPlateau"));
            species.clear(); species.addAll(parseSpecies(p.getProperty("shundoSpecies", "")));
            excluded.clear(); excluded.addAll(parseSpecies(p.getProperty("shundoExcludeSpecies", "")));
            excludeCaught = "true".equals(p.getProperty("shundoExcludeCaught"));
            gapSeconds = gap(p.getProperty("shundoGap", String.valueOf(DEFAULT_GAP)));
            walkToTargets = "true".equals(p.getProperty("shundoWalk"));
            applyEncounterIdOnly("true".equals(p.getProperty("shundoEncounterIdOnly")));
            maxKm = maxKm(p.getProperty("shundoMaxKm", "0"));
            catchAll = "true".equals(p.getProperty("shundoCatchAll"));
            useTransferRules = "true".equals(p.getProperty("shundoUseTransferRules"));
            minIv = minIv(p.getProperty("shundoMinIv", catchAll ? "100" : "0"));
            berryOverride = BerryPriority.standardOrEmpty(p.getProperty("shundoBerries", ""));
            extraMin = extraMin(p.getProperty("shundoExtraMin", String.valueOf(DEFAULT_EXTRA_MIN)));
            backgroundsOnly = "true".equals(p.getProperty("shundoBackgrounds"));
            liveIntervalSeconds = ShundoPacing.liveInterval(p.getProperty("shundoLiveInterval", String.valueOf(ShundoPacing.LIVE_DEFAULT_S)));
            liveArea = ShundoPacing.liveArea(p.getProperty("shundoLiveArea"));
        }
    }
    public static void write(Properties p) {
        synchronized (LOCK) {
            p.setProperty("shundoFeed", String.valueOf(useFeed));
            p.setProperty("shundoLive", String.valueOf(useLive));
            p.setProperty("shundoPogo", String.valueOf(usePogo));
            p.setProperty("shundoPogoMap", String.valueOf(usePogoMap));
            p.setProperty("shundoIPlateau", String.valueOf(usePlateau));
            p.setProperty("shundoSpecies", speciesList());
            p.setProperty("shundoExcludeSpecies", excludedList());
            p.setProperty("shundoExcludeCaught", String.valueOf(excludeCaught));
            p.setProperty("shundoGap", String.valueOf(gapSeconds));
            p.setProperty("shundoWalk", String.valueOf(walkToTargets));
            p.setProperty("shundoEncounterIdOnly", String.valueOf(encounterIdOnly));
            p.setProperty("shundoMaxKm", String.valueOf(maxKm));
            p.setProperty("shundoMinIv", String.valueOf(minIv));
            p.setProperty("shundoCatchAll", String.valueOf(catchAll));
            p.setProperty("shundoUseTransferRules", String.valueOf(useTransferRules));
            p.setProperty("shundoBerries", berryOverride);
            p.setProperty("shundoExtraMin", String.valueOf(extraMin));
            p.setProperty("shundoBackgrounds", String.valueOf(backgroundsOnly));
            p.setProperty("shundoLiveInterval", String.valueOf(liveIntervalSeconds));
            p.setProperty("shundoLiveArea", liveArea);
        }
    }
    /** A saved gap if it is one of GAPS, else 0 (right away). */
    static int gap(String raw) {
        for (int g : GAPS) if (String.valueOf(g).equals(raw)) return g;
        return 0;
    }
    /** A saved distance if it is one of MAX_KMS, else 0 (no limit). */
    static int maxKm(String raw) {
        for (int km : MAX_KMS) if (String.valueOf(km).equals(raw)) return km;
        return 0;
    }
    /** A saved IV floor if it is one of MIN_IVS, else 100. */
    static int minIv(String raw) {
        for (int iv : MIN_IVS) if (String.valueOf(iv).equals(raw)) return iv;
        return 100;
    }
    private static String minIvLabel() {
        synchronized (LOCK) {
            for (int i = 0; i < MIN_IVS.length; i++) if (MIN_IVS[i] == minIv) return "Min IV: " + MIN_IV_LABELS[i];
            return "Min IV: " + MIN_IV_LABELS[0];
        }
    }
    // Under LOCK: the IV words of the idle line ("100% IV ", "90%+ IV ", or nothing for any IV).
    private static String ivWords() { return minIv >= 100 ? "100% IV " : minIv > 0 ? minIv + "%+ IV " : ""; }
    // Under LOCK: whether a feed row's IV passes the floor (unknown IV passes only "Any IV").
    private static boolean ivOk(boolean known, double iv) { return minIv <= 0 || (known && iv >= minIv); }
    private static String maxKmLabel() {
        synchronized (LOCK) {
            for (int i = 0; i < MAX_KMS.length; i++) if (MAX_KMS[i] == maxKm) return "Max distance from start: " + MAX_KM_LABELS[i];
            return "Max distance from start: " + MAX_KM_LABELS[0];
        }
    }
    /** A saved extra wait if it is one of EXTRA_MINS, else the default. */
    static int extraMin(String raw) {
        for (int m : EXTRA_MINS) if (String.valueOf(m).equals(raw)) return m;
        return DEFAULT_EXTRA_MIN;
    }
    private static String extraLabel() {
        synchronized (LOCK) { return "Extra wait after cooldown: " + (extraMin == 0 ? "None" : "+" + extraMin + " min"); }
    }
    private static String gapLabel() {
        synchronized (LOCK) {
            for (int i = 0; i < GAPS.length; i++) if (GAPS[i] == gapSeconds) return "Time between teleports: " + GAP_LABELS[i];
            return "Time between teleports: " + GAP_LABELS[0];
        }
    }
    private static String liveIntervalLabel() {
        synchronized (LOCK) {
            for (int i = 0; i < ShundoPacing.LIVE_INTERVALS.length; i++)
                if (ShundoPacing.LIVE_INTERVALS[i] == liveIntervalSeconds)
                    return "LivePokeMap refresh: " + ShundoPacing.LIVE_INTERVAL_LABELS[i];
            return "LivePokeMap refresh: " + ShundoPacing.LIVE_INTERVAL_LABELS[3];
        }
    }
    /** The dex numbers of a comma list, ignoring anything that isn't one (1..2000), at most MAX_SPECIES. */
    static java.util.TreeSet<Integer> parseSpecies(String raw) {
        java.util.TreeSet<Integer> ids = new java.util.TreeSet<>();
        if (raw == null || raw.length() > 10_000) return ids;
        for (String token : raw.split(",")) {
            if (ids.size() >= MAX_SPECIES) break;
            String t = token.trim();
            if (!t.matches("[1-9][0-9]{0,3}")) continue;
            int id = Integer.parseInt(t);
            if (id <= 2000) ids.add(id);
        }
        return ids;
    }
    static String speciesList() {
        synchronized (LOCK) { return ShundoSpeciesFilter.list(species); }
    }
    static String excludedList() {
        synchronized (LOCK) { return ShundoSpeciesFilter.list(excluded); }
    }
    // The species picker's save: drops queued spawns of species no longer wanted and re-reads the feeds
    // now, so spawns of newly added species come in without waiting for the next poll.
    static void setSpecies(String value) {
        int count;
        synchronized (LOCK) {
            species.clear(); species.addAll(parseSpecies(value)); count = species.size();
            liveNote = feedNote = pogoNote = pogoMapNote = plateauNote = "";
            if (count > 0) candidates.values().removeIf(t -> !species.contains(t.dex));
            lastFeed = lastLive = nextLive = nextPogo = nextPogoMap = nextMoonani = nextShared = 0; liveGen++; pogoTurn = 0;
            if (enabled && target == null && destination == null) status = looking();
        }
        Control.saveSettings();
        Control.event("shundo-sniper", "species " + (count == 0 ? "all" : count + " selected"));
    }
    // The exclude picker's save: applies the player's edits, since a catch can exclude a family while the
    // picker is open. Otherwise like setSpecies, and gives up a walk to a species just excluded.
    // False, with nothing changed, when the list would get too long.
    static boolean editExcluded(String opened, String saved) {
        int count;
        synchronized (LOCK) {
            if (!filter.editExcluded(parseSpecies(opened), parseSpecies(saved))) return false;
            count = excluded.size();
            liveNote = feedNote = pogoNote = pogoMapNote = plateauNote = "";
            candidates.values().removeIf(t -> excluded.contains(t.dex));
            if (walk != null && destination != null && excluded.contains(destination.dex)) {
                walk.cancel(Control.engine); walk = null; destination = null;
            }
            lastFeed = lastLive = nextLive = nextPogo = nextPogoMap = nextMoonani = nextShared = 0; liveGen++; pogoTurn = 0;
            if (enabled && target == null && destination == null) status = looking();
        }
        Control.saveSettings();
        Control.event("shundo-sniper", "excluded species " + count);
        return true;
    }
    // Under LOCK, after a confirmed catch: excludes the family; returns what to add to the result line.
    private static String excludeCaughtFamily(int dex) {
        if (!excludeCaught) return "";
        if (!filter.excludeFamily(dex)) {
            Control.event("shundo-sniper", "exclude list full, family of #" + dex + " not added");
            return " · not excluded, the list is full";
        }
        candidates.values().removeIf(t -> excluded.contains(t.dex));
        main.post(Control::saveSettings);  // it takes Control's lock, which must not be taken under LOCK
        Control.event("shundo-sniper", "excluded the family of #" + dex);
        return " · family excluded";
    }
    // The Min IV picker's save: queued spawns below a raised floor were listed by the feeds without their IV
    // kept, so the queue is dropped and the feeds read again now with the new floor.
    static void setMinIv(int value, Runnable after) {
        synchronized (LOCK) {
            if (minIv == value) { if (after != null) after.run(); return; }
            if (catchAll && value < minIv) offerPassed();
            minIv = value; candidates.clear();
            liveNote = feedNote = pogoNote = pogoMapNote = plateauNote = "";
            lastFeed = lastLive = nextLive = nextPogo = nextPogoMap = nextMoonani = nextShared = 0; liveGen++; pogoTurn = 0;
            if (enabled && target == null && destination == null) status = looking();
        }
        Control.saveSettings();
        if (after != null) after.run();
        Control.event("shundo-sniper", "min iv " + (value == 0 ? "any" : value + "%"));
    }
    // The max distance picker's save: drops queued spawns now out of range and re-reads the feeds now,
    // since spawns past the old limit were never queued.
    static void setMaxKm(int value) {
        synchronized (LOCK) {
            if (maxKm == value) return;
            maxKm = value;
            liveNote = feedNote = pogoNote = pogoMapNote = plateauNote = "";
            candidates.values().removeIf(t -> t.located() && outOfRange(t.lat, t.lon));
            lastFeed = lastLive = nextLive = nextPogo = nextPogoMap = nextMoonani = nextShared = 0; liveGen++; pogoTurn = 0;
            if (enabled && target == null && destination == null) status = looking();
        }
        Control.saveSettings();
        Control.event("shundo-sniper", "max distance " + (value == 0 ? "off" : value + " km"));
    }
    // Under LOCK: spawns that were left may be checked again (what is caught has changed).
    private static void offerPassed() {
        if (passed.isEmpty()) return;
        for (Target t : passed) {
            attempted.remove(t.encounter);
            triedPlaces.removeIf(p -> (int) p[0] == t.dex && p[1] == t.lat && p[2] == t.lon);
        }
        passed.clear(); saveTried();
    }
    private static String berries() {
        synchronized (LOCK) { return berryOverride; }
    }
    private static void selectBerry(int id) {
        synchronized (LOCK) {
            String next = BerryPriority.select(berryOverride, id, BerryPriority::validVgpId);
            if (next.equals(berryOverride)) return;
            berryOverride = next;
        }
        Control.saveSettings();
    }

    /** "Catch non-shiny too". On: the spawns left as not shiny, and Zorua, are wanted again. Off: one held for it is let go. */
    static void setCatchAll(boolean on) {
        synchronized (LOCK) {
            if (catchAll == on) return;
            catchAll = on;
            if (on) {
                offerPassed();
                lastFeed = lastLive = nextLive = nextPogo = nextPogoMap = nextMoonani = nextShared = 0; liveGen++; pogoTurn = 0;
            } else if (target != null && holding && !heldShiny && !go) done(target.name + " · let go");
            if (enabled && target == null && destination == null) status = looking();
        }
        Control.saveSettings();
        Control.event("shundo-sniper", "catch non-shiny " + (on ? "ON" : "OFF"));
    }
    /** "Backgrounds only". Off: spawns left for having no background are wanted again. On: one held without a background is let go. */
    static void setBackgroundsOnly(boolean on) {
        synchronized (LOCK) {
            if (backgroundsOnly == on) return;
            backgroundsOnly = on;
            if (!on) {
                offerPassed();
                lastFeed = lastLive = nextLive = nextPogo = nextPogoMap = nextMoonani = nextShared = 0; liveGen++; pogoTurn = 0;
            } else if (target != null && holding && !heldBackground && !go) done(target.name + " · let go");
            if (enabled && target == null && destination == null) status = looking();
        }
        Control.saveSettings();
        Control.event("shundo-sniper", "backgrounds only " + (on ? "ON" : "OFF"));
    }
    // Under LOCK, including when importing settings. A held encounter already has a real ID.
    private static void applyEncounterIdOnly(boolean on) {
        if (encounterIdOnly == on) return;
        encounterIdOnly = on;
        if (on) {
            candidates.values().removeIf(t -> t.spot);
            if (destination != null && destination.spot) {
                if (walk != null) walk.cancel(Control.engine);
                walk = null; destination = null;
            }
            if (target != null && target.spot && !holding && !go) done("Skipped spawn without an encounter ID");
        }
        lastFeed = 0;
        feedNote = "";
        if (enabled && target == null && destination == null) status = looking();
    }
    // Under LOCK: which PoGoCoordinates search runs next (see pogoSpecies).
    private static int pogoTurn;
    /**
     * The species for the next PoGoCoordinates search: empty for all species, null to skip (none of the
     * chosen species is searchable). The service caps each search (25 for VIP), so with a few species
     * each search asks for one of them in turn and gets its own full share; with many, up to 100 per
     * search, in turn.
     */
    static List<Integer> pogoSpecies() {
        synchronized (LOCK) {
            List<Integer> ids = filter.searchIds();
            if (ids == null || ids.isEmpty()) return ids;
            int chunk = ids.size() <= 6 ? 1 : 100, chunks = (ids.size() + chunk - 1) / chunk;
            int i = Math.floorMod(pogoTurn++, chunks);
            return new ArrayList<>(ids.subList(i * chunk, Math.min(ids.size(), (i + 1) * chunk)));
        }
    }
    /** A wild Zorua copies the buddy's look, shiny flag included, so its own shininess can't be checked: it is only taken with catchAll. */
    static final int ZORUA = 570;
    // Under LOCK: whether a spawn of this species is wanted.
    private static boolean wanted(int dex) { return (catchAll || dex != ZORUA) && filter.wants(dex); }
    // Under LOCK: the idle line, naming the species filter when one is set.
    private static String looking() {
        if (filter.nothingLeft()) return "Every chosen species is excluded";
        java.util.TreeSet<Integer> left = filter.remaining();
        if (!catchAll && left.size() == 1 && left.first() == ZORUA) return "Zorua needs \"Catch non-shiny too\"";
        String within = maxKm > 0 ? " within " + maxKm + " km" : "";
        String iv = ivWords();
        return species.isEmpty() ? "Looking for " + iv + "Pokémon" + within
            : left.size() == 1 ? "Looking for " + iv + cachedName(left.first()) + within
            : "Looking for " + iv + "Pokémon (" + left.size() + " species)" + within;
    }
    // A species name only if the table is already loaded (this runs on the main thread too).
    private static String cachedName(int dex) {
        JSONObject names = speciesNames;
        String name = names == null ? "" : names.optString(Integer.toString(dex), "");
        return name.isEmpty() ? "#" + dex : name;
    }
    private static String startLabel() { return enabled ? "Stop Shiny Sniper" : "Start Shiny Sniper"; }
    private static String speciesLabel() {
        synchronized (LOCK) { return "Species: " + (species.isEmpty() ? "All" : species.size() + " selected"); }
    }
    private static String excludedLabel() {
        synchronized (LOCK) { return "Exclude species: " + (excluded.isEmpty() ? "None" : excluded.size() + " selected"); }
    }
    public static boolean active() { return enabled; }
    private static boolean walkingLocked() { return destination == null && target == null ? walkToTargets : walkingTarget; }
    static boolean pausesVgp() { synchronized (LOCK) { return enabled && !walkingLocked(); } }
    // Another catch can finish before a queued sighting becomes our destination. Match the
    // exact encounter, so a second spawn of the same species nearby stays eligible.
    static void noteWildCatch(String rawId, long despawn) {
        if (!enabled) return;
        String id = ShundoPacing.encounterId(rawId);
        if (id == null) return;
        synchronized (LOCK) {
            if (!enabled || !walkingLocked()) return;
            long now = System.currentTimeMillis();
            attempted.put(id, despawn > now ? despawn : now + TRIED_UNKNOWN_MS);
            if (attempted.size() % 128 == 0) pruneTried(now);
            passed.removeIf(t -> id.equals(t.encounter));
            candidates.remove(id);
            if (destination != null && id.equals(destination.encounter)) {
                if (walk != null) walk.cancel(Control.engine);
                walk = null; destination = null; status = looking();
            } else if (target != null && !go && id.equals(target.encounter)) {
                done(target.name + " · already caught");
            }
        }
    }
    /** The card's black screen: it covers the game (PGRazor's overlays stay on top) while the sniper runs. */
    private static volatile boolean dark;
    static boolean dark() { return dark && enabled; }
    static void setDark(boolean on) {
        if (on && !enabled) on = false;
        if (dark == on) return;
        dark = on;
        Control.event("shundo-sniper", "black screen " + (on ? "ON" : "OFF"));
    }

    /**
     * "S1|<request>|<encounter id>|<go>|<running>|<keep>|<bg>" while a spawn is being checked, or for a spot
     * "S2|<request>|<dex>|<lat>|<lon>|<go>|<running>|<keep>|<bg>|<floor>" (native finds that species nearest the point with at least floor percent IV), else
     * "S1|0|0|0|<running>|-1|0" (transport slot 19). keep is -1 for shinies only, else Min IV; bg 1 is backgrounds only. running blocks the player's own taps on map Pokémon,
     * PokéStops and gyms. A walking destination with request zero reserves the spawn for Sniper without
     * starting an encounter until arrival. Active targets can append |B= followed by the ordered berry IDs
     * and a final |T=1 to apply Auto Transfer settings to a successful catch.
     */
    public static String config() {
        synchronized (LOCK) {
            if (!enabled) return "S1|0|0|0|0|-1|0";
            Target selected = target;
            if (selected == null && walkingTarget) selected = destination;
            if (selected == null) return "S1|0|0|0|1|-1|0";
            long check = target == null ? 0 : request;
            int send = target != null && go ? 1 : 0;
            int keep = catchAll ? minIv : -1, bg = backgroundsOnly ? 1 : 0;
            String targetConfig = selected.spot
                ? String.format(Locale.US, "S2|%d|%d|%.7f|%.7f|%d|1|%d|%d|%d", check, selected.dex, selected.lat, selected.lon, send, keep, bg, spotFloor(selected))
                : "S1|" + check + "|" + selected.encounter + "|" + send + "|1|" + keep + "|" + bg;
            if (check == 0) return targetConfig;
            if (!berryOverride.isEmpty()) targetConfig += "|B=" + berryOverride;
            return useTransferRules ? targetConfig + "|T=1" : targetConfig;
        }
    }

    /** The lowest IV percent the Pokémon at a spot can have: PogoMap.fr lists from Min IV, the PGRazor feed 100% IV only. */
    private static int spotFloor(Target t) { return PogoMapClient.NAME.equals(t.source) ? minIv : 100; }

    static boolean runningOrPending() {
        synchronized (LOCK) { return enabled || resumeAt != 0; }
    }

    static void stopForSharing(String reason) {
        synchronized (LOCK) {
            if (enabled || resumeAt != 0) stopLocked(reason);
        }
    }

    private static void stopLocked(String reason) {
        enabled = false;
        resumeAt = 0;
        resetRunLocked();
        stopWorker();
        status = "Stopped. " + reason;
        Control.event("shundo-sniper", status);
    }

    static void setEnabled(Context context, boolean on) {
        if(on&&!Control.desiredEnabled()){Toast.makeText(context,Control.NEEDS_SPOOFING,Toast.LENGTH_SHORT).show();return;}
        if(on&&!SniperAccess.signedIn(context)){Toast.makeText(context,SniperAccess.NEEDS_SIGN_IN,Toast.LENGTH_LONG).show();return;}
        if(on&&AutoRaid.running()){Toast.makeText(context,"Stop Auto-Raid first.",Toast.LENGTH_SHORT).show();return;}
        if(on&&AutoRocket.running()){Toast.makeText(context,"Stop Auto Rocket first.",Toast.LENGTH_SHORT).show();return;}
        if(on&&AutoMax.running()){Toast.makeText(context,"Stop Auto Max first.",Toast.LENGTH_SHORT).show();return;}
        if(on&&AutoGym.running()){Toast.makeText(context,"Stop Auto Gym first.",Toast.LENGTH_SHORT).show();return;}
        if(on&&StampRally.running()){Toast.makeText(context,"Stop PokéStop Tour first.",Toast.LENGTH_SHORT).show();return;}
        if (on && !hasSource()) { Toast.makeText(context, "Pick a connected source first.", Toast.LENGTH_SHORT).show(); return; }
        if (on && !LiveShare.ready()) {
            synchronized (LOCK) { stopLocked(LiveShare.unavailable()); }
            if (context instanceof Activity && !LiveShare.serverPaused()) {
                Activity activity = (Activity) context;
                LiveShare.offerSharing(activity, () -> setEnabled(activity, true));
            } else Toast.makeText(context, LiveShare.unavailable(), Toast.LENGTH_LONG).show();
            return;
        }
        synchronized (LOCK) {
            resumeAt = 0;  // pressing Start or closing the card replaces a pending automatic start
            if (on == enabled) return;
            if (on && !LiveShare.ready()) { stopLocked(LiveShare.unavailable()); return; }
            if (on) { app = context.getApplicationContext(); startLocked(); }
            else { enabled = false; resetRunLocked(); status = ""; stopWorker(); }
        }
        Control.event("shundo-sniper", on ? "ON" : "OFF");
    }

    // Under LOCK: forget the spawn in progress and every timer, as a fresh start does.
    private static void resetRunLocked() {
        dark = false; readinessWait = "";
        serverSeen = moonaniSeen = sharedSeen = sharedBelowFloor = 0;
        sharedDown = moonaniDown = false;
        plateauSnapshot = null;
        liveNote = feedNote = pogoNote = pogoMapNote = plateauNote = "";
        holding = go = heldShiny = heldBackground = false; targetSince = 0;
        if (walk != null) walk.cancel(Control.engine);
        walk = null; destination = target = null;
        candidates.clear(); nextPick = nextLive = nextPogo = nextPogoMap = nextMoonani = nextShared = lastFeed = lastLive = 0; liveGen++; feedFailed = false;
        startLat = startLon = Double.NaN; startAt = 0;
    }

    // Under LOCK, with app set: what pressing Start does.
    private static void startLocked() {
        enabled = true; resetRunLocked();
        status = "Checking Shiny Sniper access...";
        SniperSharing run = new SniperSharing();
        session = run;
        LiveShare.requestReport();
        overlayShown = true;
        if (!triedLoaded) { triedLoaded = true; loadTried(System.currentTimeMillis()); }
        live = new LiveFeedClient(new LiveFeedSession(app));
        pogo = new PogoFeedClient(LiveFeedSession.pogoCoordinates(app));
        pogoMap = new PogoMapClient(LiveFeedSession.pogoMap(app));
        worker = Executors.newSingleThreadScheduledExecutor();
        worker.scheduleWithFixedDelay(() -> tick(run), 0, 1, TimeUnit.SECONDS);
    }

    // When the map gets stuck the sniper stops, then starts again by itself after a random 5 to 10 minutes,
    // as pressing Start does (that brings the map back). 0 = no automatic start pending.
    static final long RESUME_MIN_MS = 5 * 60_000L, RESUME_MAX_MS = 10 * 60_000L;
    private static long resumeAt;

    /** The wait before the automatic start: RESUME_MIN_MS..RESUME_MAX_MS for random in [0, 1). */
    static long resumeDelay(double random) {
        double r = random < 0 || random >= 1 || Double.isNaN(random) ? 0.5 : random;
        return RESUME_MIN_MS + (long) (r * (RESUME_MAX_MS - RESUME_MIN_MS));
    }

    private static void resumeLater(long delay) {
        main.postDelayed(() -> {
            Context context;
            synchronized (LOCK) {
                if (resumeAt == 0 || enabled || System.currentTimeMillis() < resumeAt - 1000) return;
                resumeAt = 0; context = app;
            }
            if (context == null) return;
            Control.event("shundo-sniper", "RESUME after stuck map");
            setEnabled(context, true);
        }, delay);
    }

    // Under LOCK: stops the feed worker and its network clients.
    private static void stopWorker() {
        if (worker != null) worker.shutdownNow();
        if (live != null) live.cancel();
        if (pogo != null) pogo.cancel();
        if (pogoMap != null) pogoMap.cancel();
        session = null; worker = null; live = null; pogo = null; pogoMap = null;
        lastMissingSeen = new HashSet<>(); lastMissingLat = lastMissingLon = Double.NaN;
        emptyStops.reset();
    }

    /** Native "shundo-sniper" events for the spawn being checked. */
    public static void publish(String detail) {
        try {
            JSONObject o = new JSONObject(detail);
            if ("blocked".equals(o.optString("phase"))) { blockedToast(o.optString("what")); return; }
            synchronized (LOCK) {
                if (target == null || o.optLong("request") != request) return;
                String phase = o.optString("phase"), name = target.name, message = o.optString("message");
                switch (phase) {
                    case "throttle": case "refresh-failed": case "blocked": case "block-unavailable": case "probe": case "probe-error": case "spawn": return;  // diagnostics, not a result
                    case "matched": {
                        // A spot's real encounter id: never check it again from a feed that has ids.
                        String id = ShundoPacing.encounterId(o.optString("id"));
                        if (id != null) { attempted.put(id, target.expiresAt > 0 ? target.expiresAt : System.currentTimeMillis() + TRIED_UNKNOWN_MS); candidates.remove(id); saveTried(); }
                        return;
                    }
                    case "not-hundo": missed++; done(name + " " + ivs(o) + " · not the " + spotFloor(target) + "% IV one"); return;
                    case "looking": targetSince = System.currentTimeMillis(); status = "Checking " + name + " (" + target.source + ")"; return;
                    case "shiny": shinies++; mapWorks(); heldShiny = holding = true; heldBackground = o.optBoolean("background"); go = false; targetSince = System.currentTimeMillis(); status = held() + " Waiting for cooldown"; return;
                    case "keep":
                        checked++; mapWorks();
                        // The box was just unticked, or a Zorua turned up where another species was listed.
                        if (!catchAll || (o.optBoolean("zorua") && !wanted(ZORUA))) { pass(); done(name + " " + ivs(o) + " · not shiny"); return; }
                        heldShiny = false; holding = true; heldBackground = o.optBoolean("background"); go = false; targetSince = System.currentTimeMillis(); status = held() + " Waiting for cooldown"; return;
                    case "checked": checked++; mapWorks(); pass(); done(name + " " + ivs(o) + " · " + checkedNote(message)); return;
                    case "caught": caught++; done(name + (heldShiny ? " · shiny, caught (" : " · caught (") + message + ")"
                        // A Zorua can be listed as another species, or look like one when it was listed as Zorua.
                        + excludeCaughtFamily(o.optInt("species") == ZORUA ? ZORUA : target.dex)); return;
                    case "fled": done(name + (heldShiny ? " · shiny, " : " · ") + message.toLowerCase(Locale.US)); return;
                    case "missing": {
                        // A direct refusal tells us nothing about whether the map loaded.
                        if (o.optInt("closed_replies", 0) > 0) {
                            missed++;
                            done(name + " · encounter closed repeatedly");
                            return;
                        }
                        Set<String> seen = new HashSet<>();
                        JSONArray ids = o.optJSONArray("ids");
                        for (int i = 0; ids != null && i < ids.length(); i++) seen.add(ids.optString(i));
                        boolean moved = CooldownState.valid(lastMissingLat, lastMissingLon)
                            && CooldownState.distance(lastMissingLat, lastMissingLon, target.lat, target.lon) > 1;
                        boolean stuck = moved && !seen.isEmpty() && !java.util.Collections.disjoint(seen, lastMissingSeen);
                        // An empty map has no ids to compare, so the check above cannot see it: count those stops.
                        boolean empty = emptyStops.missed(o.optInt("seen", seen.size()), o.optInt("scans"));
                        lastMissingSeen = seen; lastMissingLat = target.lat; lastMissingLon = target.lon;
                        missed++;
                        done(name + " · not found here");
                        if ((stuck || empty) && app != null) {
                            enabled = false; resetRunLocked(); stopWorker();
                            long delay = resumeDelay(Math.random());
                            resumeAt = System.currentTimeMillis() + delay;
                            status = "Map stuck. Starting again at " + android.text.format.DateFormat.getTimeFormat(app).format(new java.util.Date(resumeAt)) + ".";
                            Control.event("shundo-sniper", (stuck ? "OFF: game not following teleports" : "OFF: map not loading") + "; resume in " + delay / 1000 + " s");
                            resumeLater(delay);
                        } else if (stuck || empty) {
                            enabled = false; stopWorker();
                            status = stuck ? "Stopped: the game stopped following teleports. Restart Pokémon GO, then turn Shiny Sniper on again."
                                : "Stopped: the map stopped loading Pokémon. Restart Pokémon GO, then turn Shiny Sniper on again.";
                            Control.event("shundo-sniper", stuck ? "OFF: game not following teleports" : "OFF: map not loading");
                        }
                        return;
                    }
                    default: done(name + " · " + (message.isEmpty() ? phase : message));
                }
            }
        } catch (Exception ignored) {}
    }
    // Under LOCK: an encounter opened here, so the map is following teleports.
    private static void mapWorks() { lastMissingSeen = new HashSet<>(); lastMissingLat = lastMissingLon = Double.NaN; emptyStops.reset(); }
    // Under LOCK: remembers the spawn being left as not shiny.
    private static void pass() { passed.addLast(target); while (passed.size() > MAX_TRIED_PLACES) passed.removeFirst(); }
    // Under LOCK: the held Pokémon, as its status line starts.
    private static String held() { return (heldShiny ? "Shiny " : "") + target.name + (heldBackground ? " (background)" : "") + (heldShiny ? "!" : ":"); }
    private static String checkedNote(String message) {
        switch (message) {
            case "Below Min IV": return "below Min IV";
            case "No background": return "shiny, no background";
            case "Below Min IV or no background": return "below Min IV or no background";
            default: return "not shiny";
        }
    }
    private static long lastBlockedToast;
    // A tap the player made on the map while the sniper runs was ignored: say so, at most every 3 s.
    private static void blockedToast(String what) {
        long now = System.currentTimeMillis();
        if (app == null || now - lastBlockedToast < 3000) return;
        lastBlockedToast = now;
        String thing = "pokestop".equals(what) ? "PokéStop" : "gym".equals(what) ? "Gym" : "Pokémon";
        main.post(() -> Toast.makeText(app, "Shiny Sniper is running: " + thing + " taps are blocked. Stop it from its card to play.",
            Toast.LENGTH_SHORT).show());
    }
    private static String ivs(JSONObject o) {
        JSONArray iv = o.optJSONArray("iv");
        return iv == null || iv.length() != 3 ? "" : iv.optInt(0) + "/" + iv.optInt(1) + "/" + iv.optInt(2);
    }
    // Under LOCK: the check is over; the next target waits a moment for the game to settle.
    private static void done(String line) {
        recent.addFirst(line); while (recent.size() > RECENT) recent.removeLast();
        target = null; holding = go = heldShiny = heldBackground = false; status = looking(); nextPick = System.currentTimeMillis() + SETTLE_MS;
    }

    private static void tick(SniperSharing run) {
        try {
            synchronized (LOCK) {
                if (!enabled || session != run) return;
                if (!LiveShare.ready()) { stopLocked(LiveShare.unavailable()); return; }
                long elapsed = android.os.SystemClock.elapsedRealtime(), retryAt = LiveShare.retryAt();
                switch (run.action(elapsed, retryAt)) {
                    case STOP:
                        stopLocked(run.stopReason(elapsed, retryAt));
                        return;
                    case WAIT: return;
                    default: break;
                }
            }
            long now = System.currentTimeMillis();
            if (!checkReadiness()) return;
            // A long walk can outlast the sharing window. Recheck before advancing to the encounter.
            boolean recheckWalk;
            synchronized (LOCK) {
                if (session != run) return;
                recheckWalk = walk != null && now - lastFeed >= ShundoPacing.FEED_MS;
                if (recheckWalk) lastFeed = now;
            }
            if (recheckWalk) {
                try { readFeed(run, now, false); }
                catch (Exception e) { if (accessFailure(run, e)) return; }
            }
            double lat = Control.currentLatitude(), lon = Control.currentLongitude();
            synchronized (LOCK) {
                if (!enabled || session != run || !LiveShare.ready()) return;
                // The start delay counts from when the map is ready, not from the tap.
                if (!CooldownState.valid(startLat, startLon) && CooldownState.valid(lat, lon)) { startLat = lat; startLon = lon; startAt = now + START_DELAY_MS; }
                if (destination != null) {
                    if (walk != null) advanceWalk(now, lat, lon);
                    return;
                }
                if (target != null) {
                    if (holding) {
                        // Only time the submitted catch. Waiting for cooldown can legitimately take longer.
                        if (go && now - targetSince > RESULT_TIMEOUT_MS) {
                            enabled = false; resumeAt = 0; resetRunLocked(); stopWorker();
                            status = "Stopped. Catch result unknown. Check the game before restarting.";
                            Control.event("shundo-sniper", status);
                        } else hold(now);
                        return;
                    }
                    if (now - targetSince > RESULT_TIMEOUT_MS) done(target.name + " · no answer from the game");
                    else return;
                }
            }
            fetch(run, now, lat, lon);
            if (now >= nextPick) {
                // The user's minimum time between teleports, counted from the last one, and the start delay.
                long wait;
                synchronized (LOCK) {
                    if (session != run || !run.allowed() || !LiveShare.ready()) return;
                    wait = (walkToTargets ? startAt : Math.max(lastTeleport + gapSeconds * 1000L, startAt)) - now;
                    if (wait > 0) {
                        double[] km = {0};
                        Target next = nearest(now, lat, lon, km, null);
                        long seconds = (wait + 999) / 1000;
                        status = next == null ? (walkToTargets ? "Starting in " : "Next teleport in ") + seconds + " s"
                            : "Next: " + next.name + " · " + km(km[0]) + " away · in " + seconds + " s";
                    }
                }
                if (wait <= 0) pick(run, now, lat, lon);
            }
        } catch (Throwable error) {
            Control.event("shundo-sniper", "tick failed: " + error);
        }
    }

    private static boolean checkReadiness() {
        String wait = ShundoPacing.waitReason(Control.canEnable(), Control.locationKnown(), Control.active(),
                AccountProfiles.allowed(), Control.automationReady());
        if (!wait.equals(readinessWait)) {
            readinessWait = wait;
            Control.event("shundo-sniper", wait.isEmpty() ? "readiness restored" : wait);
        }
        return wait.isEmpty();
    }

    // Under LOCK: a held Pokémon is caught once the cooldown estimate where it is (the player stays put)
    // reaches zero. An open encounter outlives the spawn timer, so it is held however long that takes.
    private static void hold(long now) {
        if (go) return;
        long wait = Cooldown.remainingWith(extraMin * 60_000L);
        if (wait <= 0) { go = true; targetSince = now; status = held() + " Catching…"; return; }
        long seconds = (wait + 999) / 1000;
        status = String.format(Locale.US, "%s Catching in %d:%02d (cooldown)", held(), seconds / 60, seconds % 60);
    }

    // Only a successful feed check can release the wait. Do not reuse candidates from before a refusal.
    private static boolean accessFailure(SniperSharing run, Exception error) {
        synchronized (LOCK) {
            if (session != run) return true;
            if (error instanceof SniperAccess.Denied) {
                stopLocked(((SniperAccess.Denied) error).notMember
                        ? "Join the PGRazor Discord server, then sign in again." : "Sign in with Discord again.");
                return true;
            }
            SniperAccess.Status response = error instanceof SniperAccess.Status ? (SniperAccess.Status) error : null;
            boolean shareFirst = response != null && response.shareFirst;
            if (!shareFirst && run.allowed()) return false;
            if (shareFirst) {
                resumeAt = 0;
                resetRunLocked();
                liveNote = pogoNote = feedNote = "";
                if (!run.waitingForShare()) {
                    LiveShare.requestReport();
                    Control.event("shundo-sniper", "Waiting for Live map sharing");
                }
            }
            run.defer(android.os.SystemClock.elapsedRealtime(), response == null ? 0 : response.retryMs, shareFirst);
            status = run.waitingForShare() ? "Waiting for Live map sharing..." : "Retrying Shiny Sniper access...";
            return true;
        }
    }

    private static boolean hasSource() {
        synchronized (LOCK) { return useFeed || useLive || usePogo || usePogoMap || (usePlateau && IPlateauFeed.connected()); }
    }

    static void plateauDisconnected() {
        synchronized (LOCK) { if (!usePlateau) return; }
        selectPlateau(false);
    }

    private static void selectPlateau(boolean on) {
        synchronized (LOCK) {
            usePlateau = on && IPlateauFeed.connected();
            plateauSnapshot = null;
            plateauNote = "";
            if (!usePlateau) {
                candidates.values().removeIf(t -> IPlateauData.NAME.equals(t.source));
                if (destination != null && IPlateauData.NAME.equals(destination.source)) {
                    if (walk != null) walk.cancel(Control.engine);
                    walk = null; destination = null;
                }
                if (target != null && IPlateauData.NAME.equals(target.source) && !go)
                    done("iPlateau switched off");
                if (!hasSource() && (enabled || resumeAt != 0)) stopLocked("No connected sources selected.");
            }
        }
        Control.saveSettings();
    }

    // Read only the monitor. The world map uses opaque IDs unsuitable for native encounters.
    private static void readPlateau(SniperSharing run, long now) {
        IPlateauData data;
        long generation;
        synchronized (LOCK) {
            if (!usePlateau || !IPlateauFeed.connected() || session != run || !run.allowed() || !LiveShare.ready()) return;
            IPlateauFeed.refresh(app);
            data = IPlateauFeed.latest();
            if (data == null || data.stale) {
                if (plateauSnapshot != null) {
                    candidates.values().removeIf(t -> IPlateauData.NAME.equals(t.source));
                    plateauSnapshot = null;
                }
                plateauNote = "iPlateau: " + IPlateauFeed.message();
                return;
            }
            generation = liveGen;
            if (plateauSnapshot == data && plateauGeneration == generation) return;
            // Drop disappeared rows when the monitor rolls over. Other feeds own their own targets.
            candidates.values().removeIf(t -> IPlateauData.NAME.equals(t.source));
        }
        int matched = 0;
        for (IPlateauData.Spawn row : data.rows) {
            if (row.expires <= now + MIN_LEFT_MS) continue;
            String name = speciesName(row.dex, row.name);
            synchronized (LOCK) {
                if (session != run || generation != liveGen || !usePlateau || !IPlateauFeed.connected()
                        || !LiveShare.ready() || data != IPlateauFeed.latest()) return;
                matched += add(run, row.id, row.dex, name, IPlateauData.NAME, row.lat, row.lon, row.expires, null);
            }
        }
        synchronized (LOCK) {
            if (session != run || generation != liveGen || !usePlateau || data != IPlateauFeed.latest()) return;
            plateauSnapshot = data;
            plateauGeneration = generation;
            plateauNote = "iPlateau: " + matched + " matched of " + data.rows.size() + (data.limited ? " · limited" : "");
        }
    }

    // Both PGRazor checks precede third-party requests, even when candidates are already queued.
    private static void fetch(SniperSharing run, long now, double lat, double lon) {
        LiveFeedClient liveClient; PogoFeedClient pogoClient; PogoMapClient mapClient; boolean wantLive, wantPogo, wantMap, wantFeed, checkFeed;
        long liveDue, gen; boolean localSearch;
        synchronized (LOCK) {
            if (session != run || !LiveShare.ready()) return;
            liveClient = live; pogoClient = pogo; mapClient = pogoMap;
            wantLive = useLive && !filter.nothingLeft(); wantPogo = usePogo; wantFeed = useFeed;
            wantMap = usePogoMap && !filter.nothingLeft();
            liveDue = nextLive; gen = liveGen; localSearch = minIv < 100;
            // Membership and sharing apply even with the PGRazor source unchecked.
            checkFeed = !run.allowed() || now - lastFeed >= ShundoPacing.feedDelay(
                    wantFeed ? candidates.size() : ShundoPacing.FEED_LOW_QUEUE, feedFailed);
            if (checkFeed) lastFeed = now;
        }
        if (checkFeed) {
            try {
                int seen = readFeed(run, now, wantFeed);
                synchronized (LOCK) {
                    if (session != run || !LiveShare.ready()) return;
                    // A down optional encounter feed need not block a normal first start.
                    if (!run.allowed() && !run.waitingForShare()) { run.accepted(); status = looking(); }
                    if (wantFeed) serverSeen = seen;
                    feedFailed = false;
                }
            } catch (Exception e) {
                if (accessFailure(run, e)) return;
                if (wantFeed) serverSeen = -1;
                feedFailed = true;
            }
            if (wantFeed) feedNote = feedLine();
        }
        synchronized (LOCK) { if (session != run || !LiveShare.ready()) return; }
        if (wantFeed && (run.waitingForShare() || now >= nextShared)) {
            nextShared = now + SHARED_MS;
            try { sharedSeen = readShared(run, now); sharedDown = false; }
            catch (Exception e) {
                if (accessFailure(run, e)) return;
                sharedDown = true;
                SniperAccess.Status response = e instanceof SniperAccess.Status ? (SniperAccess.Status) e : null;
                if (response == null || response.code != 429)
                    nextShared = now + (response != null && response.code == 404 ? 10 * RETRY_MS : RETRY_MS);
                if (response != null) nextShared = Math.max(nextShared, now + response.retryMs);
            }
            feedNote = feedLine();
        }
        synchronized (LOCK) {
            if (session != run || !LiveShare.ready()) return;
            // Keep the original deadline if encounters still says share-first after the feed succeeds.
            if (!run.allowed()) status = looking();
            run.accepted();
        }
        readPlateau(run, now);
        if (wantLive && liveClient != null && now >= liveDue && (!localSearch || liveClient.localWaitMs() == 0)) {
            try {
                if (!liveClient.signedIn()) {
                    liveNote = "LivePokeMap: sign in under Feeds";
                    synchronized (LOCK) { if (liveGen == gen) nextLive = now + RETRY_MS; }
                } else {
                    // 100% IV: the whole map (LivePokeMap then sends only 100% IV Pokémon). A lower floor: the
                    // local viewport around the player, with the floor and the chosen species.
                    int floor; List<Integer> listed; double[] box; String area;
                    synchronized (LOCK) {
                        floor = minIv; listed = filter.searchIds();
                        box = ShundoPacing.liveBox(liveArea, maxKm, startLat, startLon);
                        area = maxKm > 0 ? ShundoPacing.LIVE_WORLD : liveArea;  // a max distance replaces the regions
                    }
                    LiveFeedData.Snapshot s;
                    if (floor >= 100) s = liveClient.fetchBox(box, 100);
                    else {
                        JSONObject f = new LiveFeedFilters().toViewportJson();
                        f.put("show_all", true); f.put("min_iv", floor);
                        if (listed == null || !listed.isEmpty()) {
                            f.put("species_filter_mode", LiveFeedFilters.MODE_ALLOWLIST);
                            f.put("species_filter_list", listed == null ? new JSONArray() : new JSONArray(listed));
                        }
                        s = liveClient.fetch(lat, lon, ShundoPacing.LIVE_LOCAL_KM, LiveFeedFilters.fromJson(f));
                    }
                    boolean walking;
                    synchronized (LOCK) { walking = walkToTargets; }
                    int added = 0, parsed = 0, ivSkipped = 0, speciesSkipped = 0, rangeSkipped = 0;
                    int shortTime = 0, tooFarToWalk = 0;
                    for (LiveFeedData.Entry e : s.entries) {
                        if (e.kind != LiveFeedData.Kind.POKEMON) continue;
                        parsed++;
                        synchronized (LOCK) {
                            if (liveGen != gen || session != run) break;
                            if (!ivOk(e.hasStats, e.iv)) { ivSkipped++; continue; }
                            if (floor < 100 && !wanted(e.dexId)) { speciesSkipped++; continue; }
                            if (floor < 100 && outOfRange(e.lat, e.lon)) { rangeSkipped++; continue; }
                        }
                        if (floor >= 100 && !ShundoPacing.inLiveArea(area, e.lat, e.lon)) continue;
                        int accepted = add(run, e.id, e.dexId, speciesName(e.dexId, e.name), "LivePokeMap", e.lat, e.lon, e.expiresAt, null);
                        added += accepted;
                        // Report availability at read time. Keep the normal queue and re-evaluate
                        // walking distance in nearest() as the player moves or changes speed.
                        if (floor < 100 && accepted > 0) {
                            if (e.expiresAt > 0 && e.expiresAt - s.fetchedAt < MIN_LEFT_MS) shortTime++;
                            else if (walking && !ShundoWalk.reachable(CooldownState.distance(lat, lon, e.lat, e.lon),
                                    Control.engine.speedKmh, s.fetchedAt, e.expiresAt, MIN_LEFT_MS)) tooFarToWalk++;
                        }
                    }
                    if (floor >= 100) Control.event("shundo-sniper", "livepokemap read: " + s.entries.size() + " listed, " + added + " queued, "
                        + Math.round(box[1] - box[0]) + " x " + Math.round(box[3] - box[2]) + " degrees" + (s.note.isEmpty() ? "" : "; " + s.note));
                    else Control.event("shundo-sniper", "livepokemap " + s.diagnostics() + " parsed=" + parsed
                            + " ivSkipped=" + ivSkipped + " speciesSkipped=" + speciesSkipped + " rangeSkipped=" + rangeSkipped
                            + " notQueued=" + (parsed - ivSkipped - speciesSkipped - rangeSkipped - added)
                            + " matched=" + added + " shortTime=" + shortTime + " tooFarToWalk=" + tooFarToWalk);
                    synchronized (LOCK) {
                        if (liveGen == gen) {
                            liveNote = "LivePokeMap: " + seen(added) + (floor < 100 ? " · local search " + s.radiusLabel() : "");
                            lastLive = System.currentTimeMillis();
                            nextLive = lastLive + ShundoPacing.liveDelay(liveIntervalSeconds, s.refreshSeconds * 1000L, Math.random());
                        }
                    }
                }
            } catch (LiveFeedClient.FeedException e) {
                liveNote = "LivePokeMap: " + (e.getMessage() == null ? "unavailable" : e.getMessage());
                long failedAt = System.currentTimeMillis();
                long retry = failedAt + Math.max(30_000, e.retryAfterMs);
                synchronized (LOCK) { if (liveGen == gen) { lastLive = failedAt; nextLive = retry; } }
            } catch (Exception e) {
                liveNote = "LivePokeMap: unavailable";
                synchronized (LOCK) { if (liveGen == gen) { lastLive = now; nextLive = now + RETRY_MS; } }
            }
        }
        synchronized (LOCK) { if (session != run || !LiveShare.ready()) return; }
        if (wantFeed && !encounterIdOnly && now >= nextMoonani) {
            nextMoonani = now + MoonaniFeed.POLL_MS;
            try {
                int added = 0;
                for (MoonaniFeed.Spot s : MoonaniFeed.fetch(now)) added += addSpot(run, s.key, s.dex, "PGRazor feed", s.lat, s.lon, s.expiresAt);
                moonaniSeen = added; moonaniDown = false;
            } catch (MoonaniFeed.Blocked e) {
                moonaniDown = true; nextMoonani = now + e.retryMs;
                Control.event("shundo-sniper", "moonani " + e.getMessage());
            } catch (Exception e) {
                moonaniDown = true; nextMoonani = now + RETRY_MS;
                Control.event("shundo-sniper", "moonani unavailable: " + e);
            }
            feedNote = feedLine();
        }
        synchronized (LOCK) { if (session != run || !LiveShare.ready()) return; }
        synchronized (LOCK) {
            wantMap = wantMap && usePogoMap && mapClient != null && gen == liveGen && now >= nextPogoMap;
            if (wantMap) nextPogoMap = now + ShundoPacing.POGOMAP_MS;
        }
        if (wantMap) {
            try {
                if (!mapClient.ready()) pogoMapNote = "PogoMap.fr: sign in under Feeds";
                else {
                    // The site filters by IV. We check species and distance locally.
                    int floor, limit; double[] box;
                    synchronized (LOCK) { floor = minIv; limit = maxKm; box = ShundoPacing.pogoMapBox(floor, limit, startLat, startLon, lat, lon); }
                    JSONArray rows = mapClient.search(box, floor);
                    int added = 0, places = 0;
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject p = rows.optJSONObject(i);
                        if (p == null) continue;
                        int dex = p.optInt("pokemon_id"), a = p.optInt("atk_iv", -1), d = p.optInt("def_iv", -1), s = p.optInt("sta_iv", -1);
                        double la = p.optDouble("lat"), lo = p.optDouble("lon");
                        if (dex <= 0 || dex > 2000 || !CooldownState.valid(la, lo)) continue;
                        // An unverified despawn time is the site's estimate: still the best there is to plan a visit with.
                        if (!(p.opt("id") instanceof String) || p.optString("id").isEmpty()) continue;
                        String id = ShundoPacing.encounterId(p.optString("id"));
                        long expires = Math.max(0, p.optLong("expire_timestamp")) * 1000;
                        synchronized (LOCK) {
                            if (session != run || gen != liveGen || !usePogoMap) break;
                            if (!wanted(dex) || !ivOk(a >= 0 && d >= 0 && s >= 0, (a + d + s) * 100.0 / 45)) continue;
                            if (id != null) added += add(run, "pokemon:" + id, dex, speciesName(dex, "#" + dex), PogoMapClient.NAME, la, lo, expires, null);
                            // ReactMap tokens identify a location only. Deduplicate these with PGRazor spots.
                            else { places++; added += addSpot(run, FeedSpots.key(dex, la, lo, expires), dex, PogoMapClient.NAME, la, lo, expires); }
                        }
                    }
                    // The floor is in the line: at 100% IV the site lists next to nothing of what its own map shows.
                    String read = added + " queued of " + rows.length() + " listed" + (floor > 0 ? " at " + floor + "% IV" + (floor < 100 ? " or more" : "") : "")
                        + " · " + ShundoPacing.pogoMapCoverage(floor, limit)
                        + (encounterIdOnly && places > 0 ? " · locations only: turn off \"Only spawns with an encounter ID\"" : "");
                    pogoMapNote = "PogoMap.fr: " + read;
                    Control.event("shundo-sniper", "pogomap read: " + read);
                }
            } catch (NearbyProvider.Failure e) {
                pogoMapNote = e.status == 401 ? "PogoMap.fr: sign in under Feeds" : e.getMessage();  // the other messages name the site
                synchronized (LOCK) {
                    if (session == run && gen == liveGen) nextPogoMap = System.currentTimeMillis() + Math.max(ShundoPacing.POGOMAP_MS, e.retryAfterMs);
                }
                Control.event("shundo-sniper", "pogomap read failed: " + e.getMessage());
            } catch (Exception e) {
                pogoMapNote = "PogoMap.fr: unavailable";
                Control.event("shundo-sniper", "pogomap unavailable: " + e);
            }
        }
        synchronized (LOCK) { if (session != run || !LiveShare.ready()) return; }
        if (wantPogo && pogoClient != null && now >= nextPogo) {
            nextPogo = now + POGO_MS;
            // All species: nearest first within 1000 km. Chosen species: the service filters them, worldwide.
            // With a distance limit, both search only that far from the start, so every result (each costs a
            // reveal before its coordinates are known) can be used. Coordinates stay hidden until revealed.
            try {
                List<Integer> ids = pogoSpecies();
                if (ids == null) { pogoNote = "PoGoCoordinates: chosen species not searchable"; return; }
                double centerLat = lat, centerLon = lon; int limitKm, floor;
                synchronized (LOCK) {
                    limitKm = maxKm; floor = minIv;
                    if (limitKm > 0 && CooldownState.valid(startLat, startLon)) { centerLat = startLat; centerLon = startLon; }
                }
                PogoFeedData.Snapshot s;
                double radiusKm = ShundoPacing.pogoRadius(limitKm, !ids.isEmpty());
                if (ids.isEmpty()) s = pogoClient.fetch(centerLat, centerLon, radiusKm, floor);
                else {
                    org.json.JSONObject f = new PogoFeedFilters().toViewportJson();
                    f.put("min_iv", floor);
                    f.put("species_filter_mode", PogoFeedFilters.MODE_ALLOWLIST);
                    f.put("species_filter_list", new org.json.JSONArray(ids));
                    s = pogoClient.fetch(centerLat, centerLon, radiusKm, PogoFeedFilters.fromJson(f));
                }
                int added = 0;
                for (PogoFeedData.Entry e : s.entries) {
                    boolean ok; synchronized (LOCK) { ok = ivOk(e.hasStats, e.iv); }
                    if (e.kind == PogoFeedData.Kind.POKEMON && ok) added += add(run, e.id, e.dexId, speciesName(e.dexId, e.name), "PoGoCoordinates", e.lat, e.lon, e.expiresAt, e.revealCode);
                }
                pogoNote = "PoGoCoordinates: " + seen(added) + (ids.size() == 1 ? " (" + speciesName(ids.get(0), "#" + ids.get(0)) + ")" : "");
            } catch (PogoFeedClient.FeedException e) {
                pogoNote = "PoGoCoordinates: " + (e.getMessage() == null ? "unavailable" : e.getMessage());
                nextPogo = now + Math.max(POGO_MS, e.retryAfterMs);
            } catch (Exception e) { pogoNote = "PoGoCoordinates: unavailable"; nextPogo = now + RETRY_MS; }
        }
    }
    /** The species name from the bundled list (the feeds sometimes send only "#517"), else the feed's. */
    static String speciesName(int dex, String fallback) {
        JSONObject names = speciesNames;
        Context assets = app != null ? app : Control.application();   // Hot raids uses this with the sniper off
        if (names == null && assets != null) {
            try (java.io.InputStream in = PgAssets.open(assets, "pgrazor/map-icons/pokemon-names.json")) {
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096]; int count;
                while ((count = in.read(buffer)) != -1 && bytes.size() <= 2 * 1024 * 1024) bytes.write(buffer, 0, count);
                speciesNames = names = new JSONObject(bytes.toString("UTF-8"));
            } catch (Exception ignored) { speciesNames = names = new JSONObject(); }
        }
        String name = names == null || dex <= 0 ? "" : names.optString(Integer.toString(dex), "");
        return name.isEmpty() ? fallback : name;
    }
    /** Reads the wild encounters Live map sharers reported and adds those that pass the floor; returns how many were taken. Worker only. */
    private static int readShared(SniperSharing run, long now) throws Exception {
        String body;
        synchronized (LOCK) {
            List<Integer> ids = filter.searchIds();
            if (ids == null) ids = new ArrayList<>(); // Still check sharing. wanted() rejects all excluded species.
            // A single-species search can explain why the nest shows sightings but none pass Min IV.
            body = SharedEncounters.request(ids, ids.size() == 1 ? 0 : minIv, startLat, startLon, maxKm);
        }
        String reply = SniperAccess.readEncounters(app, body);
        int added = 0, below = 0;
        for (SharedEncounters.Sighting s : SharedEncounters.parse(reply, now)) {
            synchronized (LOCK) {
                if (session != run || !useFeed) return 0;
                if (!wanted(s.dex) || outOfRange(s.lat, s.lon)) continue;
                if (!ivOk(true, s.ivs.percent())) { below++; continue; }
            }
            added += add(run, "pokemon:" + s.id, s.dex, speciesName(s.dex, "#" + s.dex), SharedEncounters.NAME,
                s.lat, s.lon, s.expires, null, s.reported ? ShundoPacing.Timer.REPORTED : ShundoPacing.Timer.ESTIMATED);
        }
        sharedBelowFloor = below;
        return added;
    }
    // One status line for the PGRazor feed: the server file, moonani and the shared encounters together.
    private static String feedLine() {
        boolean includeSpots = !encounterIdOnly;
        int seen = Math.max(0, serverSeen) + (includeSpots && !moonaniDown ? moonaniSeen : 0) + (sharedDown ? 0 : sharedSeen);
        if (serverSeen < 0 && (!includeSpots || moonaniDown) && sharedDown) return "PGRazor feed: unavailable";
        boolean partial = serverSeen < 0 || (includeSpots && moonaniDown);
        String shared = sharedDown ? "Live unavailable" : sharedSeen + " shared"
            + (sharedBelowFloor > 0 ? ", " + sharedBelowFloor + " below Min IV" : "");
        return "PGRazor feed: " + seen(seen) + " · " + shared + (partial ? " (part unavailable)" : "");
    }
    /** Reads the PGRazor feed and adds its rows; returns how many were taken. Worker thread only. */
    // Reads the feed through SniperAccess (signed-in PGRazor Discord members only); use = false only checks access.
    private static int readFeed(SniperSharing run, long now, boolean use) throws Exception {
        {
            JSONObject root = new JSONObject(SniperAccess.readFeed(app));
            if (!use) return 0;
            if (root.optInt("v") != 1) throw new java.io.IOException("unknown feed version");
            JSONArray rows = root.optJSONArray("hundos");
            JSONObject timers = root.optJSONObject("timer_sources");
            int added = 0;
            for (int i = 0; rows != null && i < rows.length(); i++) {
                JSONArray r = rows.optJSONArray(i);
                if (r == null || r.length() < 6) continue;
                long despawn = r.optLong(5, 0);
                if (despawn > 0 && despawn <= now) continue;
                int dex = r.optInt(1, 0);
                String id = r.optString(0, "");
                added += add(run, "pokemon:" + id, dex, speciesName(dex, dex > 0 ? "#" + dex : "Pokémon"), "PGRazor feed",
                    r.optDouble(3, Double.NaN), r.optDouble(4, Double.NaN), despawn, null,
                    ShundoPacing.Timer.fromFeed(timers == null ? null : timers.optString(id), despawn));
            }
            // Spawns without an encounter id (the city maps), found by species and place.
            JSONArray spots = encounterIdOnly ? null : root.optJSONArray("spots");
            for (int i = 0; spots != null && i < spots.length(); i++) {
                JSONArray r = spots.optJSONArray(i);
                if (r == null || r.length() < 6) continue;
                added += addSpot(run, r.optString(0, ""), r.optInt(1, 0), "PGRazor feed", r.optDouble(3, Double.NaN), r.optDouble(4, Double.NaN), r.optLong(5, 0));
            }
            return added;
        }
    }
    // Under LOCK: forgets spawns whose despawn (plus a grace period) has passed.
    private static void pruneTried(long now) {
        attempted.values().removeIf(expires -> expires + TRIED_GRACE_MS < now);
    }
    // Under LOCK: "<encounter id> <despawn ms>" per line, written to a temp file and renamed into place.
    private static void saveTried() {
        if (app == null) return;
        java.io.File file = AccountProfiles.file(app, TRIED_FILE), temp = new java.io.File(file.getPath() + ".tmp");
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Long> e : attempted.entrySet()) out.append(e.getKey()).append(' ').append(e.getValue()).append('\n');
        try (java.io.FileOutputStream stream = new java.io.FileOutputStream(temp)) {
            stream.write(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException e) { return; }
        if (!temp.renameTo(file)) temp.delete();
    }
    // Under LOCK: reads the saved list, keeping only well-formed, unexpired entries.
    private static void loadTried(long now) {
        java.io.File file = AccountProfiles.file(app, TRIED_FILE);
        if (!file.isFile() || file.length() > 1_000_000) return;
        try {
            String text = new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            for (String line : text.split("\n")) {
                String[] part = line.trim().split(" ");
                if (part.length != 2 || ShundoPacing.encounterId(part[0]) == null) continue;
                try { attempted.put(part[0], Long.parseLong(part[1])); } catch (NumberFormatException ignored) { }
            }
        } catch (java.io.IOException ignored) { }
        pruneTried(now);
    }
    private static int add(SniperSharing run, String id, int dex, String name, String source, double lat, double lon, long expiresAt, String revealCode) {
        return add(run, id, dex, name, source, lat, lon, expiresAt, revealCode, ShundoPacing.Timer.fromFeed(null, expiresAt));
    }
    private static int add(SniperSharing run, String id, int dex, String name, String source, double lat, double lon,
                           long expiresAt, String revealCode, ShundoPacing.Timer timer) {
        String encounter = ShundoPacing.encounterId(id);
        if (encounter == null) return 0;
        synchronized (LOCK) {
            if (session != run || !LiveShare.ready()) return 0;
            if (attempted.containsKey(encounter)) return 0;  // already checked; a feed refresh lists it again
            if (!wanted(dex)) return 0;
            Target known = candidates.get(encounter);
            if (known != null) {
                if (timer.replaces(known.timer, known.expiresAt, expiresAt)) {
                    known.expiresAt = expiresAt;
                    known.timer = timer;
                }
                if (!known.located() && CooldownState.valid(lat, lon)) { known.lat = lat; known.lon = lon; }
                if (known.located() && outOfRange(known.lat, known.lon)) { candidates.remove(encounter); return 0; }
                return 1;
            }
            if (outOfRange(lat, lon)) return 0;  // neither queued nor counted: the sniper won't go there
            if (candidates.size() >= MAX_CANDIDATES) return 0;
            Target added = new Target(id, encounter, dex, name == null || name.isEmpty() ? "Pokémon" : name, source, lat, lon, expiresAt, revealCode);
            added.timer = timer;
            if (added.located()) {
                if (triedHere(added)) return 0;  // checked already as a spot
                candidates.values().removeIf(t -> t.spot && sameSpawn(t, added));  // the id is the better lead
            }
            candidates.put(encounter, added);
            return 1;
        }
    }
    /** A spawn a feed lists without an encounter id; skipped when a listed or tried spawn is the same one. */
    private static int addSpot(SniperSharing run, String key, int dex, String source, double lat, double lon, long expiresAt) {
        if (!FeedSpots.isKey(key) || dex <= 0 || !CooldownState.valid(lat, lon) || expiresAt <= System.currentTimeMillis()) return 0;
        String name = speciesName(dex, "#" + dex);
        synchronized (LOCK) {
            if (encounterIdOnly || session != run || !LiveShare.ready()) return 0;
            if (attempted.containsKey(key) || !wanted(dex) || outOfRange(lat, lon)) { candidates.remove(key); return 0; }
            if (candidates.containsKey(key)) return 1;
            if (candidates.size() >= MAX_CANDIDATES) return 0;
            Target spot = new Target(key, key, dex, name, source, lat, lon, expiresAt, null, true);
            if (triedHere(spot)) return 0;
            for (Target t : candidates.values()) if (t.located() && sameSpawn(t, spot)) return 0;
            candidates.put(key, spot);
            return 1;
        }
    }
    /** Two leads for one spawn: same species, within 50 m, despawning within three minutes of each other. */
    static boolean sameSpawn(Target a, Target b) {
        return a.dex == b.dex && (a.expiresAt <= 0 || b.expiresAt <= 0 || Math.abs(a.expiresAt - b.expiresAt) <= SAME_SPAWN_MS)
            && CooldownState.distance(a.lat, a.lon, b.lat, b.lon) <= SAME_SPAWN_KM;
    }
    // Under LOCK: whether a located spawn is past the max distance from the start (unknown start: not).
    private static boolean outOfRange(double lat, double lon) {
        return maxKm > 0 && CooldownState.valid(startLat, startLon) && CooldownState.valid(lat, lon)
            && CooldownState.distance(startLat, startLon, lat, lon) > maxKm;
    }
    // "N seen", or "N within 10 km" with a max distance, so the count is what the sniper can go to.
    private static String seen(int n) {
        int limit; synchronized (LOCK) { limit = maxKm; }
        return limit > 0 ? n + " within " + limit + " km" : n + " seen";
    }
    // Under LOCK: whether the sniper already went to this spawn (by place, for leads without a shared id).
    private static boolean triedHere(Target t) {
        long now = System.currentTimeMillis();
        triedPlaces.removeIf(p -> p[3] + TRIED_GRACE_MS < now);
        for (double[] p : triedPlaces)
            if ((int) p[0] == t.dex && CooldownState.distance(p[1], p[2], t.lat, t.lon) <= SAME_SPAWN_KM
                && (t.expiresAt <= 0 || Math.abs((long) p[3] - t.expiresAt) <= SAME_SPAWN_MS)) return true;
        return false;
    }

    // The nearest unchecked spawn with time left to reach and check it.
    // None located yet: reveal one PoGoCoordinates row (they come nearest first) when its quota allows.
    private static void pick(SniperSharing run, long now, double lat, double lon) {
        Target best, locked; double bestKm; boolean walking;
        synchronized (LOCK) {
            if (!enabled || session != run || !run.allowed() || !LiveShare.ready() || destination != null || target != null) return;
            walking = walkToTargets;
            if (walking && Control.engine.speedKmh == 0) {
                status = "Walking paused · increase speed to continue";
                return;
            }
            double[] km = {0}; Target[] reveal = {null};
            best = nearest(now, lat, lon, km, reveal); bestKm = km[0]; locked = reveal[0];
            if (best == null) {
                status = looking();
                if (locked == null) return;
            } else {
                walkingTarget = walking;
                destination = best;
            }
        }
        if (best == null) { reveal(locked); return; }
        main.post(() -> travel(best, bestKm, walking));
    }

    private static void travel(Target chosen, double km, boolean walking) {
        boolean ready = checkReadiness();
        boolean busy = walking && (Control.engine.walking || Control.gameRoutesRunning() || Control.automationPlanning());
        synchronized (LOCK) {
            // The player can stop, restart, or change settings while this is queued on the UI thread.
            if (destination != chosen) return;
            if (!ready || !LiveShare.ready() || busy || walking != walkToTargets || candidates.get(chosen.encounter) != chosen
                    || (IPlateauData.NAME.equals(chosen.source) && (plateauSnapshot == null || plateauSnapshot != IPlateauFeed.latest()))
                    || (walking && !ShundoWalk.reachable(km, Control.engine.speedKmh,
                        System.currentTimeMillis(), chosen.expiresAt, MIN_LEFT_MS))) {
                destination = null;
                if (busy) status = "Waiting for the current walk or route to finish";
                return;
            }
        }
        // Control saves location under its own lock. Never call it with LOCK held.
        if (walking) Control.walkRoute(new double[][]{{chosen.lat, chosen.lon}});
        else Control.teleport(chosen.lat, chosen.lon);
        long now = System.currentTimeMillis();
        ShundoWalk leg = walking ? new ShundoWalk(Control.engine.routeGeneration(), chosen.expiresAt) : null;
        synchronized (LOCK) {
            if (destination != chosen) {
                if (leg != null) leg.cancel(Control.engine);
                return;
            }
            targetKm = km;
            if (walking) {
                walk = leg;
                status = "Walking to " + chosen.name + " · " + km(km);
            } else {
                lastTeleport = now;
                beginCheck(now);
            }
        }
        Control.event("shundo-sniper", String.format(Locale.US, "%s %s %s %.6f,%.6f from %s, %.1f km, %s left timer=%s",
            walking ? "walk" : "target", chosen.encounter, chosen.name, chosen.lat, chosen.lon, chosen.source, km,
            chosen.expiresAt > 0 ? (chosen.expiresAt - now) / 1000 + " s" : "unknown", chosen.timer.name().toLowerCase(Locale.US)));
    }

    // Under LOCK. Manual movement or a replacement route takes precedence over the sniper.
    private static void advanceWalk(long now, double lat, double lon) {
        switch (walk.state(Control.engine, now)) {
            case INTERRUPTED:
                enabled = false; resetRunLocked(); stopWorker();
                status = "Stopped because movement changed";
                break;
            case EXPIRED:
                walk.cancel(Control.engine);
                status = "Skipped " + destination.name + " · out of time";
                candidates.remove(destination.encounter);
                walk = null; destination = null;
                break;
            case WALKING:
                double left = CooldownState.distance(lat, lon, destination.lat, destination.lon);
                status = Control.engine.speedKmh == 0 ? "Walking paused · increase speed to continue"
                    : "Walking to " + destination.name + " · " + (left < 1 ? Math.round(left * 1000) + " m" : km(left));
                break;
            case ARRIVED:
                beginCheck(now);
                break;
        }
    }

    // Only an arrival consumes a sighting and starts the native encounter timeout.
    private static void beginCheck(long now) {
        target = destination; destination = null; walk = null;
        request++; targetSince = now; visits++;
        candidates.remove(target.encounter);
        long expiry = target.expiresAt > 0 ? target.expiresAt : now + TRIED_UNKNOWN_MS;
        attempted.put(target.encounter, expiry);
        triedPlaces.addLast(new double[]{target.dex, target.lat, target.lon, expiry});
        while (triedPlaces.size() > MAX_TRIED_PLACES) triedPlaces.removeFirst();
        pruneTried(now);
        // Walks arrive on the worker. Teleports arrive on the UI thread, so queue their disk write.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            worker.execute(() -> { synchronized (LOCK) { saveTried(); } });
        } else saveTried();
        status = String.format(Locale.US, "Checking %s (%s, %.1f km)", target.name, target.source, targetKm);
    }
    // Give confirmed wild deadlines under five minutes priority after all travel checks.
    private static boolean prefer(Target t, double km, Target best, double bestKm, long now) {
        if (best == null) return true;
        long urgent = now + 5 * 60_000L;
        long a = t.timer == ShundoPacing.Timer.REPORTED && t.expiresAt <= urgent ? t.expiresAt : Long.MAX_VALUE;
        long b = best.timer == ShundoPacing.Timer.REPORTED && best.expiresAt <= urgent ? best.expiresAt : Long.MAX_VALUE;
        return a == b ? km < bestKm : a < b;
    }
    // Under LOCK: drops spawns that can no longer be used and returns the preferred target, its distance
    // in km[0]. reveal, when given, gets the first PoGoCoordinates row whose location is still hidden.
    private static Target nearest(long now, double lat, double lon, double[] km, Target[] reveal) {
        Target best = null, spot = null; double bestKm = Double.MAX_VALUE, spotKm = Double.MAX_VALUE;
        for (Iterator<Target> it = candidates.values().iterator(); it.hasNext(); ) {
            Target t = it.next();
            if (attempted.containsKey(t.encounter) || !wanted(t.dex) || (t.expiresAt > 0 && t.expiresAt - now < MIN_LEFT_MS)) { it.remove(); continue; }
            if (!t.located()) { if (reveal != null && reveal[0] == null && t.revealCode != null) reveal[0] = t; continue; }
            // Queued before the start was known; changing the limit re-reads the feeds.
            if (outOfRange(t.lat, t.lon)) { it.remove(); continue; }
            double d = CooldownState.distance(lat, lon, t.lat, t.lon);
            if (walkToTargets) {
                if (!ShundoWalk.reachable(d, Control.engine.speedKmh, now, t.expiresAt, MIN_LEFT_MS)) continue;
                // Walking time dominates the extra map wait for a spot without an encounter ID.
                if (prefer(t, d, best, bestKm, now)) { bestKm = d; best = t; }
                continue;
            }
            // A spawn listed with its encounter id is checked in about 2 s wherever it is; a spot has to wait
            // about 30 s for the map. So the nearest one with an id goes before any spot.
            if (t.spot) { if (d < spotKm) { spotKm = d; spot = t; } }
            else if (prefer(t, d, best, bestKm, now)) { bestKm = d; best = t; }
        }
        if (best == null) { best = spot; bestKm = spotKm; }
        km[0] = bestKm;
        return best;
    }
    static String km(double km) { return km < 100 ? String.format(Locale.US, "%.1f km", km) : String.format(Locale.US, "%,.0f km", km); }
    private static void reveal(Target t) {
        PogoFeedClient client; synchronized (LOCK) { client = pogo; }
        if (client == null || client.revealWaitMs() > 0) return;
        try {
            double[] ll = client.revealOne(t.encounter, t.revealCode);
            synchronized (LOCK) {
                if (client != pogo || candidates.get(t.encounter) != t) return;
                if (ll != null && ll.length == 2 && CooldownState.valid(ll[0], ll[1])) { t.lat = ll[0]; t.lon = ll[1]; }
                else candidates.remove(t.encounter);
            }
        } catch (Exception e) {
            synchronized (LOCK) { if (client != pogo) return; candidates.remove(t.encounter); pogoNote = "PoGoCoordinates: couldn't reveal a location"; }
        }
    }

    /** Start or stop from the on-map card; starting needs at least one feed ticked. */
    static void toggle(Activity activity) {
        if (!enabled && !hasSource()) { show(activity); return; }
        setEnabled(activity, !enabled);
    }
    static boolean overlayShown() { return overlayShown; }
    /** The card's close button: stops the sniper if it is running and hides the card. */
    static void closeOverlay(Activity activity) { if (runningOrPending()) setEnabled(activity, false); overlayShown = false; }
    /** One line for the card: the spawn being checked (and for how long), a held Pokémon, or the idle state. */
    static String overlayStep() {
        synchronized (LOCK) {
            if (!enabled) return resumeAt != 0 || status.startsWith("Stopped") ? status : "Stopped";
            if (!readinessWait.isEmpty()) return readinessWait;
            if (target != null && !holding) {
                long s = Math.max(0, (System.currentTimeMillis() - targetSince) / 1000);
                // How far the player now is from where this run started.
                String away = CooldownState.valid(startLat, startLon) ? km(CooldownState.distance(startLat, startLon, target.lat, target.lon)) + " from start" : km(targetKm);
                return String.format(Locale.US, "Checking %s · %s · %d s", target.name, away, s);
            }
            return status.isEmpty() ? looking() : status;
        }
    }
    /** The card's counts: visits, checked, shiny, caught, missed. */
    static int[] overlayCounts() {
        synchronized (LOCK) { return new int[]{visits, checked, shinies, caught, missed}; }
    }

    static String overlayStats() {
        synchronized (LOCK) {
            return visits + " visits · " + checked + " checked · " + shinies + " shiny · " + caught + " caught"
                + (missed > 0 ? " · " + missed + " missed" : "");
        }
    }

    static String statusText() {
        synchronized (LOCK) {
            StringBuilder b = new StringBuilder();
            if (!status.isEmpty()) b.append(status);
            if (enabled && useLive && !liveNote.isEmpty()) b.append('\n').append(liveNote);
            if (enabled && useFeed && !feedNote.isEmpty()) b.append('\n').append(feedNote);
            if (enabled && usePlateau && !plateauNote.isEmpty()) b.append('\n').append(plateauNote);
            if (enabled && usePogo && !pogoNote.isEmpty()) b.append('\n').append(pogoNote);
            if (enabled && usePogoMap && !pogoMapNote.isEmpty()) b.append('\n').append(pogoMapNote);
            b.append(b.length() > 0 ? "\n" : "").append("This session: checked ").append(checked).append(" · shiny ").append(shinies).append(" · caught ").append(caught);
            for (String line : recent) b.append("\n• ").append(line);
            return b.toString();
        }
    }

    public static void show(Activity activity) {
        Control.openSniper(activity);
    }

    /** Plain navigation data only. Reopening the UI must not start Sniper or commit the picker. */
    static final class DialogState {
        final int scrollY;
        final SpeciesPickerDraft species;
        DialogState(int scrollY, SpeciesPickerDraft species) {
            this.scrollY = scrollY;
            this.species = species;
        }
    }

    /** The current Pad owns the dialog and its picker, even when Settings isn't open. */
    static final class DialogSession {
        private AlertDialog dialog;
        private ScrollView scroll;
        private PokemonSpeciesDialog.Session editors;

        DialogState save() {
            if (dialog == null || !dialog.isShowing()) return null;
            return new DialogState(scroll.getScrollY(), editors.snapshot());
        }

        void show(Activity activity, DialogState previous) {
            if (dialog != null && dialog.isShowing()) return;
            showDialog(activity, this, previous);
        }

        void close() {
            if (editors != null) editors.close();
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
            dialog = null;
            scroll = null;
            editors = null;
        }
    }

    private static void showDialog(Activity activity, DialogSession session, DialogState previous) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        // Access: the sniper is for PGRazor Discord members; the sign-in happens on Discord's page in the browser.
        // The button is small and in the top right corner, away from Start: it was being pressed by mistake.
        LinearLayout accessRow = new LinearLayout(ui); accessRow.setOrientation(LinearLayout.HORIZONTAL);
        accessRow.setGravity(android.view.Gravity.CENTER_VERTICAL); accessRow.setPadding(0, 0, 0, pad / 2);
        // Signed in, the Sign out button says so; the line is for sign-in progress and problems.
        TextView access = new TextView(ui); access.setText(SniperAccess.signedIn(activity) ? "" : SniperAccess.status(activity)); access.setTextSize(12);
        accessRow.addView(access, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        android.widget.Button accessButton = new android.widget.Button(ui); accessButton.setAllCaps(false);
        accessButton.setTextSize(12); accessButton.setMinHeight(0); accessButton.setMinimumHeight(0); accessButton.setMinWidth(0); accessButton.setMinimumWidth(0);
        accessButton.setPadding(pad * 3 / 4, pad / 4, pad * 3 / 4, pad / 4);
        accessButton.setText(SniperAccess.signedIn(activity) ? "Sign out" : "Sign in");
        accessRow.addView(accessButton, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Theme.dp(ui, 32)));
        body.addView(accessRow);
        // It teleports and catches far more than a player could: say so before the controls.
        TextView warning = new TextView(ui);
        warning.setText("Constant teleporting and remote catching raise the risk of an account warning or ban. Use an alt account, not your main.");
        warning.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        warning.setPadding(0, 0, 0, pad / 2);
        body.addView(warning);
        accessButton.setOnClickListener(v -> {
            if (SniperAccess.signedIn(activity)) { if (runningOrPending()) setEnabled(activity, false); SniperAccess.signOut(activity); }
            else SniperAccess.signIn(activity);
        });
        android.widget.Button on = new android.widget.Button(ui); on.setAllCaps(false); on.setText(startLabel()); body.addView(on);
        TextView help = new TextView(ui);
        help.setText("Catches wait until your cooldown ends. Autopilot can run while walking and pauses in teleport mode.");
        body.addView(help);
        CheckBox feedBox = new CheckBox(ui), liveBox = new CheckBox(ui), pogoBox = new CheckBox(ui), mapBox = new CheckBox(ui);
        synchronized (LOCK) { feedBox.setChecked(useFeed); liveBox.setChecked(useLive); pogoBox.setChecked(usePogo); mapBox.setChecked(usePogoMap); }
        TextView sources = new TextView(ui); sources.setText("Sources"); sources.setPadding(0, pad / 2, 0, 0);
        body.addView(sources); body.addView(feedBox); body.addView(liveBox); body.addView(pogoBox); body.addView(mapBox);
        IPlateauFeed.recheck(activity);
        CheckBox plateauBox = new CheckBox(ui);
        body.addView(plateauBox);
        Runnable updatePlateau = () -> {
            boolean linked = IPlateauFeed.connected();
            boolean selected;
            synchronized (LOCK) { selected = linked && usePlateau; }
            plateauBox.setEnabled(linked);
            plateauBox.setChecked(selected);
            String label = "iPlateau (100% IV only)" + (linked ? "" : " · " + IPlateauFeed.message());
            if (!label.contentEquals(plateauBox.getText())) plateauBox.setText(label);
        };
        updatePlateau.run();
        plateauBox.setOnClickListener(v -> selectPlateau(plateauBox.isChecked()));
        android.widget.Button liveIntervalButton = new android.widget.Button(ui); liveIntervalButton.setAllCaps(false);
        android.widget.Button liveAreaButton = new android.widget.Button(ui); liveAreaButton.setAllCaps(false);
        TextView distanceHelp = new TextView(ui);
        TextView areaHelp = new TextView(ui);
        Runnable updateCoverage = () -> {
            int floor, limit; String area; boolean selected, searchable;
            synchronized (LOCK) {
                floor = minIv; limit = maxKm; area = liveArea;
                // Reading the labels must not advance PoGoCoordinates' species rotation.
                selected = !species.isEmpty();
                searchable = filter.searchIds() != null;
            }
            boolean use = liveBox.isChecked();
            boolean regions = ShundoPacing.regionsEnabled(use, floor, limit);
            String coverage = ShundoPacing.liveCoverage(floor, limit, area);
            feedBox.setText("PGRazor feed · " + ShundoPacing.feedCoverage(limit) + " · " + minIvLabel());
            liveBox.setText("LivePokeMap (sign-in) · " + coverage);
            pogoBox.setText("PoGoCoordinates (slow) · " + ShundoPacing.pogoCoverage(limit, selected, searchable));
            mapBox.setText("PogoMap.fr (sign-in) · " + ShundoPacing.pogoMapCoverage(floor, limit));
            distanceHelp.setText(limit == 0
                    ? "No limit lets Sniper travel to any match. Each source still has its own search area."
                    : "Sniper only visits matches within " + limit + " km of your starting point.");
            liveIntervalButton.setEnabled(use);
            liveIntervalButton.setAlpha(use ? 1f : 0.4f);
            liveAreaButton.setEnabled(regions);
            liveAreaButton.setAlpha(regions ? 1f : 0.4f);
            String label = "LivePokeMap area: " + (!use ? "Off" : floor < 100 ? "Local only" : coverage);
            liveAreaButton.setText(regions ? NewFeatures.label(label) : label);
            areaHelp.setVisibility(use && !regions ? android.view.View.VISIBLE : android.view.View.GONE);
            areaHelp.setText("To choose regions, set Min IV to 100% and Max distance to No limit.");
        };
        updateCoverage.run();
        android.widget.Button speciesButton = new android.widget.Button(ui); speciesButton.setAllCaps(false);
        speciesButton.setText(speciesLabel()); body.addView(speciesButton);
        PokemonSpeciesDialog.Session editors = new PokemonSpeciesDialog.Session();
        editors.bind(SpeciesPickerDraft.Setting.SNIPER, speciesButton, activity, "Shiny Sniper species", MAX_SPECIES,
            ShundoSniper::speciesList, ShundoSniper::setSpecies, () -> {
                speciesButton.setText(speciesLabel()); updateCoverage.run();
            }, "All species (no selection)");
        android.widget.Button excludeButton = new android.widget.Button(ui); excludeButton.setAllCaps(false);
        excludeButton.setText(excludedLabel()); body.addView(excludeButton);
        editors.bindEdits(SpeciesPickerDraft.Setting.SNIPER_EXCLUDE, excludeButton, activity, "Species to exclude", MAX_SPECIES,
            ShundoSniper::excludedList, (opened, saved) -> {
                if (!editExcluded(opened, saved)) Toast.makeText(activity, "Not saved: a catch filled the exclude list. Choose at most "
                    + MAX_SPECIES + " species.", Toast.LENGTH_LONG).show();
            }, () -> { excludeButton.setText(excludedLabel()); updateCoverage.run(); }, "None excluded");
        CheckBox excludeCaughtBox = new CheckBox(ui); excludeCaughtBox.setText("Exclude a species after catching it");
        synchronized (LOCK) { excludeCaughtBox.setChecked(excludeCaught); }
        body.addView(excludeCaughtBox);
        TextView excludeHelp = new TextView(ui); excludeHelp.setText("Also excludes its whole evolution family.");
        body.addView(excludeHelp);
        excludeCaughtBox.setOnCheckedChangeListener((v, checked) -> {
            synchronized (LOCK) { excludeCaught = checked; }
            Control.saveSettings();
            Control.event("shundo-sniper", "exclude caught " + (checked ? "ON" : "OFF"));
        });
        android.widget.Button minIvButton = new android.widget.Button(ui); minIvButton.setAllCaps(false);
        minIvButton.setText(minIvLabel()); body.addView(minIvButton);
        minIvButton.setOnClickListener(v -> {
            AlertDialog choose = ChoiceList.attach(Theme.builder(ui).setTitle("Min IV")
                .setNegativeButton("Cancel", null).create(), MIN_IV_LABELS, i -> setMinIv(MIN_IVS[i], () -> {
                    minIvButton.setText(minIvLabel()); updateCoverage.run();
                }));
            DialogLifecycle.bind(activity, choose, null);
            choose.setOnShowListener(d -> Theme.chrome(choose));
            choose.show();
        });
        CheckBox allBox = new CheckBox(ui); allBox.setText("Catch non-shiny too (needed for Zorua)");
        synchronized (LOCK) { allBox.setChecked(catchAll); }
        body.addView(allBox);
        CheckBox transferBox = new CheckBox(ui); transferBox.setText("Use Auto Transfer settings");
        synchronized (LOCK) { transferBox.setChecked(useTransferRules); }
        transferBox.setOnCheckedChangeListener((v, checked) -> {
            synchronized (LOCK) { useTransferRules = checked; }
            Control.saveSettings();
        });
        body.addView(transferBox);
        TextView transferHelp = new TextView(ui);
        transferHelp.setText("Requires Auto Transfer. Your rules apply to every new Sniper catch, including shinies. Check your keep settings first.");
        body.addView(transferHelp);
        BerryPriorityPicker.Source berrySource = new BerryPriorityPicker.Source("Shiny Sniper berries", "Default",
            ShundoSniper::berries, ShundoSniper::selectBerry);
        android.widget.Button berryButton = new android.widget.Button(ui); berryButton.setAllCaps(false);
        Runnable updateBerries = () -> berryButton.setText("Berry override: " + berrySource.summary());
        BerryPriorityPicker berryPicker = new BerryPriorityPicker(activity, updateBerries, berrySource);
        berryButton.setOnClickListener(v -> berryPicker.show());
        updateBerries.run();
        body.addView(berryButton);
        TextView berryHelp = new TextView(ui);
        berryHelp.setText("Default tries Golden Razz, then Razz. Pick Pinap first for extra Candy. If all your choices run out, Sniper throws without a berry.");
        body.addView(berryHelp);
        CheckBox backgroundBox = new CheckBox(ui); backgroundBox.setText("Backgrounds only");
        synchronized (LOCK) { backgroundBox.setChecked(backgroundsOnly); }
        body.addView(backgroundBox);
        TextView backgroundHelp = new TextView(ui); backgroundHelp.setText("Catches only shinies with a location or special background. With Catch non-shiny too, any match with one.");
        body.addView(backgroundHelp);
        CheckBox idBox = new CheckBox(ui); idBox.setText("Only spawns with an encounter ID");
        idBox.setChecked(encounterIdOnly);
        idBox.setOnCheckedChangeListener((v, checked) -> {
            synchronized (LOCK) { applyEncounterIdOnly(checked); }
            Control.saveSettings();
            Control.event("shundo-sniper", "encounter ID only " + (checked ? "ON" : "OFF"));
        });
        body.addView(idBox);
        CheckBox walkBox = new CheckBox(ui); walkBox.setText("Walk to each Pokémon");
        synchronized (LOCK) { walkBox.setChecked(walkToTargets); }
        body.addView(walkBox);
        TextView walkHelp = new TextView(ui);
        walkHelp.setText("Uses your current speed and skips targets too far away to reach in time. Autopilot can catch other Pokémon and spin stops. Changes apply to the next target.");
        body.addView(walkHelp);
        android.widget.Button gapButton = new android.widget.Button(ui); gapButton.setAllCaps(false);
        gapButton.setText(gapLabel()); body.addView(gapButton);
        Runnable travelOptions = () -> {
            boolean walking = walkBox.isChecked();
            walkHelp.setVisibility(walking ? android.view.View.VISIBLE : android.view.View.GONE);
            gapButton.setEnabled(!walking);
            gapButton.setAlpha(walking ? 0.4f : 1f);
        };
        travelOptions.run();
        walkBox.setOnCheckedChangeListener((v, checked) -> {
            synchronized (LOCK) { walkToTargets = checked; }
            travelOptions.run();
            Control.saveSettings();
        });
        gapButton.setOnClickListener(v -> {
            AlertDialog choose = ChoiceList.attach(Theme.builder(ui).setTitle("Time between teleports")
                .setNegativeButton("Cancel", null).create(), GAP_LABELS, i -> {
                    synchronized (LOCK) { gapSeconds = GAPS[i]; }
                    Control.saveSettings(); gapButton.setText(gapLabel());
                    Control.event("shundo-sniper", "teleport gap " + GAPS[i] + " s");
                });
            DialogLifecycle.bind(activity, choose, null);
            choose.setOnShowListener(d -> Theme.chrome(choose));
            choose.show();
        });
        android.widget.Button maxKmButton = new android.widget.Button(ui); maxKmButton.setAllCaps(false);
        maxKmButton.setText(maxKmLabel()); body.addView(maxKmButton);
        body.addView(distanceHelp);
        maxKmButton.setOnClickListener(v -> {
            AlertDialog choose = ChoiceList.attach(Theme.builder(ui).setTitle("Max distance from start")
                .setNegativeButton("Cancel", null).create(), MAX_KM_LABELS, i -> {
                    setMaxKm(MAX_KMS[i]); maxKmButton.setText(maxKmLabel()); updateCoverage.run();
                });
            DialogLifecycle.bind(activity, choose, null);
            choose.setOnShowListener(d -> Theme.chrome(choose));
            choose.show();
        });
        android.widget.Button extraButton = new android.widget.Button(ui); extraButton.setAllCaps(false);
        extraButton.setText(extraLabel()); body.addView(extraButton);
        extraButton.setOnClickListener(v -> {
            String[] labels = new String[EXTRA_MINS.length];
            for (int i = 0; i < labels.length; i++) labels[i] = EXTRA_MINS[i] == 0 ? "None" : "+" + EXTRA_MINS[i] + " min";
            AlertDialog choose = ChoiceList.attach(Theme.builder(ui).setTitle("Extra wait after cooldown")
                .setNegativeButton("Cancel", null).create(), labels, i -> {
                    synchronized (LOCK) { extraMin = EXTRA_MINS[i]; }
                    Control.saveSettings(); extraButton.setText(extraLabel());
                    Control.event("shundo-sniper", "extra wait " + EXTRA_MINS[i] + " min");
                });
            DialogLifecycle.bind(activity, choose, null);
            choose.setOnShowListener(d -> Theme.chrome(choose));
            choose.show();
        });
        liveIntervalButton.setText(liveIntervalLabel()); body.addView(liveIntervalButton);
        liveIntervalButton.setOnClickListener(v -> {
            AlertDialog choose = ChoiceList.attach(Theme.builder(ui).setTitle("LivePokeMap refresh")
                .setNegativeButton("Cancel", null).create(), ShundoPacing.LIVE_INTERVAL_LABELS, i -> {
                    int chosen = ShundoPacing.LIVE_INTERVALS[i];
                    synchronized (LOCK) {
                        liveIntervalSeconds = chosen;
                        nextLive = ShundoPacing.rescheduleLive(lastLive, chosen, Math.random());
                    }
                    Control.saveSettings(); liveIntervalButton.setText(liveIntervalLabel());
                    Control.event("shundo-sniper", "livepokemap refresh " + chosen + " s");
                });
            DialogLifecycle.bind(activity, choose, null);
            choose.setOnShowListener(d -> Theme.chrome(choose));
            choose.show();
        });
        body.addView(liveAreaButton); body.addView(areaHelp);
        liveAreaButton.setOnClickListener(v -> {
            LinearLayout regions = new LinearLayout(ui); regions.setOrientation(LinearLayout.VERTICAL); regions.setPadding(pad, pad / 2, pad, 0);
            TextView hint = new TextView(ui); hint.setText("None = whole world."); regions.addView(hint);
            CheckBox[] boxes = new CheckBox[ShundoPacing.LIVE_AREAS.length];
            String before; synchronized (LOCK) { before = liveArea; }
            for (int i = 0; i < boxes.length; i++) {
                boxes[i] = new CheckBox(ui); boxes[i].setText(ShundoPacing.LIVE_AREA_LABELS[i]);
                boxes[i].setChecked(ShundoPacing.liveAreaPicked(before, i)); regions.addView(boxes[i]);
            }
            AlertDialog choose = new AlertDialog.Builder(ui).setTitle("LivePokeMap area").setView(regions)
                .setNegativeButton("Cancel", null).setPositiveButton("Done", (d, w) -> {
                    StringBuilder picked = new StringBuilder();
                    for (int i = 0; i < boxes.length; i++) if (boxes[i].isChecked()) picked.append(picked.length() > 0 ? "," : "").append(ShundoPacing.LIVE_AREAS[i]);
                    String chosen = ShundoPacing.liveArea(picked.toString());
                    synchronized (LOCK) {
                        if (chosen.equals(liveArea)) return;
                        liveArea = chosen; liveNote = ""; lastLive = nextLive = 0; liveGen++;
                        candidates.values().removeIf(t -> "LivePokeMap".equals(t.source) && t.located() && maxKm <= 0 && !ShundoPacing.inLiveArea(chosen, t.lat, t.lon));
                    }
                    Control.saveSettings(); updateCoverage.run();
                    Control.event("shundo-sniper", "livepokemap area " + chosen);
                }).create();
            DialogLifecycle.bind(activity, choose, null);
            choose.setOnShowListener(d -> Theme.chrome(choose));
            choose.show();
        });
        TextView state = new TextView(ui); state.setText(statusText()); state.setPadding(0, pad / 2, 0, 0); body.addView(state);
        on.setOnClickListener(v -> {
            boolean start = !enabled;
            if (start && !hasSource()) { Toast.makeText(activity, "Pick a source first.", Toast.LENGTH_SHORT).show(); return; }
            setEnabled(activity, start); on.setText(startLabel()); state.setText(statusText());
        });
        allBox.setOnCheckedChangeListener((v, checked) -> { setCatchAll(checked); state.setText(statusText()); });
        backgroundBox.setOnCheckedChangeListener((v, checked) -> { setBackgroundsOnly(checked); state.setText(statusText()); });
        liveBox.setOnCheckedChangeListener((v, checked) -> { synchronized (LOCK) { useLive = checked; liveNote = ""; lastLive = nextLive = 0; liveGen++; } Control.saveSettings(); updateCoverage.run(); });
        feedBox.setOnCheckedChangeListener((v, checked) -> { synchronized (LOCK) { useFeed = checked; lastFeed = nextMoonani = nextShared = 0; } Control.saveSettings(); });
        pogoBox.setOnCheckedChangeListener((v, checked) -> { synchronized (LOCK) { usePogo = checked; nextPogo = 0; } Control.saveSettings(); });
        mapBox.setOnCheckedChangeListener((v, checked) -> {
            synchronized (LOCK) {
                usePogoMap = checked; pogoMapNote = ""; nextPogoMap = 0; liveGen++;
                if (!checked) {
                    candidates.values().removeIf(t -> PogoMapClient.NAME.equals(t.source));
                    if (destination != null && PogoMapClient.NAME.equals(destination.source)) {
                        if (walk != null) walk.cancel(Control.engine);
                        walk = null; destination = null;
                    }
                }
            }
            Control.saveSettings();
        });

        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("Shiny Sniper").setView(scroll).setPositiveButton("Done", null).create();
        Runnable refresh = new Runnable() {
            public void run() {
                if (!dialog.isShowing()) return;
                on.setText(startLabel());
                state.setText(statusText());
                updatePlateau.run();
                excludeButton.setText(excludedLabel());  // a catch can add to it while this is open
                boolean signedIn = SniperAccess.signedIn(activity);
                access.setText(signedIn ? "" : SniperAccess.status(activity));
                accessButton.setText(signedIn ? "Sign out" : SniperAccess.linking() ? "Waiting…" : "Sign in");
                accessButton.setEnabled(signedIn || !SniperAccess.linking());
                on.setEnabled(signedIn || enabled);
                main.postDelayed(this, 1000);
            }
        };
        DialogLifecycle.bind(activity, dialog, () -> {
            main.removeCallbacks(refresh);
            berryPicker.close();
            // A delayed dismiss from a previous window must not close its replacement.
            if (session.dialog == dialog) session.close();
        });
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog);
            warning.setTextColor(Theme.warn());
            Theme.card(dialog);
            main.post(refresh);
        });
        session.dialog = dialog;
        session.scroll = scroll;
        session.editors = editors;
        dialog.show();
        if (previous != null) {
            scroll.post(() -> { if (dialog.isShowing()) scroll.scrollTo(0, previous.scrollY); });
            if (dialog.isShowing()) Control.event("sniper-window-restored", "Shiny Sniper");
            editors.restore(previous.species);
        }
    }
}
