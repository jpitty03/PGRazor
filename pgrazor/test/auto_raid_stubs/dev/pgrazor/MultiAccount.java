package dev.pgrazor;

/** Shell: only the competing-run query AutoRaid consults. */
public final class MultiAccount {
    public enum Kind { RAID, GYM, ROCKET, MAX, DAILIES }
    public static boolean blocks(Kind k) { return false; }
}
