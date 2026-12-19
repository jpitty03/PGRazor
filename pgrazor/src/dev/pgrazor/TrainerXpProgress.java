package dev.pgrazor;

/** XP thresholds from PLAYER_LEVEL_SETTINGS in the Pokémon GO Game Master.
 *  Snapshot: https://github.com/PokeMiners/game_masters (December 2026).
 *  The reported trainer level remains authoritative when research is required.
 */
final class TrainerXpProgress {
    private static final long[] TOTAL = {
        0, 2500, 5500, 9000, 13000, 18000, 24000, 31000,
        39000, 48000, 58000, 70000, 84000, 100000, 118000, 139000,
        163500, 191500, 223000, 258000, 300000, 349000, 405000, 468000,
        538000, 621000, 717000, 826000, 948000, 1083000, 1241000, 1422000,
        1626000, 1853000, 2103000, 2393000, 2723000, 3093000, 3503000, 3953000,
        4473000, 5063000, 5723000, 6453000, 7253000, 8153000, 9153000, 10253000,
        11453000, 12753000, 14193000, 15773000, 17493000, 19353000, 21353000, 23553000,
        25953000, 28553000, 31353000, 34353000, 37703000, 41403000, 45453000, 49853000,
        54603000, 59853000, 65603000, 71853000, 78603000, 85853000, 93853000, 102603000,
        112103000, 122353000, 133353000, 145353000, 158353000, 172353000, 187353000, 203353000,
    };
    final int level;
    final long current, required, totalXp;
    final boolean max;

    private TrainerXpProgress(int level,long current,long required,long totalXp,boolean max) {
        this.level=level;this.current=current;this.required=required;this.totalXp=totalXp;this.max=max;
    }
    static TrainerXpProgress of(int level,long xp) {
        if(level<1||level>TOTAL.length||xp<0)return null;
        if(level==TOTAL.length)return new TrainerXpProgress(level,0,0,xp,true);
        long start=TOTAL[level-1],end=TOTAL[level];
        return new TrainerXpProgress(level,Math.max(0,Math.min(end-start,xp-start)),end-start,xp,false);
    }
    float fraction(){return max?1f:required>0?(float)((double)current/required):0f;}
}
