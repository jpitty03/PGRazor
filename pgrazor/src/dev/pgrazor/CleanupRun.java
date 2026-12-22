package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/** Puts the clean-up tag on Pokémon, or takes it off, a few at a time. An unknown result ends the run. No Android calls. */
final class CleanupRun {
    /** The native side waits for the tag, the request and the storage, up to 20 s each. */
    static final long ANSWER_MS = 75000, PAUSE_MS = 2500;
    static final int AT_ONCE = 40;  // rename_policy.h kMaxRanks

    interface Listener { void sending(List<String> ids); void done(List<String> ids); }
    enum State { RUNNING, STOPPING, STOPPED, DONE, ERROR }

    final long token;
    final boolean add;
    private final List<String> ids;
    private final Listener listener;
    private State state = State.RUNNING;
    private String message = "";
    private int part, done, skipped;
    private boolean waiting;
    private long sentAt, nextAt;

    CleanupRun(long token, List<String> ids, boolean add, Listener listener) {
        this.token = token; this.ids = new ArrayList<>(ids); this.add = add; this.listener = listener;
        if (ids.isEmpty()) state = State.DONE;
    }
    boolean active() { return state == State.RUNNING || state == State.STOPPING; }
    State state() { return state; }
    private List<String> now() { return ids.subList(part * AT_ONCE, Math.min(ids.size(), (part + 1) * AT_ONCE)); }

    /** "T|token|number|id,id,...|tag name in hex|1 to add, 0 to remove"; "" when there is nothing to send. */
    String command(long now, String tag) {
        if (!active()) return "";
        if (!waiting) {
            if (now < nextAt) return "";
            listener.sending(now());
            waiting = true; sentAt = now;
        } else if (now - sentAt >= ANSWER_MS) {
            end(State.ERROR, "The game did not answer. Look at the tag in storage before you start again.");
            return "";
        }
        return "T|" + token + "|" + part + "|" + String.join(",", now()) + "|" + RenamePlan.hex(tag) + "|" + (add ? 1 : 0);
    }
    /** changed: how many Pokémon got or lost the tag; the others were gone or had it already. */
    void answer(long eventToken, int number, String result, int changed, String why, long now) {
        if (!active() || !waiting || eventToken != token || number != part) return;
        waiting = false;
        if (!"done".equals(result)) { end(State.ERROR, why); return; }
        int sent = now().size();
        done += changed; skipped += Math.max(0, sent - changed); listener.done(now()); part++;
        if (part * AT_ONCE >= ids.size()) end(State.DONE, "");
        else if (state == State.STOPPING) end(State.STOPPED, "");
        else nextAt = now + PAUSE_MS;
    }
    /** A request that is already sent still finishes, so its result is known. */
    void stop() {
        if (state != State.RUNNING) return;
        if (waiting) state = State.STOPPING; else end(State.STOPPED, "");
    }
    private void end(State s, String why) { state = s; message = why == null ? "" : why; waiting = false; }

    String summary() {
        String count = done + " of " + ids.size() + (add ? " tagged" : " untagged") + (skipped > 0 ? ", " + skipped + " skipped" : "") + ".";
        switch (state) {
            case RUNNING: return (add ? "Tagging: " : "Removing the tag: ") + count;
            case STOPPING: return "Stopping: " + count;
            case STOPPED: return "Stopped: " + count;
            case DONE: return "Done: " + count;
            default: return "Stopped: " + count + " " + message;
        }
    }
}
