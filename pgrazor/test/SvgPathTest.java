package dev.pgrazor;

import java.util.List;
import java.util.Map;

public final class SvgPathTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    static boolean near(float a, float b) { return Math.abs(a - b) < 0.01f; }
    static float[] last(List<float[]> s) { return s.get(s.size() - 1); }
    static float endX(float[] step) { return step[step.length - 2]; }
    static float endY(float[] step) { return step[step.length - 1]; }

    public static void main(String[] args) {
        // Absolute and relative lines, H/V, implicit line-to after M, close.
        List<float[]> s = SvgPath.parse("M4 5 6 7l2 0H20V9h-1v1Z");
        check(s.get(0)[0] == SvgPath.MOVE && s.get(1)[0] == SvgPath.LINE && near(s.get(1)[1], 6), "implicit line-to");
        check(near(s.get(2)[1], 8) && near(s.get(2)[2], 7), "relative l");
        check(near(s.get(3)[1], 20) && near(s.get(4)[2], 9), "H and V");
        check(near(s.get(5)[1], 19) && near(s.get(6)[2], 10), "relative h and v");
        check(last(s)[0] == SvgPath.CLOSE, "close");

        // Compact numbers: "-.4", "5.5.8" means 5.5 then .8, exponent.
        s = SvgPath.parse("M12 4l2.5 5 5.5.8-4 3.9");
        check(near(s.get(2)[1], 20) && near(s.get(2)[2], 9.8f), "dotted numbers");
        check(near(s.get(3)[1], 16) && near(s.get(3)[2], 13.7f), "negative without space");
        s = SvgPath.parse("M1e1 2E0");
        check(near(s.get(0)[1], 10) && near(s.get(0)[2], 2), "exponent");

        // Smooth cubic reflects the last control point.
        s = SvgPath.parse("M0 0C0 1 1 2 2 2S4 3 4 4");
        float[] smooth = s.get(2);
        check(smooth[0] == SvgPath.CUBIC && near(smooth[1], 3) && near(smooth[2], 2), "S reflection");

        // A full circle from two half arcs ends where it started and stays on the circle.
        s = SvgPath.parse("M12 12m-8 0a8 8 0 1 0 16 0a8 8 0 1 0-16 0");
        check(near(endX(last(s)), 4) && near(endY(last(s)), 12), "circle closes");
        int cubics = 0;
        for (float[] step : s) if (step[0] == SvgPath.CUBIC) {
            cubics++;
            float r = (float) Math.hypot(endX(step) - 12, endY(step) - 12);
            check(near(r, 8), "arc point on circle: " + r);
        }
        check(cubics == 4, "two half arcs make four quarter cubics, got " + cubics);

        // Sweep flag picks the side: from (4,17) to (20,17), large arc, sweep 1 passes above (y < 17).
        s = SvgPath.parse("M4 17a8 8 0 1 1 16 0");
        float minY = 99;
        for (float[] step : s) if (step[0] == SvgPath.CUBIC) minY = Math.min(minY, endY(step));
        check(minY < 10, "sweep goes over the top: " + minY);

        // Errors are reported, not ignored.
        for (String bad : new String[]{"4 5", "M4", "Mx 1", "M0 0A1 1 0 2 0 3 3", "M0 0Q1 1 2 2"}) {
            try { SvgPath.parse(bad); throw new AssertionError("accepted " + bad); }
            catch (IllegalArgumentException expected) {}
        }

        // Every rail icon parses and starts with a move.
        for (Map.Entry<String, String[]> e : RailIconPaths.PATHS.entrySet())
            for (String d : e.getValue()) {
                List<float[]> steps = SvgPath.parse(d);
                check(!steps.isEmpty() && steps.get(0)[0] == SvgPath.MOVE, "icon " + e.getKey());
            }
        System.out.println("SvgPath OK " + RailIconPaths.PATHS.size() + " icons");
    }
}
