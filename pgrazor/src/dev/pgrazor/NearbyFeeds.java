package dev.pgrazor;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONObject;

/**
 * The Nearby engine shared by the list ({@link NearbyDialog}) and the overlay ({@link NearbyOverlay}):
 * settings, the enabled feeds and their request timing, the game's places, icons and display text.
 *
 * <p>Whoever is showing Nearby calls {@link #tick()} about once a second on the main thread. That renews
 * the native reader's and the game-places lease and starts any feed request that is due; when nobody
 * ticks for a few seconds both leases lapse and nothing more is requested. Feeds are asked one at a time
 * each, at most every {@link NearbyController#FETCH_INTERVAL_MS}, backing off after failures and never
 * retrying a refusal. Nothing here starts an encounter, a catch or movement.
 */
final class NearbyFeeds {
    static final String PREFS = "pgrazor-livefeed";
    static final String KEY_SHOW = "nearbyShow", KEY_MIN_IV = "nearbyMinIv", KEY_OVERLAY = "nearbyOverlay",
        KEY_OVERLAY_ALPHA = "nearbyOverlayAlpha", KEY_OVERLAY_TAP = "nearbyOverlayTap";
    /** What one tap on an overlay item does: walk (default) or teleport. A long press shows the details.
     *  (0, a retired "details" choice, reads as walk.) */
    static final int TAP_WALK = 1, TAP_TELEPORT = 2;
    /** The overlay's size in dp: nearbyOverlayW2/H2 (absent = default). W1/H1 belonged to the retired vertical layout. */
    static final String KEY_OVERLAY_W = "nearbyOverlayW", KEY_OVERLAY_H = "nearbyOverlayH";
    static final int OVERLAY_ALPHA_DEFAULT = 50, OVERLAY_SIZE_MAX_DP = 4000;
    /** The overlay is off or on (stored 2; 1, the retired vertical layout, reads as on). */
    static final int OVERLAY_OFF = 0, OVERLAY_ON = 2;
    private static final int OVERLAY_RETIRED_VERTICAL = 1;
    static final int[] MIN_IV_CHOICES = {0, 50, 66, 80, 90, 100};

    private static final String KEY_TARGETS = "nearbyTargets";
    private static final String KEY_HUNT = "nearbyHunt", KEY_HUNT_GOAL = "nearbyHuntGoal", KEY_DUST_GOAL = "nearbyDustGoal";
    private final java.util.BitSet targets = new java.util.BitSet();
    private boolean focused;
    private final Hunt.Alerts alerts=new Hunt.Alerts();
    private final NearbyItem.KecleonSeen kecleonSeen=new NearbyItem.KecleonSeen();
    private String huntProfile;
    private long huntStartedAt;

    void hunt(int rules){
        rules&=Hunt.ALL;
        Control.nearbyHunt=rules;
        alerts.clear();
        // The hunt preset (rules) is per account: targets already load per profile, so the rules do too.
        prefs().edit().putInt(KEY_HUNT,rules).apply();
        huntStartedAt=rules!=0?System.currentTimeMillis():0;
    }
    long huntStartedAt(){return huntStartedAt;}
    int huntGoal(){return Hunt.sanitizeGoal(readInt(KEY_HUNT_GOAL,0));}
    void setHuntGoal(int goal){prefs().edit().putInt(KEY_HUNT_GOAL,Hunt.sanitizeGoal(goal)).apply();}
    int dustGoal(){return Hunt.sanitizeDustGoal(readInt(KEY_DUST_GOAL,0));}
    void setDustGoal(int goal){prefs().edit().putInt(KEY_DUST_GOAL,Hunt.sanitizeDustGoal(goal)).apply();}

    void notifyMatches(NearbyController.View current,List<NearbyItem> shown){
        if((Control.nearbyHunt&Hunt.ALERT)==0||!Control.nearbyLive())return;
        List<NearbyItem> fresh=alerts.fresh(shown,System.currentTimeMillis(),current.state==NearbyController.NativeState.READY);
        if(fresh.isEmpty())return;
        NearbyItem first=fresh.get(0);
        String name=speciesName(first.dexId())+" · "+distanceTo(first);
        android.widget.Toast.makeText(app,"Hunt · "+name+(fresh.size()>1?"  +"+(fresh.size()-1):""),
            android.widget.Toast.LENGTH_SHORT).show();
    }

