package dev.pgrazor;

/** Shared labels for the Settings shortcut, account page and module catalog. */
enum DiscordState {
    SIGNED_OUT("Sign in with Discord"),
    WAITING("Signing in…"),
    RETRY("Retry Discord sign-in"),
    SIGNED_IN("Sign out of Discord", "Discord · Signed in");

    final String action, shortcut;

    DiscordState(String action) { this(action, action); }
    DiscordState(String action, String shortcut) {
        this.action = action;
        this.shortcut = shortcut;
    }

    static DiscordState from(boolean signedIn, boolean linking, String note) {
        if (signedIn) return SIGNED_IN;
        if (linking) return WAITING;
        return note.isEmpty() ? SIGNED_OUT : RETRY;
    }

    // Accounts and the signed-out Modules page already offer the action in their content.
    boolean showShortcut(boolean accounts, boolean modules) {
        return !accounts && (!modules || this == SIGNED_IN);
    }
}
