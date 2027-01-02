package dev.pgrazor;

/** A tap must still mean what the pinned action said when the player pressed it. */
enum SniperAction {
    START, STOP, SIGN_IN, WAIT;

    static SniperAction forState(boolean runningOrPending, DiscordState discord) {
        if (runningOrPending) return STOP;
        if (discord == DiscordState.WAITING) return WAIT;
        return discord == DiscordState.SIGNED_IN ? START : SIGN_IN;
    }

    boolean accepts(boolean runningOrPending, DiscordState discord) {
        return this != WAIT && this == forState(runningOrPending, discord);
    }
}