    /** Toasts once per feed-reported Kecleon stop + expiry, only while it is still active. */
    void notifyKecleon(List<NearbyItem> shown){
        if(!Control.nearbyLive())return;
        List<NearbyItem> fresh=kecleonSeen.fresh(shown,System.currentTimeMillis());
        if(fresh.isEmpty())return;
        NearbyItem first=fresh.get(0);
        String name=!first.fort.name.isEmpty()?first.fort.name:"PokéStop";
        android.widget.Toast.makeText(app,"Kecleon · "+name+" · "+distanceTo(first)+(fresh.size()>1?"  +"+(fresh.size()-1):""),
            android.widget.Toast.LENGTH_SHORT).show();
    }
    private String lastSelection;

    private static NearbyFeeds instance;

    static synchronized NearbyFeeds get(Context context) {
        if (instance == null) instance = new NearbyFeeds(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newFixedThreadPool(2, task -> {
        Thread t = new Thread(task, "pgrazor-nearby"); t.setDaemon(true); return t;
    });
    private final Feed[] feeds;
    private final LiveFeedIcons pokemonIcons;
    private final LruCache<String, Bitmap> placeIcons = new LruCache<>(24);
    /** Pokémon sprites cropped to what is drawn (the bundled art has wide transparent margins), by species. */
    private final LruCache<Integer, Bitmap> trimmedSprites = new LruCache<>(400);
    private volatile JSONObject names;
    // Main thread only.
    private long lastTickAt, viewAt, session;
    private String gamePlacesJson = "";
    private List<NearbyItem.Fort> gamePlaces = new ArrayList<>();
    private NearbyController.View view;

    private final class Feed {
        final NearbyProvider provider;
        long nextAt;
        int failures;
        boolean active, refused, inFlight;
        String error;
        Feed(NearbyProvider provider) { this.provider = provider; }
        void stop() {
            if (active) { try { provider.cancel(); } catch (RuntimeException ignored) {} }
            active = false; nextAt = 0; failures = 0; refused = false; error = null;
            Control.nearby.clearProvider(provider.name());
        }
    }

    private NearbyFeeds(Context app) {
        this.app = app;
        reloadTargets();
        // Every feed is always used (no per-feed switches).
        feeds = new Feed[] { new Feed(new IflowNearbyClient()), new Feed(new LivePokeMapFeed(app)) };
        pokemonIcons = new LiveFeedIcons(app);
        worker.execute(() -> {
            NestStore.retireHistory(app);
            try (InputStream in = PgAssets.open(app, "pgrazor/map-icons/pokemon-names.json")) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096]; int count;
                while ((count = in.read(buffer)) != -1) { if (bytes.size() + count > 2 * 1024 * 1024) return; bytes.write(buffer, 0, count); }
                names = new JSONObject(bytes.toString("UTF-8"));
            } catch (Exception ignored) { }
        });
    }

    // ------------------------------------------------------------------ settings (per account)

    private SharedPreferences prefs() { return AccountProfiles.preferences(app, PREFS); }
    private int readInt(String key, int fallback) {
        try { return prefs().getInt(key, fallback); } catch (ClassCastException e) { return fallback; }
    }

    void reloadTargets() {
        String id=AccountProfiles.currentId();
        if(!java.util.Objects.equals(huntProfile,id)){
            huntProfile=id;lastSelection=null;
            // Restore this profile's saved hunt preset instead of silently dropping the hunt.
            hunt(readInt(KEY_HUNT,0)&Hunt.ALL);
        }else if(Control.nearbyHunt==0){
            // Account switches clear the mask in memory (Control.quiesceAccounts) but keep the preset.
            int saved=readInt(KEY_HUNT,0)&Hunt.ALL;
            if(saved!=0)hunt(saved);
        }
        String value;
        try { value = prefs().getString(KEY_TARGETS, ""); }
        catch (ClassCastException damaged) { value = ""; }
        if (value.equals(lastSelection)) return;
        loadTargets(value);
        focus(false);
    }

