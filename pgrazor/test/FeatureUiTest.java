package dev.pgrazor;

import java.util.Map;

/** Icons, explanations and task progress of the friendly UI. */
public final class FeatureUiTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) {
        for (Map.Entry<String, String> e : FeatureIcons.ROWS.entrySet())
            check(RailIconPaths.PATHS.containsKey(e.getValue()), "row " + e.getKey() + " has no icon " + e.getValue());
        for (Map<String, FeatureIcons.Mark> marks : java.util.List.of(FeatureIcons.DIALOGS, FeatureIcons.CHOICES))
            for (Map.Entry<String, FeatureIcons.Mark> e : marks.entrySet())
                check(RailIconPaths.PATHS.containsKey(e.getValue().icon), e.getKey() + " has no icon " + e.getValue().icon);

        check(FeatureIcons.dialog("Auto Gym").hue == Hue.BATTLE, "dialog title");
        check(FeatureIcons.dialog("Nearby here (3)").icon.equals("pin"), "the longest title start wins");
        check(FeatureIcons.dialog("Something else") == null && FeatureIcons.dialog(null) == null, "unknown title");
        FeatureIcons.Mark[] marks = FeatureIcons.choices(new String[]{"Teleport\nCooldown: 2 min", "Walk here\nAt your speed"});
        check(marks != null && marks[0].icon.equals("pin") && marks[1].icon.equals("walk"), "choice options");
        check(FeatureIcons.choices(new String[]{"Teleport", "Paris"}) == null, "no icons unless every option has one");
        check(FeatureIcons.row("No such row", "gauge").equals("gauge"), "row fallback");
        check(SettingsSearch.hint("High CP threshold (0–10000): 2500") != null, "a row with a range and a value keeps its explanation");

        TaskProgress p = TaskProgress.of("Walking to a raid · 3/10");
        check(p.text.equals("Walking to a raid") && p.count.equals("3 / 10") && Math.abs(p.fraction - 0.3f) < 0.001f, "count at the end");
        p = TaskProgress.of("Raid 2 of 5: waiting");
        check(p.count.equals("2 / 5") && p.text.equals("Raid 2 of 5: waiting"), "count inside the words");
        check(Math.abs(p.fraction - 0.2f) < 0.001f && TaskProgress.of("Battle 1 of 2: Battling Spark").fraction == 0, "the one that runs now is not done");
        check(TaskProgress.of("Tour · 2 of 4 visited").fraction == 0.5f, "a count of finished ones");
        for (String none : new String[]{null, "", "Running", "9/3", "1/0", "99999999999/3"})
            check(TaskProgress.of(none).fraction == -1 && TaskProgress.of(none).count.isEmpty(), "no progress in " + none);
        // Rails mounted to R: 6 buttons of 44 with gaps of 8, on a 400 wide window.
        float length = RailLayout.length(6, 44, 8);
        check(length == 312, "rail length");
        check(RailLayout.forward(12, 60, 4, 396, length) && RailLayout.fit(12, 60, 4, 396, length) == 1, "R at the left: the rail goes right in full size");
        check(!RailLayout.forward(340, 388, 4, 396, length) && RailLayout.fit(340, 388, 4, 396, length) == 1, "R at the right: the rail goes left");
        float fit = RailLayout.fit(176, 224, 4, 396, length);
        check(RailLayout.forward(176, 224, 4, 396, length) && fit < 1 && 224 + length * fit <= 396.01f, "R in the middle: the rail shrinks to fit");
        check(RailLayout.offset(0, 6, 44, 8, true) == 8 && RailLayout.offset(5, 6, 44, 8, true) == 268, "buttons go away from R");
        check(RailLayout.offset(0, 6, 44, 8, false) == 260 && RailLayout.offset(5, 6, 44, 8, false) == 0, "the first button stays next to R when the rail turns around");
        for (String task : TaskOptions.ALL.keySet()) {
            check(TaskOptions.ALL.get(task).length > 0, task + " has options");
            for (String option : TaskOptions.ALL.get(task)) check(!FeatureIcons.row(option, "").isEmpty(), task + " option without an icon: " + option);
        }

        check(FriendlyStatus.of(null).isEmpty() && FriendlyStatus.of("").isEmpty(), "no status");
        check(FriendlyStatus.of("Walking to a raid").equals("Walking to a raid"), "a plain status stays as it is");
        check(FriendlyStatus.of("Walking to a raid").equals(FriendlyStatus.of(FriendlyStatus.of("Walking to a raid"))), "twice is the same as once");
        check(!FriendlyStatus.of("waiting vgp.lane.catch.idle").contains("vgp.lane"), "internal keys do not reach the user");

        // Order of the map buttons: old, broken or partial values still give every button once.
        for (String saved : new String[]{null, "", "3,1", "3,3,3", "99,-1,x,,2", "13,12,11,10,9,8,7,6,5,4,3,2,1,0"}) {
            int[] order = RailOrder.parse(saved); boolean[] seen = new boolean[RailOrder.COUNT];
            check(order.length == RailOrder.COUNT, "order length for " + saved);
            for (int id : order) { check(!seen[id], "button twice in " + saved); seen[id] = true; }
            check(java.util.Arrays.equals(order, RailOrder.parse(RailOrder.text(order))), "order survives a save: " + saved);
        }
        check(RailOrder.parse("3,1")[0] == 3 && RailOrder.parse("3,1")[1] == 1, "the saved order comes first");

        check(Steps.next(32, 5, true, 0, 100) == 35 && Steps.next(32, 5, false, 0, 100) == 30, "a step goes to its grid");
        check(Steps.next(30, 5, true, 0, 100) == 35 && Steps.next(30, 5, false, 0, 100) == 25, "a full step from the grid");
        check(Steps.next(98, 5, true, 0, 99) == 99 && Steps.next(3, 5, false, 1, 99) == 1, "the limits hold");
        check(Steps.held(1, 1) == 1 && Steps.held(1, 12) == 5 && Steps.held(1, 40) == 10, "a held button goes faster");
        System.out.println("FeatureUi: " + FeatureIcons.ROWS.size() + " rows, " + FeatureIcons.DIALOGS.size() + " dialogs");
    }
}
