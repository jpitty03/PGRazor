package dev.pgrazor;

import java.util.Arrays;
import java.util.List;

public final class QuickMenuCategoriesTest {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        int[] customOrder = {17, 2, 5, 8, 16, 1, 6, 3, 14, 9, 13, 0, 15, 4, 10, 7, 12, 11, 18, 19};
        List<List<Integer>> groups = QuickMenuCategories.grouped(customOrder, 20);
        require(groups.size() == 4, "four categories");
        require(groups.get(QuickMenuCategories.EXPLORE).equals(Arrays.asList(5, 6, 3, 9, 0, 4)),
            "explore entries retain saved order");
        require(groups.get(QuickMenuCategories.MOVEMENT).equals(Arrays.asList(2, 1, 14, 7)),
            "movement entries retain saved order");
        require(groups.get(QuickMenuCategories.AUTOMATION).equals(Arrays.asList(17, 16, 13, 15, 10, 11)),
            "automation entries retain saved order");
        require(groups.get(QuickMenuCategories.ACCOUNT_DISPLAY).equals(Arrays.asList(8, 12, 18, 19, 20)),
            "account and display entries retain order with Settings last");
        require(QuickMenuCategories.categoryFor(19) == QuickMenuCategories.ACCOUNT_DISPLAY,
            "HUD belongs to account and display");
        require(QuickMenuCategories.categoryFor(20) == QuickMenuCategories.ACCOUNT_DISPLAY,
            "Settings belongs to account and display");
        System.out.println("PASS quick-menu category grouping and saved order");
    }
}
