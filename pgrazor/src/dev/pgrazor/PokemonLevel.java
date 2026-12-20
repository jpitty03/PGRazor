package dev.pgrazor;

/** Whole-level CP multipliers from Game Master PLAYER_LEVEL_SETTINGS.
 *  Half levels use the quadratic mean of adjacent multipliers.
 */
final class PokemonLevel {
    private static final double[] CPM={
        0.094, 0.16639787, 0.21573247, 0.25572005, 0.29024988,
        0.3210876, 0.34921268, 0.3752356, 0.39956728, 0.4225,
        0.44310755, 0.4627984, 0.48168495, 0.49985844, 0.51739395,
        0.5343543, 0.5507927, 0.5667545, 0.5822789, 0.5974,
        0.6121573, 0.6265671, 0.64065295, 0.65443563, 0.667934,
        0.6811649, 0.69414365, 0.7068842, 0.7193991, 0.7317,
        0.7377695, 0.74378943, 0.74976104, 0.7556855, 0.76156384,
        0.76739717, 0.7731865, 0.77893275, 0.784637, 0.7903,
        0.7953, 0.8003, 0.8053, 0.8103, 0.8153,
        0.8203, 0.8253, 0.8303, 0.8353, 0.8403,
    };
    static Double fromMultiplier(double m){
        if(!Double.isFinite(m)||m<=0)return null;
        for(int i=0;i<CPM.length;i++){
            if(Math.abs(CPM[i]-m)<0.00002)return (double)(i+1);
            if(i+1<CPM.length&&Math.abs(Math.sqrt((CPM[i]*CPM[i]+CPM[i+1]*CPM[i+1])/2)-m)<0.00002)
                return i+1.5;
        }
        return null;
    }
}
