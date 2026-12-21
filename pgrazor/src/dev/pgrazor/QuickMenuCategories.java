package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/** Stable groups for the quick menu; entry IDs are the append-only positions in QuickMenu.CUSTOMIZABLE. */
final class QuickMenuCategories {
    static final int EXPLORE = 0, MOVEMENT = 1, AUTOMATION = 2, ACCOUNT_DISPLAY = 3, COUNT = 4;
    static final String[] LABELS = {"Explore", "Movement", "Automation", "Account & display"};

    private QuickMenuCategories() {}

    static int categoryFor(int id) {
        switch (id) {
            case 0: case 3: case 4: case 5: case 6: case 9:
                return EXPLORE;
            case 1: case 2: case 7: case 14:
                return MOVEMENT;
            case 10: case 11: case 13: case 15: case 16: case 17:
                return AUTOMATION;
            case 8: case 12: case 18: case 19: case 20:
                return ACCOUNT_DISPLAY;
            default:
                throw new IllegalArgumentException("Unknown quick-menu entry: " + id);
        }
    }

    static List<List<Integer>> grouped(int[] order, int settingsId) {
        List<List<Integer>> groups = new ArrayList<>();
        for (int i = 0; i < COUNT; i++) groups.add(new ArrayList<>());
        if (order != null) {
            boolean[] seen = new boolean[settingsId];
            for (int id : order) {
                if (id < 0 || id >= settingsId || seen[id]) continue;
                seen[id] = true;
                groups.get(categoryFor(id)).add(id);
            }
        }
        groups.get(ACCOUNT_DISPLAY).add(settingsId);
        return groups;
    }
}
