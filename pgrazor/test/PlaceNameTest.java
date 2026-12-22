package dev.pgrazor;

public final class PlaceNameTest {
    private static int failures;
    private static void check(boolean ok, String what) { if (!ok) { System.out.println("FAIL " + what); failures++; } }

    public static void main(String[] args) {
        String france = "\uD83C\uDDEB\uD83C\uDDF7";
        check(PlaceName.flag("FR").equals(france), "flag");
        check(PlaceName.flag("fr").equals("??") && PlaceName.flag(null).equals("??") && PlaceName.flag("FRA").equals("??"), "bad codes");
        check(new PlaceName(" Paris ", null, "Ile-de-France", "France", "FR").label().equals(france + " Paris, France"), "city and country");
        check(new PlaceName(null, "Yavapai County", "Arizona", "United States", null).label().equals("Yavapai County, United States"), "county when no city");
        check(new PlaceName("", " ", "Arizona", "United States", null).label().equals("Arizona, United States"), "state when no county");
        check(new PlaceName("Singapore", null, null, "Singapore", null).label().equals("Singapore"), "city state once");
        check(new PlaceName(null, null, null, "France", "FR").label().equals(france + " France"), "country only");
        check(new PlaceName("Paris", null, null, null, null).label().equals("Paris"), "city only");
        PlaceName none = new PlaceName(null, null, null, null, null);
        check(!none.known() && none.label().isEmpty(), "nothing known");
        check(PlaceName.key(48.8566, 2.3522).equals("48.86,2.35") && PlaceName.key(48.8566, 2.3522).equals(PlaceName.key(48.858, 2.351)), "near places share a key");
        if (failures > 0) System.exit(1);
        System.out.println("PlaceNameTest: ok");
    }
}