    private void loadTargets(String value) {
        lastSelection = value;
        Control.setNearbyTargets(value);
        targets.clear();
        if (!Control.nearbyTargets.isEmpty())
            for (String id : Control.nearbyTargets.split(",")) targets.set(Integer.parseInt(id));
    }

    void saveTargets(String value) {
        loadTargets(value);
        prefs().edit().putString(KEY_TARGETS, Control.nearbyTargets).apply();
        focus(true);
    }

    void focus(boolean enabled) { focused = enabled && !targets.isEmpty(); }
    boolean focused() { return focused; }
    int targetCount() { return targets.cardinality(); }
    boolean matches(int dex) { return !focused || dex > 0 && targets.get(dex); }
    boolean includes(NearbyItem item) {
        return (!focused||item.isPokemon()&&matches(item.dexId()))&&
            Hunt.matches(Control.nearbyHunt,item,PokemonDumpSettings.inventory());
    }

    int show() { return readInt(KEY_SHOW, NearbyItem.SHOW_DEFAULT) & NearbyItem.SHOW_ALL; }
    int minIv() { return Math.max(0, Math.min(100, readInt(KEY_MIN_IV, 0))); }
    int overlay() { int m = readInt(KEY_OVERLAY, OVERLAY_OFF); return m == OVERLAY_ON || m == OVERLAY_RETIRED_VERTICAL ? OVERLAY_ON : OVERLAY_OFF; }

    void setShow(int value) { prefs().edit().putInt(KEY_SHOW, value & NearbyItem.SHOW_ALL).apply(); }
    void setMinIv(int value) { prefs().edit().putInt(KEY_MIN_IV, Math.max(0, Math.min(100, value))).apply(); }
    int overlayTap() { return readInt(KEY_OVERLAY_TAP, TAP_WALK) == TAP_TELEPORT ? TAP_TELEPORT : TAP_WALK; }
    void setOverlayTap(int value) { prefs().edit().putInt(KEY_OVERLAY_TAP, value == TAP_TELEPORT ? TAP_TELEPORT : TAP_WALK).apply(); }
    /** Overlay background opacity, 0..100 percent. */
    int overlayAlpha() { return Math.max(0, Math.min(100, readInt(KEY_OVERLAY_ALPHA, OVERLAY_ALPHA_DEFAULT))); }
    void setOverlayAlpha(int value) { prefs().edit().putInt(KEY_OVERLAY_ALPHA, Math.max(0, Math.min(100, value))).apply(); }
    /** The saved overlay size {widthDp, heightDp}, or null for the default. */
    int[] overlaySize() {
        int w = readInt(KEY_OVERLAY_W + OVERLAY_ON, 0), h = readInt(KEY_OVERLAY_H + OVERLAY_ON, 0);
        return w > 0 && h > 0 && w <= OVERLAY_SIZE_MAX_DP && h <= OVERLAY_SIZE_MAX_DP ? new int[]{w, h} : null;
    }
    void setOverlaySize(int widthDp, int heightDp) {
        prefs().edit().putInt(KEY_OVERLAY_W + OVERLAY_ON, Math.max(1, Math.min(OVERLAY_SIZE_MAX_DP, widthDp)))
            .putInt(KEY_OVERLAY_H + OVERLAY_ON, Math.max(1, Math.min(OVERLAY_SIZE_MAX_DP, heightDp))).apply();
    }
    void resetOverlaySize() {
        prefs().edit().remove(KEY_OVERLAY_W + OVERLAY_ON).remove(KEY_OVERLAY_H + OVERLAY_ON)
            .remove(KEY_OVERLAY_W + OVERLAY_RETIRED_VERTICAL).remove(KEY_OVERLAY_H + OVERLAY_RETIRED_VERTICAL).apply();
    }
    void setOverlay(boolean on) { prefs().edit().putInt(KEY_OVERLAY, on ? OVERLAY_ON : OVERLAY_OFF).apply(); }

    // ------------------------------------------------------------------ the heartbeat

