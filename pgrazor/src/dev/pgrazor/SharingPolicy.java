package dev.pgrazor;

/** Only the game's own wild sightings are eligible for encounter-only sharing. */
final class SharingPolicy {
    static boolean accepts(boolean fullMap, String type, String kind, String id) {
        if ("bye".equals(type)) return true;
        if (fullMap) return "pos".equals(type) || "raid".equals(type)
                || "catch".equals(type) || "encounter".equals(type);
        return "encounter".equals(type) && "wild".equals(kind)
                && id != null && id.matches("[0-9]{1,20}") && ShundoPacing.encounterId(id) != null;
    }
}
