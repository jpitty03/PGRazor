package dev.pgrazor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Imported Pokémon Trainer Club logins, one per account profile: the username and password PGRazor
 * types into the PTC sign-in page for that profile. All of them live in one blob in the encrypted
 * session vault ({@link AccountSessionVault#PTC_ID}); nothing here is ever logged or exported.
 * Reads and writes touch the vault, so call them off the main thread ({@link #cached} excepted).
 */
final class PtcLogins {
    private PtcLogins() {}
    // Version 2 adds the trainer name wanted for a new account ("" for none).
    private static final int VERSION = 2, MAX = 500, MAX_TEXT = 256;
    private static final Object LOCK = new Object();
    private static Map<String, String[]> cache;  // profile id -> {username, password, trainer name or ""}

    private static Map<String, String[]> decode(byte[] plain) throws IOException {
        Map<String, String[]> map = new LinkedHashMap<>();
        if (plain != null) try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(plain))) {
            int version = in.readInt();
            if (version == 1 || version == VERSION) {
                int count = in.readInt();
                for (int i = 0; i < count && i < MAX; i++) { String id = in.readUTF(); map.put(id, new String[]{in.readUTF(), in.readUTF(), version >= 2 ? in.readUTF() : ""}); }
            }
        }
        return map;
    }
    /** Whether a vault blob (already read by a caller holding the vault lock) has a login for the profile. */
    static boolean holds(byte[] plain, String profileId) {
        try { return decode(plain).containsKey(profileId); } catch (Exception damaged) { return false; }
    }
    private static Map<String, String[]> load() throws IOException {
        synchronized (LOCK) {
            if (cache != null) return cache;
            return cache = decode(AccountSessions.readPtc());
        }
    }
    private static void store(Map<String, String[]> map) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(buffer)) {
            out.writeInt(VERSION); out.writeInt(map.size());
            for (Map.Entry<String, String[]> e : map.entrySet()) { out.writeUTF(e.getKey()); out.writeUTF(e.getValue()[0]); out.writeUTF(e.getValue()[1]); out.writeUTF(e.getValue()[2]); }
        }
        AccountSessions.savePtc(buffer.toByteArray());
    }

    /** {username, password, trainer name or ""} saved for the profile, or null. */
    static String[] get(String profileId) {
        try { synchronized (LOCK) { String[] found = load().get(profileId); return found == null ? null : found.clone(); } }
        catch (Exception unreadable) { return null; }
    }
    /** As {@link #get}, but only from memory: null until something has loaded the vault. Safe on the main thread. */
    static String[] cached(String profileId) {
        synchronized (LOCK) { String[] found = cache == null ? null : cache.get(profileId); return found == null ? null : found.clone(); }
    }
    /** Loads the vault into memory so {@link #cached} answers. */
    static void warm() { try { load(); } catch (Exception ignored) {} }
    /** Loads the vault and drops logins whose profile no longer exists (a delete that was cut short). */
    static void prune(java.util.Set<String> profileIds) {
        try { synchronized (LOCK) {
            Map<String, String[]> map = new LinkedHashMap<>(load());
            if (map.keySet().retainAll(profileIds)) { store(map); cache = map; }
        } } catch (Exception ignored) {}
    }
    static boolean valid(String username, String password) {
        return username != null && password != null && !username.isEmpty() && !password.isEmpty()
            && username.length() <= MAX_TEXT && password.length() <= MAX_TEXT;
    }
    static String username(String profileId) {
        synchronized (LOCK) {
            String[] entry = cache == null ? null : cache.get(profileId);
            return entry == null ? null : entry[0];
        }
    }

    static void updatePassword(String profileId, String username, String password) throws IOException {
        synchronized (LOCK) {
            String[] existing = load().get(profileId);
            if (existing == null || !existing[0].equals(username)) throw new IOException("Saved login changed");
            put(profileId, username, password, existing[2]);
        }
    }
    static void put(String profileId, String username, String password, String trainer) throws IOException {
        if (!valid(username, password)) throw new IOException("Invalid PTC login");
        synchronized (LOCK) {
            Map<String, String[]> map = new LinkedHashMap<>(load());
            if (map.size() >= MAX && !map.containsKey(profileId)) throw new IOException("Too many PTC logins");
            map.put(profileId, new String[]{username, password, trainer == null ? "" : trainer}); store(map); cache = map;
        }
    }
    static void remove(String profileId) {
        try { synchronized (LOCK) {
            Map<String, String[]> map = new LinkedHashMap<>(load());
            if (map.remove(profileId) != null) { store(map); cache = map; }
        } } catch (Exception ignored) {}
    }
    /** The profile already holding this username (case ignored), or null. */
    static String profileFor(String username) {
        try { synchronized (LOCK) {
            for (Map.Entry<String, String[]> e : load().entrySet()) if (e.getValue()[0].equalsIgnoreCase(username)) return e.getKey();
        } } catch (Exception ignored) {}
        return null;
    }
}
