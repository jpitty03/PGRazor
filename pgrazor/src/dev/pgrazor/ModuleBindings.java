package dev.pgrazor;

/** The public build is usable without any private sources. */
final class ModuleBindings {
    static FeedModule feeds() { return null; }
    static PvpModule.Factory pvp() { return null; }
}
