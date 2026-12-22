package dev.pgrazor;

import java.util.Properties;

public final class GameDimTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static Properties saved(String value) { Properties p = new Properties(); if (value != null) p.setProperty("gameDim", value); return p; }
    public static void main(String[] args) {
        GameDim.read(saved(null)); check(GameDim.percent() == 0, "off at first");
        GameDim.read(saved("bad")); check(GameDim.percent() == 0, "a broken value is off");
        GameDim.read(saved("900")); check(GameDim.percent() == GameDim.MAX, "never fully black");
        GameDim.read(saved("44")); check(GameDim.percent() == 40, "steps of ten");
        Properties out = new Properties(); GameDim.write(out); check("40".equals(out.getProperty("gameDim")), "saved");
        check(GameDim.label(0).equals("Off") && GameDim.label(40).equals("40%"), "labels");

        check(GameDim.alpha(true, false, 1000) == 0, "waits at first");
        check(GameDim.alpha(true, false, 1000 + GameDim.SETTLE_MS - 1) == 0, "a short cover stays bright");
        check(GameDim.alpha(true, false, 1000 + GameDim.SETTLE_MS) == 0.4f, "a menu gets dark");
        check(GameDim.alpha(true, true, 2000) == 0, "the catch screen is bright at once");
        check(GameDim.alpha(true, false, 2010) == 0, "and the wait starts again after it");
        check(GameDim.alpha(true, false, 3000) == 0.4f && GameDim.alpha(false, false, 3010) == 0, "the map is bright at once");
        GameDim.read(saved("0")); GameDim.alpha(true, false, 4000);
        check(GameDim.alpha(true, false, 9000) == 0, "off stays off");
        System.out.println("GameDim: values, steps, settle wait, catch screen and map pass");
    }
}
