package dev.pgrazor;

public final class PtcCsvTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    public static void main(String[] args) {
        PtcCsv.Result r = PtcCsv.parse("  username,password\n alice , pa ss \r\nBob,\"p,\"\"q\"\" \"\n\nalice,other\n,missing\nnopass,\n");
        check(r.error == null, "error " + r.error);
        check(r.accounts.size() == 2 && r.skipped == 3, "counts " + r.accounts.size() + " " + r.skipped);
        check(r.accounts.get(0)[0].equals("alice") && r.accounts.get(0)[1].equals("pa ss"), "trim");
        check(r.accounts.get(1)[0].equals("Bob") && r.accounts.get(1)[1].equals("p,\"q\" "), "quoted");
        r = PtcCsv.parse("﻿Password,note,Username\nsecret,x,carol");
        check(r.error == null && r.accounts.size() == 1 && r.accounts.get(0)[0].equals("carol") && r.accounts.get(0)[1].equals("secret"), "column order");
        r = PtcCsv.parse("username,password,trainerName\na,p,Ash123\nb,p,\nc,p,no spaces\nd,p,ab\ne,p");
        check(r.accounts.size() == 5 && r.badNames == 2, "trainer names " + r.badNames);
        check(r.accounts.get(0)[2].equals("Ash123") && r.accounts.get(1)[2].isEmpty() && r.accounts.get(2)[2].isEmpty() && r.accounts.get(4)[2].isEmpty(), "trainer column");
        check(PtcCsv.parse("username,password\na,b").accounts.get(0)[2].isEmpty(), "no trainer column");
        check(PtcCsv.parse("user,pass\na,b").error != null, "bad header");
        check(PtcCsv.parse("").error != null && PtcCsv.parse(null).error != null, "empty");
        check(PtcCsv.parse("username,password\n").error != null, "no rows");
        StringBuilder many = new StringBuilder("username,password\n");
        for (int i = 0; i < PtcCsv.MAX_ROWS + 5; i++) many.append('u').append(i).append(",p\n");
        r = PtcCsv.parse(many.toString());
        check(r.accounts.size() == PtcCsv.MAX_ROWS && r.skipped == 5, "row cap");
        System.out.println("PtcCsvTest ok");
    }
}
