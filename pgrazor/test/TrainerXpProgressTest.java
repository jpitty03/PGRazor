package dev.pgrazor;

public final class TrainerXpProgressTest {
    private static void check(boolean value,String description) {
        if(!value)throw new AssertionError(description);
    }
    public static void main(String[] args) {
        check(TrainerXpProgress.of(0,100)==null,"unknown level");
        check(TrainerXpProgress.of(81,100)==null,"unknown future level");
        check(TrainerXpProgress.of(1,-1)==null,"unknown XP");
        TrainerXpProgress p=TrainerXpProgress.of(49,12_000_000);
        check(p.current==547_000 && p.required==1_300_000,"level 49 progress");
        p=TrainerXpProgress.of(50,12_753_000);
        check(p.current==0 && p.fraction()==0,"level boundary");
        p=TrainerXpProgress.of(70,100_000_000);
        check(p.current==p.required && p.fraction()==1,"research gate clamps fill");
        p=TrainerXpProgress.of(80,210_000_000);
        check(p.max && p.totalXp==210_000_000,"maximum level");
        System.out.println("PASS: trainer XP progress");
    }
}
