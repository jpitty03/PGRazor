package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/**
 * Sends a list of renames one at a time: the next one goes out only after the game confirmed the last one
 * and a short pause. An unknown result ends the run. No Android calls; the caller gives the time.
 */
final class RenameRun {
    interface Listener { void renamed(RenamePlan.Item item); }
    /** Longer than the native wait for the game's answer. */
    static final long ANSWER_MS = 40000;
    static final long PAUSE_MS = 1500, PAUSE_EXTRA_MS = 1200;

    enum State { RUNNING, STOPPING, STOPPED, DONE, ERROR }

    final long token;
    final List<RenamePlan.Item> items;
    private final Listener listener;
    private State state = State.RUNNING;
    private String message = "";
    private int index, done, skipped;
    private boolean waiting;
    private long sentAt, nextAt;

    RenameRun(long token, List<RenamePlan.Item> items, Listener listener) {
        this.token = token; this.items = new ArrayList<>(items); this.listener = listener;
        if (items.isEmpty()) state = State.DONE;
    }

    State state() { return state; }
    boolean active() { return state == State.RUNNING || state == State.STOPPING; }
    String message() { return message; }
    int done() { return done; }
    int skipped() { return skipped; }
    /** After an error: the rename that was sent last. The game may have done it. */
    RenamePlan.Item unsure() { return state == State.ERROR && index < items.size() ? items.get(index) : null; }

    /** The command for the native side: "N|token|number|id|old name|new name", names in hex; "" when there is none. */
    String command(long now) {
        if (!active()) return "";
        if (waiting) {
            if (now - sentAt < ANSWER_MS) return text();
            end(State.ERROR, "The game did not answer. Check the last Pokémon before you start again.");
            return "";
        }
        if (now < nextAt) return "";
        waiting = true; sentAt = now;
        return text();
    }
    private String text() {
        RenamePlan.Item i = items.get(index);
        return "N|" + token + "|" + index + "|" + i.id + "|" + RenamePlan.hex(i.from) + "|" + RenamePlan.hex(i.to);
    }

    /** result is "done", "skipped" or "error". An answer to another command is ignored. */
    void answer(long eventToken, int number, String result, String why, long now) {
        if (!active() || !waiting || eventToken != token || number != index) return;
        waiting = false;
        if ("done".equals(result)) { done++; listener.renamed(items.get(index)); }
        else if ("skipped".equals(result)) { skipped++; message = why; }
        else { end(State.ERROR, why); return; }
        index++;
        if (index >= items.size()) end(State.DONE, message);
        else if (state == State.STOPPING) end(State.STOPPED, message);
        // A steady beat looks like a script; the pause changes with the Pokémon.
        else nextAt = now + ("done".equals(result) ? PAUSE_MS + Math.floorMod(items.get(index).id.hashCode(), (int) PAUSE_EXTRA_MS) : 0);
    }

    /** A rename that is already sent still finishes, so its result is known. */
    void stop() {
        if (state != State.RUNNING) return;
        if (waiting) state = State.STOPPING; else end(State.STOPPED, message);
    }
    private void end(State s, String why) { state = s; message = why == null ? "" : why; waiting = false; }

    String summary() {
        String count = done + " of " + items.size() + " renamed" + (skipped > 0 ? ", " + skipped + " skipped" : "") + ".";
        switch (state) {
            case RUNNING: return "Renaming: " + count;
            case STOPPING: return "Stopping: " + count;
            case STOPPED: return "Stopped: " + count;
            case DONE: return "Done: " + count + (message.isEmpty() ? "" : " Last skip: " + message);
            default: return "Stopped: " + count + " " + message;
        }
    }
    /** About how long a run of n takes, in minutes, at least 1. */
    static long minutes(int n) { return Math.max(1, Math.round(n * (PAUSE_MS + PAUSE_EXTRA_MS / 2 + 1000) / 60000.0)); }
}
