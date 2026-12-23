package dev.pgrazor;

/**
 * Whether one Pad's overlay layer is shown. A Pad lives only while its activity is in front: leaving the game
 * or locking the screen closes it and coming back builds another. "Hide overlay" has to outlast that, so it is
 * read from {@link Control} and never copied here; only the mini window belongs to this Pad.
 */
final class OverlayLayerState {
    private boolean pip;
    boolean hidden(){return Control.overlaysHidden();}
    boolean pip(){return pip;}
    void setPip(boolean small){pip=small;}
    boolean shown(){return !pip&&!hidden();}
}
