package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads an accounts file: a header row naming {@code username} and {@code password} columns (any
 * order, other columns ignored), then one account per row. An optional {@code trainerName} column
 * gives the in-game name to use when a new account is set up; it may be empty. Fields may be quoted ("" is a quote);
 * spaces around unquoted fields, blank rows and a leading byte-order mark are ignored.
 * Pure: no Android classes, so it is tested on its own.
 */
final class PtcCsv {
    private PtcCsv() {}
    static final int MAX_BYTES = 256 * 1024, MAX_ROWS = 500, MAX_FIELD = 256;

    static final class Result {
        /** {username, password, trainerName or ""} in file order, without repeats of a username. */
        final List<String[]> accounts = new ArrayList<>();
        /** Rows left out: a missing field, an over-long field or a repeated username. */
        int skipped;
        /** Trainer names the game would not accept (3-15 letters and digits); those rows get a generated one. */
        int badNames;
        /** Why nothing could be read, or null. Short; shown to the user. */
        String error;
    }

    static Result parse(String text) {
        Result out = new Result();
        if (text == null) { out.error = "Empty file"; return out; }
        if (text.startsWith("﻿")) text = text.substring(1);
        List<List<String>> rows = rows(text);
        int head = 0;
        while (head < rows.size() && blank(rows.get(head))) head++;
        if (head == rows.size()) { out.error = "Empty file"; return out; }
        int user = -1, pass = -1, trainer = -1;
        List<String> header = rows.get(head);
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i).trim().toLowerCase(java.util.Locale.ROOT);
            if (name.equals("username") && user < 0) user = i;
            else if (name.equals("password") && pass < 0) pass = i;
            else if (name.equals("trainername") && trainer < 0) trainer = i;
        }
        if (user < 0 || pass < 0) { out.error = "Header must be username,password"; return out; }
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int r = head + 1; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            if (blank(row)) continue;
            if (out.accounts.size() >= MAX_ROWS) { out.skipped++; continue; }
            String u = user < row.size() ? row.get(user).trim() : "", p = pass < row.size() ? row.get(pass) : "";
            if (u.isEmpty() || p.isEmpty() || u.length() > MAX_FIELD || p.length() > MAX_FIELD
                || !seen.add(u.toLowerCase(java.util.Locale.ROOT))) { out.skipped++; continue; }
            String t = trainer >= 0 && trainer < row.size() ? row.get(trainer).trim() : "";
            if (!t.isEmpty() && !validTrainer(t)) { out.badNames++; t = ""; }
            out.accounts.add(new String[]{u, p, t});
        }
        if (out.accounts.isEmpty()) out.error = "No accounts found";
        return out;
    }

    /** The game's rule for a trainer name: 3 to 15 letters and digits. */
    static boolean validTrainer(String name) {
        if (name == null || name.length() < 3 || name.length() > 15) return false;
        for (int i = 0; i < name.length(); i++) { char c = name.charAt(i); if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z')) return false; }
        return true;
    }

    private static boolean blank(List<String> row) {
        for (String field : row) if (!field.trim().isEmpty()) return false;
        return true;
    }

    /** Splits into rows of fields. Unquoted fields are trimmed; quoted ones are kept as written. */
    private static List<List<String>> rows(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false, wasQuoted = false;
        for (int i = 0; i <= text.length(); i++) {
            char c = i < text.length() ? text.charAt(i) : '\n';
            if (quoted) {
                if (i == text.length()) quoted = false;  // unclosed quote: take what is there
                else if (c == '"') { if (i + 1 < text.length() && text.charAt(i + 1) == '"') { field.append('"'); i++; } else quoted = false; continue; }
                else { field.append(c); continue; }
            }
            if (c == '"' && field.toString().trim().isEmpty() && !wasQuoted) { field.setLength(0); quoted = wasQuoted = true; }
            else if (c == ',' || c == '\n' || c == '\r') {
                row.add(wasQuoted ? field.toString() : field.toString().trim());
                field.setLength(0); wasQuoted = false;
                if (c != ',') { if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++; rows.add(row); row = new ArrayList<>(); }
            } else if (!wasQuoted) field.append(c);
        }
        return rows;
    }
}
