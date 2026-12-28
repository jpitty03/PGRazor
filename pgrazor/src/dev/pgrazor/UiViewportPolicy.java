package dev.pgrazor;

/** Pure layout policy, also exercised on the host JVM without Android stubs. */
final class UiViewportPolicy {
    private UiViewportPolicy() {}

    /** Only undo a height that we imposed. Explicit window sizes belong to the caller. */
    static final class DialogHeight {
        private static final int WRAP_CONTENT = -2;
        private int applied;

        int resolve(int requested, int measured, int available) {
            if (available <= 0) return requested;
            if (applied > 0 && requested == applied) {
                if (available <= applied) return applied = available;
                // Remeasure the content at its natural height before applying a larger limit.
                applied = 0;
                return WRAP_CONTENT;
            }
            applied = 0;
            if (requested == WRAP_CONTENT && measured > available) return applied = available;
            return requested;
        }
    }
    static float fraction(float value){
        return Float.isFinite(value)?Math.max(0f,Math.min(1f,value)):0f;
    }
    static float positionFraction(float position,int start,int end,int extent,float previous){
        int track=end-start-Math.max(0,extent);
        return track>0?fraction((position-start)/track):fraction(previous);
    }
    static float restore(float saved,int start,int end,int extent){
        return start+fraction(saved)*Math.max(0,end-start-Math.max(0,extent));
    }
    static float clamp(float value,int start,int end,int extent){
        if(!Float.isFinite(value))return start;
        return Math.max(start,Math.min(Math.max(start,end-Math.max(0,extent)),value));
    }
    /** Preserve the fraction of the usable track when size or safe insets change. */
    static float resizePosition(float position,int oldStart,int oldEnd,int oldExtent,
                                int start,int end,int extent){
        return restore(positionFraction(position,oldStart,oldEnd,oldExtent,0),start,end,extent);
    }
    static float fit(float requested,int width,int height,int availableWidth,int availableHeight){
        float scale=requested;
        if(width>0)scale=Math.min(scale,(float)Math.max(1,availableWidth)/width);
        if(height>0)scale=Math.min(scale,(float)Math.max(1,availableHeight)/height);
        return Math.max(0.01f,scale);
    }
    static int menuExtent(int desired,int available,float scale){
        return Math.max(1,Math.min(desired,(int)Math.floor(Math.max(1,available)/Math.max(.01f,scale))));
    }
}