    /** Renews the leases and starts due feed requests. Main thread; cheap when called more than once a second. */
    void tick() {
        long now = SystemClock.elapsedRealtime();
        if (lastTickAt != 0 && now - lastTickAt < 900) return;
        lastTickAt = now;
        reloadTargets();
        Control.nearby.touch();
        Control.leaseMapPoi();
        observe();
        for (Feed f : feeds) {
            f.active = true;
            maybeFetch(f, now);
        }
    }

    private void observe() {
        Control.nearby.observe(AccountProfiles.currentId(), Control.engine.latitude, Control.engine.longitude);
        long next = Control.nearby.session();
        if (session == next) return;
        session = next;
        view = null;
        for (Feed f : feeds) {
            if (f.failures == 0) f.nextAt = 0;
            if (!f.refused) f.error = null;
        }
    }

    NearbyItem resolve(long token, NearbyItem item) {
        observe();
        if (!Control.nearby.current(token)) return null;
        viewAt = 0;
        NearbyItem current=NearbyResults.resolve(view(),token,item,show(),minIv(),System.currentTimeMillis());
        return current!=null&&includes(current)?current:null;
    }

    /** Nobody shows Nearby any more (the list closed and the overlay is off): stop at once instead of waiting for the lease. */
    void release() {
        if (overlay() != OVERLAY_OFF) return;
        // Closing Nearby pauses the session. Only End hunt clears the saved preset.
        Control.nearbyHunt=0;
        alerts.clear();
        huntStartedAt=0;
        focused = false;
        for (Feed f : feeds) f.stop();
        Control.nearby.close();
        lastTickAt = 0; view = null;
    }

    private void maybeFetch(Feed f, long now) {
        NearbyProvider p = f.provider;
        if (f.inFlight) return;
        // Signed out (LivePokeMap clears its sign-in on a 401): wait without asking; a new sign-in starts afresh.
        if (!p.ready()) {
            Control.nearby.clearProvider(p.name());
            if (view != null && view.feedAges.containsKey(p.name())) viewAt = 0;
            f.error = null; f.refused = false; f.failures = 0; f.nextAt = 0; return;
        }
        if (f.refused || (f.nextAt != 0 && now < f.nextAt)) return;
        List<NearbyData.NativeRow> natives = Control.nearby.nativeRows();
        // A fixture answer is made from the loaded rows, so it waits for them; a networked feed does not.
        if (!p.networked() && natives.isEmpty()) return;
        double lat = Control.engine.latitude, lon = Control.engine.longitude;
        if (!NearbyData.validPosition(lat, lon)) return;
        f.inFlight = true; f.nextAt = now + NearbyController.FETCH_INTERVAL_MS;
        final long token = Control.nearby.beginFetch();
        worker.execute(() -> {
            NearbyData.ProviderSnapshot answer = null; String error = null; long retryAfter = 0; boolean refusal = false;
            try { answer = p.fetch(token, lat, lon, NearbyController.RADIUS_KM, p.networked() ? null : natives,
                System.currentTimeMillis(), SystemClock.elapsedRealtime()); }
            catch (NearbyProvider.Failure e) { error = e.getMessage(); retryAfter = e.retryAfterMs; refusal = e.refused(); }
            catch (Exception e) { error = "unavailable"; }
            final NearbyData.ProviderSnapshot done = answer; final String failed = error;
            final long wait = retryAfter; final boolean stop = refusal;
            main.post(() -> {
                f.inFlight = false;
                if (!f.active || !Control.nearby.current(token)) return;
                observe();
                if (token != session || !p.ready()) return;
                if (done != null) {
                    f.failures = 0;
                    if (Control.nearby.acceptProvider(done)) { f.error = null; viewAt = 0; }
                } else if (failed != null && !"Cancelled".equals(failed)) {
                    f.error = failed;
                    if (stop) f.refused = true;  // not retried until the feed is switched off and on again
                    else f.nextAt = SystemClock.elapsedRealtime() + NearbyController.retryDelayMs(++f.failures, wait);
                }
            });
        });
    }

    NearbyController.View refresh() {
        observe(); viewAt = 0;
        return view();
    }

