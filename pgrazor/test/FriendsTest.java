package dev.pgrazor;

import java.util.Arrays;
import java.util.List;

public final class FriendsTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    static String[] cmd() { String c = Friends.config(); return c == null ? null : c.split("\\|", -1); }
    static void answer(String[] c, String phase, String result, String code) {
        Friends.publish("{\"kind\":\"friends\",\"token\":\"" + c[1] + "\",\"phase\":\"" + phase + "\",\"op\":" + c[3]
            + ",\"code\":\"" + code + "\",\"result\":\"" + result + "\",\"message\":\"m\",\"accepted\":0}");
    }
    static void later(long ms) { android.os.SystemClock.now += ms; }
    static <T extends Throwable> void refuses(Runnable r, Class<T> type, String what) {
        try { r.run(); } catch (Throwable t) { check(type.isInstance(t), what + ": " + t); return; }
        throw new AssertionError(what + ": not refused");
    }

    public static void main(String[] args) {
        // Codes are found in any text, with or without spaces or dashes; 11- and 14-digit runs are not codes.
        List<String> codes = Friends.codesIn("1234 5678 9012, 1234-5678-9012\n111122223333 x 12345678901234 y 99998888777 z 0000 1111 2222");
        check(codes.equals(Arrays.asList("123456789012", "111122223333", "000011112222")), "codes " + codes);
        check(Friends.codesIn(null).isEmpty() && Friends.codesIn("no codes here").isEmpty(), "no codes");

        // Idle with nothing switched on: no command.
        check(Friends.config() == null, "idle");
        refuses(() -> Friends.startCodes("nothing"), IllegalArgumentException.class, "empty paste");

        // A pasted list: one request at a time, a pause between them, skips counted, done at the end.
        check(Friends.startCodes("111122223333 444455556666") == 2, "two queued");
        String[] c = cmd();
        check(c != null && c[0].equals("F1") && c[2].equals("1") && c[3].equals("2") && c[4].equals("111122223333"), "first add");
        check(Arrays.equals(c, cmd()), "same command until answered");
        answer(c, "done", "Success", "111122223333");
        check(cmd() == null, "pause after a request");
        later(7001);
        c = cmd();
        check(c != null && c[4].equals("444455556666"), "second add");
        answer(c, "done", "AlreadyFriends", "444455556666");
        later(7001);
        check(cmd() == null && !Friends.running(), "run done");
        check(Friends.status().contains("Sent 1") && Friends.status().contains("Skipped 1"), Friends.status());

        // Stop while a request is out: the command turns enabled=0 until native answers.
        Friends.startCodes("111122223333 444455556666");
        c = cmd();
        Friends.stop();
        String[] stopping = cmd();
        check(stopping != null && stopping[1].equals(c[1]) && stopping[2].equals("0") && Friends.stopPending(), "stop pending");
        answer(stopping, "stopped", "Stopped", "111122223333");
        check(!Friends.running() && cmd() == null, "stopped");

        // The sender's own limit ends the run.
        Friends.startCodes("111122223333 444455556666");
        c = cmd();
        answer(c, "done", "ErrorSenderLimitReached", "111122223333");
        later(7001);
        check(!Friends.running() && cmd() == null && Friends.status().contains("Stopped"), "limit stops: " + Friends.status());

        // Three native errors in a row stop the run.
        Friends.startCodes("111122223333 222233334444 333344445555 444455556666");
        for (int i = 0; i < 3; i++) { c = cmd(); check(c != null, "error " + i); answer(c, "error", "Error", c[4]); later(7001); }
        check(!Friends.running(), "errors stop");

        // No answer within 90 s counts as not sent.
        Friends.startCodes("111122223333 444455556666");
        c = cmd();
        later(90_001);
        String[] next = cmd();
        check(next == null || !next[1].equals(c[1]), "lost command dropped");
        Friends.stop(); cmd();
        check(!Friends.running(), "stopped after lost");

        // Another automation or a game that is not ready refuses a start.
        GiftBatchSettings.active = true;
        refuses(() -> Friends.startCodes("111122223333"), IllegalStateException.class, "other automation");
        GiftBatchSettings.active = false;
        Control.ready = false;
        refuses(() -> Friends.startCodes("111122223333"), IllegalStateException.class, "not ready");
        Control.ready = true;

        // The pool needs the Discord sign-in and your own code shared.
        refuses(Friends::startPool, IllegalStateException.class, "pool without sign-in");
        refuses(() -> Friends.setShare(true), IllegalStateException.class, "share without sign-in");
        SniperAccess.signed = true;
        refuses(Friends::startPool, IllegalStateException.class, "pool without sharing");
        Friends.setShare(true);
        c = cmd();
        check(c != null && c[3].equals("1") && c[4].isEmpty(), "reads own code when sharing is turned on");
        answer(c, "done", "Success", "999988887777");
        check(FriendPool.sharedCodes.contains("999988887777") && Friends.codeShared(), "own code shared");
        check(Control.app.saved.get("shared").equals("999988887777") && Boolean.TRUE.equals(Control.app.saved.get("share")), "saved");

        // A pool batch never includes your own code; a full friend list is reported, the rest go on.
        FriendPool.batchCodes = Arrays.asList("123412341234", "999988887777", "567856785678");
        Friends.startPool();
        check(FriendPool.batches == 1 && FriendPool.lastExclude.contains("999988887777"), "own code excluded");
        c = cmd();
        check(c != null && c[4].equals("123412341234"), "pool add");
        answer(c, "done", "ErrorReceiverLimitReached", "123412341234");
        check(FriendPool.full.contains("123412341234") && Friends.running(), "full reported, run goes on");
        later(7001);
        c = cmd();
        check(c != null && c[4].equals("567856785678"), "skips own code");
        answer(c, "done", "Success", "567856785678");
        later(7001);
        check(cmd() == null && !Friends.running(), "pool batch done");

        // The server does not see a shared code: share again once, then take the batch.
        FriendPool.batchError = FriendPool.SHARE_FIRST;
        FriendPool.batchCodes = Arrays.asList("123412341234");
        Friends.startPool();
        c = cmd();
        check(c != null && c[3].equals("1"), "re-share after share-first");
        answer(c, "done", "Success", "999988887777");
        c = cmd();
        check(c != null && c[3].equals("2") && c[4].equals("123412341234") && FriendPool.batches == 3, "batch after re-share");
        answer(c, "done", "Success", "123412341234");
        later(7001); cmd();

        // Another game account: its own code is read and shared too; the first one stays in the pool.
        Friends.reset();
        check(Friends.shareStatus().startsWith("Sharing when"), "new account not shared yet: " + Friends.shareStatus());
        c = cmd();
        check(c != null && c[3].equals("1"), "reads the new account's code");
        answer(c, "done", "Success", "111100002222");
        check(FriendPool.sharedCodes.contains("111100002222") && FriendPool.sharedCodes.contains("999988887777"), "both shared");
        check(Friends.shareStatus().equals("Shared: 1111 0000 2222 (+1)"), Friends.shareStatus());
        check(cmd() == null, "no re-read once shared");

        // Turning sharing off removes the codes from the pool and closes the pool again.
        Friends.setShare(false);
        check(FriendPool.unshared.contains("999988887777") && FriendPool.unshared.contains("111100002222") && !Friends.codeShared(), "unshared");
        refuses(Friends::startPool, IllegalStateException.class, "pool after unsharing");

        // Accepting requests runs on its own every 5 minutes; a failed check is retried after 1.
        Friends.setAutoAccept(true);
        c = cmd();
        check(c != null && c[3].equals("3") && c[4].equals("50"), "accept command");
        answer(c, "done", "Success", "");
        check(cmd() == null, "accept waits 5 minutes");
        later(4L * 60 * 1000);
        check(cmd() == null, "accept still waiting");
        later(60L * 1000 + 1);
        c = cmd();
        check(c != null && c[3].equals("3"), "accept again");
        answer(c, "error", "ErrorUnknown", "");
        later(60L * 1000 + 1);
        c = cmd();
        check(c != null && c[3].equals("3"), "failed accept retried after 1 minute");
        later(90_000L + 1);
        check(cmd() == null, "unanswered accept dropped");
        later(60L * 1000 + 1);
        c = cmd();
        check(c != null && c[3].equals("3"), "unanswered accept retried after 1 minute");
        Friends.setAutoAccept(false);
        answer(c, "done", "Success", "");

        // Prune: rows from native, the rules, and removing only what was chosen.
        long day = 24L * 3600 * 1000, now = System.currentTimeMillis(), old = now - 90 * day, fresh = now - 5 * day;
        List<Friends.Row> rows = Friends.parseRows("a1,Ash," + old + ",FriendshipLevel1,MoreThan30DaysAgo,0,0,1;"
            + "b2,Brock," + old + ",FriendshipLevel4,MoreThan30DaysAgo,0,0,1;"
            + "c3,Misty," + old + ",FriendshipLevel1,MoreThan30DaysAgo,1,0,1;"
            + "d4,Gary," + old + ",FriendshipLevel0,Days8To30Ago,0,1,1;"
            + "e5,Tracey," + fresh + ",FriendshipLevel0,MoreThan30DaysAgo,0,0,1;"
            + "f6,May," + old + ",,,0,0,0;bad");
        check(rows.size() == 6 && rows.get(0).hearts() == 1 && rows.get(0).inactiveDays() == 31 && rows.get(5).hearts() == -1, "rows");
        check(rows.get(0).label().equals("Ash · Good · 30+ days"), rows.get(0).label());
        // 30+ days inactive and below Great: only Ash (Brock is Best, Misty is Lucky, Gary nicknamed, Tracey new, May unknown).
        StringBuilder hit = new StringBuilder();
        for (Friends.Row r : rows) if (Friends.prunable(r, 30, 2, now)) hit.append(r.name);
        check(hit.toString().equals("Ash"), "30+ below Great: " + hit);
        hit.setLength(0);
        for (Friends.Row r : rows) if (Friends.prunable(r, 30, 0, now)) hit.append(r.name);
        check(hit.toString().equals("AshBrockTracey"), "30+ only: " + hit);
        hit.setLength(0);
        for (Friends.Row r : rows) if (Friends.prunable(r, 0, 0, now)) hit.append(r.name);
        check(hit.length() == 0, "no rules, no matches");

        Friends.setPrune(30, 2);
        Friends.startScan();
        c = cmd();
        check(c != null && c[3].equals("4") && c[4].isEmpty(), "scan command");
        String longId = "E:" + "A".repeat(62) + "+/", shortId = "E:" + "B".repeat(43) + "=";
        Friends.publish("{\"kind\":\"friends\",\"token\":\"" + c[1] + "\",\"phase\":\"running\",\"op\":4,\"result\":\"Details\",\"message\":\"3/3\",\"rows\":\""
            + longId + ",Ash," + old + ",FriendshipLevel1,MoreThan30DaysAgo,0,0,1;"
            + shortId + ",Misty," + old + ",FriendshipLevel1,MoreThan30DaysAgo,0,0,1;"
            + "b2,Brock," + old + ",FriendshipLevel4,MoreThan30DaysAgo,0,0,1\"}");
        answer(c, "done", "Success", "");
        check(!Friends.running() && Friends.scanned() && Friends.candidates().size() == 2 && Friends.status().contains("3 friends, 2 to remove"), Friends.status());
        Friends.startRemove(Friends.candidates());
        for (String id : Arrays.asList(longId, shortId)) {
            c = cmd();
            check(c != null && c[3].equals("5") && c[4].equals(id), "remove command for " + id.length() + "-character ID");
            answer(c, "done", "Success", id);
            later(4001);
        }
        check(cmd() == null && !Friends.running() && Friends.status().contains("2 removed") && Friends.candidates().isEmpty(), Friends.status());
        refuses(() -> Friends.startRemove(java.util.Collections.emptyList()), IllegalArgumentException.class, "empty removal");
        System.out.println("PASS Friends: code parsing, pacing, skips, stop, limits, errors, lost commands, pool gating, own-code exclusion, full lists, re-share, unshare, accept, prune rules, scan and removal");
    }
}
