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
        System.out.println("FeatureUi: " + FeatureIcons.ROWS.size() + " rows, " + FeatureIcons.DIALOGS.size() + " dialogs");
    }
}