    /** The combined list (unfiltered), recomputed at most twice a second. */
    NearbyController.View view() {
        long now = SystemClock.elapsedRealtime();
        String places = Control.mapPoiSnapshot();
        if (!places.equals(gamePlacesJson)) { gamePlacesJson = places; gamePlaces = NearbyItem.parseGame(places); viewAt = 0; }
        if (view == null || view.session != Control.nearby.session() || viewAt == 0 || now - viewAt >= 500) {
            view = Control.nearby.view(Control.engine.latitude, Control.engine.longitude, gamePlaces);
            viewAt = now;
        }
        return view;
    }

    /** The view's items that pass the current filter. */
    List<NearbyItem> shown(NearbyController.View v) {
        int show = show(), minIv = minIv();
        long now = System.currentTimeMillis();
        List<NearbyItem> out = new ArrayList<>();
        for (NearbyItem item : v.items) {
            NearbyItem kept = NearbyItem.filter(item, show, minIv, now);
            if (kept != null && includes(kept)) out.add(kept);
        }
        return out;
    }

    // ------------------------------------------------------------------ status text

    String gameStatus(NearbyController.View v) {
        long age = Math.max(0, v.nativeAgeMs / 1000);
        switch (v.state) {
            case WAITING: return "Waiting for the game's map…";
            case EMPTY: return "The game has no wild Pokémon loaded right now" + gamePlacesSummary(" · ") + ".";
            case READY: return "Game: " + v.rows.size() + " Pokémon" + gamePlacesSummary(", ") + " loaded · updated " + age + "s ago" + (v.complete ? "" : " · some could not be read");
            case STALE: return "Game: not updating" + (v.message.isEmpty() ? "" : " (" + v.message + ")") + " · showing the last list";
            default: return v.message.isEmpty() ? "The game's map is not available right now." : v.message;
        }
    }

    /** ", 12 gyms (3 raids), 40 stops, 2 Max Battles" from the game's own places; empty when it has none. */
    private String gamePlacesSummary(String lead) {
        int gyms = 0, raids = 0, stops = 0, stations = 0;
        long now = System.currentTimeMillis();
        for (NearbyItem.Fort f : gamePlaces) {
            if (f.type == NearbyItem.Fort.Type.GYM) { gyms++; if (f.raidActive(now)) raids++; }
            else if (f.type == NearbyItem.Fort.Type.STOP) stops++;
            else if (f.type == NearbyItem.Fort.Type.STATION && !f.stationEnded(now)) stations++;
        }
        if (gyms == 0 && stops == 0 && stations == 0) return "";
        String base = lead + gyms + (gyms == 1 ? " gym" : " gyms") + " (" + raids + (raids == 1 ? " raid)" : " raids)") + ", " + stops + (stops == 1 ? " stop" : " stops");
        return stations > 0 ? base + ", " + stations + (stations == 1 ? " Max Battle" : " Max Battles") : base;
    }

