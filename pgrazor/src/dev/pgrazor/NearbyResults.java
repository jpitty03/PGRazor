package dev.pgrazor;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.regex.Pattern;

/** List-only controls never change the overlay or the order of the shared view. */
final class NearbyResults {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern DEX = Pattern.compile("#?[0-9]+");
    private final String query;
    private final int dex;
    private final boolean ending;

    NearbyResults(String text, boolean ending) {
        query = fold(text.trim());
        this.ending = ending;
        int id = -1;
        if (DEX.matcher(query).matches()) {
            try { id = Integer.parseInt(query.startsWith("#") ? query.substring(1) : query); }
            catch (NumberFormatException overflow) { id = 0; }
        }
        dex = id;
    }

    private static String fold(String text) {
        return MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private boolean matches(NearbyItem item, IntFunction<String> name, long now) {
        if (query.isEmpty()) return true;
        int id = item.kind == NearbyItem.Kind.RAID && item.fort.egg(now) ? 0 : item.dexId();
        if (dex >= 0) return id > 0 && id == dex;
        if (id > 0 && fold(name.apply(id)).contains(query)) return true;
        return item.fort != null && fold(item.fort.name).contains(query);
    }

    List<NearbyItem> select(List<NearbyItem> shown, IntFunction<String> name, long now) {
        List<NearbyItem> out = new ArrayList<>();
        for (NearbyItem item : shown) {
            long end = item.endsAt(now);
            if ((end <= 0 || end > now) && matches(item, name, now)) out.add(item);
        }
        if (ending) Collections.sort(out, (a, b) -> Long.compare(deadline(a, now), deadline(b, now)));
        return out;
    }

    private static long deadline(NearbyItem item, long now) {
        long end = item.endsAt(now);
        return end > 0 ? end : Long.MAX_VALUE;
    }

    /** A position or a recycled row index alone cannot identify a sighting. */
    static boolean sameTarget(NearbyItem a, NearbyItem b) {
        if (a.kind != b.kind || a.lat != b.lat || a.lon != b.lon) return false;
        // Boss identity can legitimately change when an egg hatches. The raid window
        // and fort, not the initially unknown boss, identify the selected event.
        if (a.kind == NearbyItem.Kind.RAID) return a.fort != null && b.fort != null
            && a.fort.type == b.fort.type && !a.fort.id.isEmpty() && a.fort.id.equals(b.fort.id)
            && a.fort.raidStart == b.fort.raidStart && a.fort.raidEnd == b.fort.raidEnd;
        if (a.dexId() != b.dexId()) return false;
        if (a.row != null) return b.row != null && Objects.equals(a.row.base.encounterId, b.row.base.encounterId)
            && Objects.equals(a.row.base.form, b.row.base.form) && Objects.equals(a.row.base.costume, b.row.base.costume)
            && Objects.equals(a.row.base.gender, b.row.base.gender);
        if (a.feed != null) return b.feed != null && a.feed.providerName.equals(b.feed.providerName)
            && a.feed.recordId.equals(b.feed.recordId) && Objects.equals(a.feed.encounterId, b.feed.encounterId)
            && Objects.equals(a.feed.gender, b.feed.gender);
        return b.fort != null && a.fort.type == b.fort.type && a.fort.id.equals(b.fort.id)
            && (a.kind != NearbyItem.Kind.ROCKET || a.fort.incident == b.fort.incident);
    }

    /** The original map pin is a sighting; a genuinely different destination is not. */
    static boolean mapDestinationAllowed(NearbyItem picked, double lat, double lon,
                                         java.util.function.BooleanSupplier current) {
        if (!NearbyData.validPosition(lat, lon)) return false;
        return picked.lat != lat || picked.lon != lon || current.getAsBoolean();
    }

    static NearbyItem resolve(NearbyController.View view, long session, NearbyItem picked, int show, int minIv, long now) {
        if (session != view.session || picked.row != null && view.state != NearbyController.NativeState.READY) return null;
        long end = picked.endsAt(now);
        if (end > 0 && end <= now) return null;
        for (NearbyItem item : view.items) {
            if (item.lat != picked.lat || item.lon != picked.lon) continue;
            NearbyItem current = NearbyItem.filter(item, show, minIv, now);
            if (current != null && sameTarget(picked, current)) return current;
        }
        return null;
    }
}
