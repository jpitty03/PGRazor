package dev.pgrazor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The "3/10 raids" part of a task's status line, split from the words. Pure Java. */
final class TaskProgress {
    /** Group 1: "Battle 2 of 5" names the one that runs now, so only 1 is done. */
    private static final Pattern COUNT = Pattern.compile("(\\b(?:Battle|Raid|Buddy|Step|Account|Stop) )?(\\d+)\\s*(?:/|of)\\s*(\\d+)");
    /** The status without its count, and the count as "3 / 10" (empty when there is none). */
    final String text, count;
    /** Done part, 0..1, or -1 when the task has no end. */
    final float fraction;

    private TaskProgress(String text, String count, float fraction) { this.text = text; this.count = count; this.fraction = fraction; }

    static TaskProgress of(String status) {
        String s = status == null ? "" : status.trim();
        Matcher m = COUNT.matcher(s);
        int done = 0, total = 0, start = -1, end = -1; boolean now = false;
        while (m.find()) {
            try { done = Integer.parseInt(m.group(2)); total = Integer.parseInt(m.group(3)); now = m.group(1) != null; start = m.start(2); end = m.end(); }
            catch (NumberFormatException tooBig) { start = -1; }
        }
        if (start < 0 || total <= 0 || done > total) return new TaskProgress(s, "", -1);
        // Drop the whole " · 3/10 raids" part from the words when it stands alone at the end.
        int dot = s.lastIndexOf(" · ", start);
        String rest = s;
        if (dot >= 0 && s.indexOf(" · ", end) < 0 && dot + 3 == start) rest = s.substring(0, dot);
        return new TaskProgress(rest, done + " / " + total, Math.max(0, now ? done - 1 : done) / (float) total);
    }
}