    /** One line per feed: its age, or why it has nothing. */
    String feedStatus(NearbyController.View v) {
        StringBuilder sb = new StringBuilder();
        for (Feed f : feeds) {
            String name = f.provider.name();
            if (sb.length() > 0) sb.append(" · ");
            sb.append(name).append(": ");
            Long age = v.feedAges.get(f.provider.name());
            if (!f.provider.ready()) sb.append(f.provider.notReadyReason());
            else if (f.error != null && age == null) sb.append(f.error);
            else if (age != null) { sb.append(age / 1000).append("s ago"); if (f.error != null) sb.append(" (").append(f.error).append(')'); }
            else sb.append(f.inFlight ? "loading…" : "waiting");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ names, icons and text

    String speciesName(int dex) {
        JSONObject n = names;
        String text = n == null || dex <= 0 ? "" : n.optString(Integer.toString(dex), "");
        return text.isEmpty() ? (dex > 0 ? "#" + dex : "") : text;
    }

    /** A bundled icon for the item, or null for a letter fallback. Main thread. */
    Bitmap icon(NearbyItem item, long now) {
        switch (item.kind) {
            case POKEMON: return sprite(item.dexId());
            case RAID:
                if (!item.fort.egg(now) && item.fort.raidBoss > 0) { Bitmap b = sprite(item.fort.raidBoss); if (b != null) return b; }
                return placeIcon(raidIcon(item.fort, now));
            case MAX_BATTLE: return item.fort.stationBoss > 0 ? sprite(item.fort.stationBoss) : null;
            case GYM: {
                String t = item.fort.team;
                return placeIcon(t.equals("Mystic") ? "team-blue.png" : t.equals("Valor") ? "team-red.png" : t.equals("Instinct") ? "team-yellow.png" : "gym.png");
            }
            case STOP: return placeIcon("stop.png");
            default: return null;
        }
    }

    /** A species sprite cropped to a square around its drawn pixels (small margin kept), so it fills its icon. */
    Bitmap sprite(int dex) {
        if (dex <= 0) return null;
        Bitmap cached = trimmedSprites.get(dex);
        if (cached != null) return cached;
        Bitmap b = pokemonIcons.pokemon(dex);
        if (b == null) return null;
        Bitmap out = trim(b);
        trimmedSprites.put(dex, out);
        return out;
    }

    static Bitmap trim(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        if (w <= 2 || h <= 2) return b;
        int[] px = new int[w * h];
        try { b.getPixels(px, 0, w, 0, 0, w, h); } catch (RuntimeException e) { return b; }
        int left = w, top = h, right = -1, bottom = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                if ((px[row + x] >>> 24) > 24) {
                    if (x < left) left = x; if (x > right) right = x;
                    if (y < top) top = y; if (y > bottom) bottom = y;
                }
            }
        }
        if (right < 0) return b;
        int side = Math.max(right - left + 1, bottom - top + 1);
        int half = (side + side / 12) / 2 + 1;  // square, with a thin margin
        int cx = (left + right) / 2, cy = (top + bottom) / 2;
        int x0 = Math.max(0, cx - half), y0 = Math.max(0, cy - half), x1 = Math.min(w, cx + half + 1), y1 = Math.min(h, cy + half + 1);
        if (x1 - x0 >= w - 2 && y1 - y0 >= h - 2) return b;  // already tight
        try { return Bitmap.createBitmap(b, x0, y0, x1 - x0, y1 - y0); } catch (RuntimeException e) { return b; }
    }

    /** The map's raid art, chosen from the tier text the same way the map does. */
    static String raidIcon(NearbyItem.Fort f, long now) {
        String tier = f.raidTier, n = tier.toLowerCase(Locale.US);
        boolean egg = f.egg(now);
        if (n.contains("shadow")) return egg ? "raid-shadow.png" : "raid-shadow-active.png";
        if (n.contains("primal")) return egg ? "raid-primal.png" : "raid-primal-active.png";
        if (n.contains("ultra")) return "raid-ultra.png";
        if (n.contains("mega")) return "raid-mega-active.png";
        if (!egg) return "raid-active.png";
        String digits = tier.replaceAll("[^0-9]", "");
        if (digits.length() == 1) { int level = digits.charAt(0) - '0'; return level >= 5 ? "raid-legendary.png" : level >= 3 ? "raid-rare.png" : "raid-normal.png"; }
        return "raid-active.png";
    }

    private Bitmap placeIcon(String file) {
        Bitmap b = placeIcons.get(file);
        if (b != null) return b;
        try (InputStream in = PgAssets.open(app, "pgrazor/map-icons/" + file)) { b = BitmapFactory.decodeStream(in); }
        catch (Exception e) { b = null; }
        if (b != null) placeIcons.put(file, b);
        return b;
    }

    /** Letter and colour for the fallback badge. */
    static String letter(NearbyItem item) {
        switch (item.kind) { case RAID: return "R"; case ROCKET: return "TR"; case MAX_BATTLE: return "M"; case GYM: return "G"; case STOP: return "S"; default: return "P"; }
    }
    static int letterColor(NearbyItem item) {
        switch (item.kind) {
            case RAID: return 0xff9741cd; case ROCKET: return 0xff202020; case MAX_BATTLE: return 0xffc2185b;
            case GYM: return 0xffdf7c23; case STOP: return 0xff1d78e6; default: return 0xff2ea064;
        }
    }

