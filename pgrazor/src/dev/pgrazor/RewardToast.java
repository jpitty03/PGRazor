package dev.pgrazor;

import android.view.View;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Show rewards: one short pop-up after a Radius spin batch or a run of catches on the map, which skip the game's own
 * screens (so its reward animations never play). Native sends "rewards":
 * "kind|count|xp|stardust|candy|xl|Name:n,Name:n" (kind spin or catch; names are the game's Item enum names).
 */
public final class RewardToast {
    private RewardToast() {}

    static final long SHOW_MS = 4000;
    static final int MAX_ITEMS = 5;
    private static volatile WeakReference<TextView> view = new WeakReference<>(null);
    private static int shown;

    /** Pad's pop-up: a map-overlay pill it placed, hidden until a reward comes. */
    static void bind(TextView v) { view = new WeakReference<>(v); }

    /** A "rewards" event: shown when Show rewards is on; malformed text shows nothing. */
    static void show(String detail) {
        if (!Control.showRewards()) return;
        final String text = format(detail);
        final TextView v = view.get();
        if (text == null || v == null) return;
        v.post(() -> {
            final int id = ++shown;
            v.setText(text); v.setContentDescription(text.replace('\n', ' '));
            v.animate().cancel(); v.setAlpha(0f); v.setVisibility(View.VISIBLE);
            v.animate().alpha(1f).setDuration(150).start();
            v.postDelayed(() -> {
                if (id != shown) return;
                v.animate().alpha(0f).setDuration(300).withEndAction(() -> { if (id == shown) v.setVisibility(View.GONE); }).start();
            }, SHOW_MS);
        });
    }

    /** The pop-up text: a headline ("7 stops  +350 XP") and, for spins, the items. Null when malformed or empty. */
    static String format(String detail) {
        if (detail == null) return null;
        String[] p = detail.split("\\|", -1);
        if (p.length != 7 || !("spin".equals(p[0]) || "catch".equals(p[0]))) return null;
        int count, xp, dust, candy, xl;
        try {
            count = Integer.parseInt(p[1]); xp = Integer.parseInt(p[2]); dust = Integer.parseInt(p[3]);
            candy = Integer.parseInt(p[4]); xl = Integer.parseInt(p[5]);
        } catch (NumberFormatException e) { return null; }
        if (count <= 0 || xp < 0 || dust < 0 || candy < 0 || xl < 0) return null;
        boolean spin = "spin".equals(p[0]);
        StringBuilder s = new StringBuilder();
        s.append(count).append(spin ? (count == 1 ? " stop" : " stops") : " caught");
        if (dust > 0) s.append("  +").append(dust).append(" Stardust");
        if (candy > 0) s.append("  +").append(candy).append(" Candy");
        if (xl > 0) s.append("  +").append(xl).append(" XL");
        if (xp > 0) s.append("  +").append(xp).append(" XP");
        List<String[]> items = new ArrayList<>();
        if (!p[6].isEmpty()) {
            for (String one : p[6].split(",", -1)) {
                int colon = one.lastIndexOf(':');
                if (colon <= 0) return null;
                try {
                    int n = Integer.parseInt(one.substring(colon + 1));
                    if (n > 0) items.add(new String[]{one.substring(0, colon), String.valueOf(n)});
                } catch (NumberFormatException e) { return null; }
            }
        }
        items.sort((a, b) -> Integer.parseInt(b[1]) - Integer.parseInt(a[1]));
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < items.size() && i < MAX_ITEMS; i++) {
            if (line.length() > 0) line.append(" · ");
            line.append(items.get(i)[1]).append(' ').append(name(items.get(i)[0]));
        }
        if (items.size() > MAX_ITEMS) line.append(" · +").append(items.size() - MAX_ITEMS).append(" more");
        if (line.length() > 0) s.append('\n').append(line);
        return s.toString();
    }

    private static final Map<String, String> NAMES = new HashMap<>();
    static {
        String[] pairs = {
            "PokeBall", "Poké Ball", "TroyDisk", "Lure", "TroyDiskGlacial", "Glacial Lure", "TroyDiskMossy", "Mossy Lure",
            "TroyDiskMagnetic", "Magnetic Lure", "TroyDiskRainy", "Rainy Lure", "TroyDiskSparkly", "Golden Lure",
            "IncenseOrdinary", "Incense", "MoveRerollFastAttack", "Fast TM", "MoveRerollSpecialAttack", "Charged TM",
            "MoveRerollEliteFastAttack", "Elite Fast TM", "MoveRerollEliteSpecialAttack", "Elite Charged TM",
            "Gen4EvolutionStone", "Sinnoh Stone", "Gen5EvolutionStone", "Unova Stone", "UpGrade", "Up-Grade",
            "KingsRock", "King's Rock",
        };
        for (int i = 0; i + 1 < pairs.length; i += 2) NAMES.put(pairs[i], pairs[i + 1]);
    }

    /** The game's Item enum name in words: "RazzBerry" → "Razz Berry", with a few names the game shows differently. */
    static String name(String item) {
        String known = NAMES.get(item);
        if (known != null) return known;
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < item.length(); i++) {
            char c = item.charAt(i);
            if (i > 0 && Character.isUpperCase(c) && !Character.isUpperCase(item.charAt(i - 1))) s.append(' ');
            s.append(c);
        }
        return s.toString();
    }
}
