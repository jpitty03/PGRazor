package dev.pgrazor;

public final class RewardToastTest {
    static void eq(String want, String got) { if (!java.util.Objects.equals(want, got)) throw new AssertionError("want <" + want + "> got <" + got + ">"); }
    public static void main(String[] args) {
        eq("7 stops  +350 XP\n14 Poké Ball · 5 Potion · 3 Razz Berry",
           RewardToast.format("spin|7|350|0|0|0|PokeBall:14,Potion:5,RazzBerry:3"));
        eq("1 stop  +50 XP\n3 Great Ball · 1 Egg", RewardToast.format("spin|1|50|0|0|0|Egg:1,GreatBall:3"));
        eq("4 caught  +900 Stardust  +12 Candy  +1 XL  +400 XP", RewardToast.format("catch|4|400|900|12|1|"));
        eq("2 stops\n6 A · 5 B · 4 C · 3 D · 2 E · +1 more", RewardToast.format("spin|2|0|0|0|0|A:6,B:5,C:4,D:3,E:2,F:1"));
        eq("Golden Lure", RewardToast.name("TroyDiskSparkly"));
        eq("Silver Pinap Berry", RewardToast.name("SilverPinapBerry"));
        eq("Sinnoh Stone", RewardToast.name("Gen4EvolutionStone"));
        for (String bad : new String[]{null, "", "spin|0|0|0|0|0|", "gift|1|0|0|0|0|", "spin|1|x|0|0|0|", "spin|1|0|0|0|0|PokeBall", "spin|1|0|0|0|0", "spin|1|-1|0|0|0|"})
            eq(null, RewardToast.format(bad));
        System.out.println("RewardToast format OK");
    }
}