    String title(NearbyItem item, long now) {
        NearbyItem.Fort f = item.fort;
        switch (item.kind) {
            case POKEMON: return speciesName(item.dexId()) + (item.row != null && Boolean.TRUE.equals(item.row.shiny) ? "  ✨" : "");
            case RAID: {
                String tier = f.tierLabel();
                if (f.egg(now)) return (tier.isEmpty() ? "Raid" : tier) + " egg";
                return f.raidBoss > 0 ? speciesName(f.raidBoss) + " raid" : (tier.isEmpty() ? "Raid" : tier + " raid");
            }
            case ROCKET: return "Team GO Rocket " + f.rocket(now);
            case MAX_BATTLE: return f.stationBoss > 0 ? speciesName(f.stationBoss) + " Max Battle" : "Max Battle";
            case GYM: return f.name.isEmpty() ? "Gym" : f.name;
            default: return f.name.isEmpty() ? "PokéStop" : f.name;
        }
    }

    /** The list's second line. */
    String subtitle(NearbyItem item, long now) {
        StringBuilder sb = new StringBuilder();
        NearbyItem.Fort f = item.fort;
        switch (item.kind) {
            case POKEMON: {
                Integer cp = item.cp();
                sb.append(cp == null ? "CP ?" : "CP " + cp);
                NearbyData.Ivs ivs = item.ivs();
                Double pct = item.ivPercent();
                sb.append(" · ").append(ivs != null ? Math.round(ivs.percent()) + "% (" + ivs + ")" : pct != null ? Math.round(pct) + "% reported" : "IV ?");
                String source = source(item);
                if (!source.isEmpty()) sb.append(" · ").append(source);
                break;
            }
            case RAID:
                if (f.raidTier.length() > 0 && f.raidBoss > 0 && !f.egg(now)) sb.append(f.tierLabel());
                if (!f.name.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(f.name);
                gymState(sb, f);
                sb.append(sb.length() > 0 ? " · " : "").append(f.egg(now) ? "hatches in " + countdown(f.raidStart - now) : "ends in " + countdown(f.raidEnd - now));
                break;
            case ROCKET: sb.append(f.name.isEmpty() ? "PokéStop" : f.name).append(" · ends in ").append(countdown(f.incidentEnd - now)); break;
            case MAX_BATTLE:
                if (f.battleLevel > 0) sb.append(f.battleLevel).append("★");
                if (f.stationEnd > 0) sb.append(sb.length() > 0 ? " · " : "").append("ends in ").append(countdown(f.stationEnd - now));
                break;
            case GYM:
                sb.append(f.team.isEmpty() ? "Team unknown" : f.team);
                if (f.slots >= 0 && f.slots <= 6) sb.append(" · ").append(f.slots).append(f.slots == 1 ? " spot open" : " spots open");
                if (item.inGame() && !f.raidActive(now)) sb.append(" · no raid");  // the game's map knows every raid at the gyms it loaded
                break;
            default:
                sb.append("PokéStop");
                if (f.kecleonActive(now)) sb.append(" · Kecleon here (ends in ").append(countdown(f.kecleonUntil - now)).append(")");
                break;
        }
        appendDistance(sb, item);
        long end = item.endsAt(now);
        if (item.kind == NearbyItem.Kind.POKEMON && end > 0) sb.append(" · leaves in ").append(countdown(end - now));
        if (!item.isPokemon() && !item.inGame()) sb.append(" · ").append(String.join(", ", item.fort.sources));
        return sb.toString();
    }

    /** " · Valor · 2 spots open" for a gym whose team or spots are known. */
    private static void gymState(StringBuilder sb, NearbyItem.Fort f) {
        if (f.type != NearbyItem.Fort.Type.GYM) return;
        if (!f.team.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(f.team);
        if (f.slots >= 0 && f.slots <= 6) sb.append(sb.length() > 0 ? " · " : "").append(f.slots).append(f.slots == 1 ? " spot open" : " spots open");
    }

    /**
     * The overlay's line, without distance: "93%", "T5 · 12:03", "Leader · 4:10", "5★", "2 open". Compact (a narrow
     * tile) keeps only the part that matters most: a raid's or invasion's timer.
     */
    String overlayLine(NearbyItem item, long now, boolean compact) {
        NearbyItem.Fort f = item.fort;
        switch (item.kind) {
            case POKEMON: {
                Double pct = item.ivPercent();
                return pct != null ? Math.round(pct) + "%" : item.cp() != null ? "CP " + item.cp() : "?";
            }
            case RAID: {
                String time = countdown(f.egg(now) ? f.raidStart - now : f.raidEnd - now);
                if (compact) return time;
                String tier = f.raidTier.replaceAll("[^0-9]", "");
                return (tier.isEmpty() ? "Raid" : "T" + tier) + " · " + time;
            }
            case ROCKET: {
                String time = countdown(f.incidentEnd - now);
                return compact ? time : f.rocket(now) + " · " + time;
            }
            case MAX_BATTLE: {
                String level = f.battleLevel > 0 ? f.battleLevel + "★" : "Max";
                return compact || f.stationEnd <= now ? level : level + " · " + countdown(f.stationEnd - now);
            }
            case GYM: return f.slots >= 0 && f.slots <= 6 ? f.slots + " open" : f.team;
            default:
                if (f.kecleonActive(now)) {
                    String time = countdown(f.kecleonUntil - now);
                    return compact ? time : "Kecleon · " + time;
                }
                return compact ? "" : "Stop";
        }
    }

    /** Where a Pokémon's numbers came from; empty for a loaded one with nothing known. */
    static String source(NearbyItem item) {
        NearbyData.Row r = item.row;
        if (r == null) return "not loaded yet · " + String.join(", ", item.feedSources);
        if (r.hasOwnDetails() && r.usesProvider()) return "Game + " + r.provider.providerName;
        if (r.hasOwnDetails()) return "Game";
        if (r.usesProvider()) return r.provider.providerName + (r.providerVerified ? "" : " estimate");
        if (r.match == NearbyData.Match.CONFLICT) return "ambiguous match";
        return "";
    }

    private static void appendDistance(StringBuilder sb, NearbyItem item) {
        String d = distanceTo(item);
        if (!d.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(d);
    }
    static String distanceTo(NearbyItem item) {
        double meters = NearbyData.distanceMeters(Control.engine.latitude, Control.engine.longitude, item.lat, item.lon);
        return Double.isFinite(meters) ? distance(meters) : "";
    }
    static String distance(double meters) {
        return meters < 1000 ? Math.round(meters) + " m" : String.format(Locale.US, "%.1f km", meters / 1000);
    }
    static String countdown(long millis) {
        long total = Math.max(0, millis) / 1000;
        if (total >= 3600) return String.format(Locale.US, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60);
        return String.format(Locale.US, "%d:%02d", total / 60, total % 60);
    }

    // ------------------------------------------------------------------ LivePokeMap

    /** LivePokeMap's viewport, with the user's own LivePokeMap sign-in. Skipped (no request) while signed out. */
    private static final class LivePokeMapFeed implements NearbyProvider {
        private final LiveFeedClient client;
        LivePokeMapFeed(Context app) { client = new LiveFeedClient(new LiveFeedSession(app)); }
        public String name() { return NearbyLivePokeMap.NAME; }
        public boolean networked() { return true; }
        public NearbyData.Capabilities capabilities() { return new NearbyData.Capabilities(false, false); }
        public boolean ready() { return client.signedIn(); }
        public String notReadyReason() { return "sign in under Feeds > LivePokeMap"; }
        public void cancel() { client.cancel(); }
        public NearbyData.ProviderSnapshot fetch(long generation, double lat, double lon, double radiusKm,
                                                 List<NearbyData.NativeRow> natives, long nowUnixMs, long nowMonotonicMs) throws Exception {
            LiveFeedData.Snapshot snap;
            try { snap = client.fetch(lat, lon, Math.max(1, radiusKm), 0); }
            catch (LiveFeedClient.FeedException e) { throw new NearbyProvider.Failure(e.getMessage(), e.status, e.retryAfterMs); }
            return NearbyLivePokeMap.convert(snap, generation, nowMonotonicMs, lat, lon, radiusKm);
        }
    }
}
