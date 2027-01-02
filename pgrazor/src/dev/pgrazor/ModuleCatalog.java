package dev.pgrazor;

import java.util.EnumMap;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONArray;
import org.json.JSONObject;

/** A bounded, non-executable list of compatible, locally compiled modules. */
final class ModuleCatalog {
    static final int API = 1;
    enum Id { FEEDS, PVP }
    final EnumMap<Id, String> versions = new EnumMap<>(Id.class);

    PvpDownload pvp;

    static final class PvpDownload {
        final String version, sha256;

        PvpDownload(String version, String sha256) {
            this.version = version;
            this.sha256 = sha256;
        }

        boolean matches(PvpDownload other) {
            return other != null && version.equals(other.version) && sha256.equals(other.sha256);
        }

        JSONObject verify(String data) throws Exception {
            byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 8192) throw new IllegalArgumentException();
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            for (int i = 0; i < digest.length; i++)
                if ((digest[i] & 255) != Integer.parseInt(sha256.substring(i * 2, i * 2 + 2), 16))
                    throw new IllegalArgumentException();
            JSONObject rules = new JSONObject(data);
            if (!"pvp".equals(rules.get("id")) || !version.equals(rules.get("version"))
                    || !Integer.valueOf(API).equals(rules.get("api"))) throw new IllegalArgumentException();
            return rules;
        }
    }

    /** UI-thread access grant. Never reuse an outstanding response after a change of identity. */
    static final class Session<T> {
        static final long LIFETIME_MS = 60 * 60_000L;
        private int generation;
        private boolean loading;
        private long expiresAt;
        private ModuleCatalog catalog;
        private boolean downloading;
        private T installed;

        PvpDownload offer() { return loaded() ? catalog.pvp : null; }
        T installed() { return installed; }
        boolean downloading() { return downloading; }

        int beginDownload() {
            if (loading || downloading || installed != null || offer() == null)
                throw new IllegalStateException("No download available");
            downloading = true;
            return ++generation;
        }

        boolean finishDownload(int ticket, T module, long elapsed) {
            if (!downloading || ticket != generation) return false;
            downloading = false;
            if (expired(elapsed)) return false;
            installed = module;
            return true;
        }

        void removePvp() {
            if (downloading) generation++;
            downloading = false;
            installed = null;
        }

        int generation() { return generation; }
        boolean loading() { return loading; }
        boolean loaded() { return catalog != null; }
        boolean expired(long elapsed) { return loaded() && elapsed >= expiresAt; }
        String version(Id id) { return loaded() ? catalog.versions.get(id) : null; }

        int begin() {
            if (loading || downloading) throw new IllegalStateException("Already loading modules");
            loading = true;
            return ++generation;
        }

        boolean finish(int ticket, ModuleCatalog result, long elapsed) {
            if (!loading || ticket != generation) return false;
            loading = false;
            if (result != null) {
                if (offer() == null || !offer().matches(result.pvp)) removePvp();
                catalog = result;
                expiresAt = elapsed + LIFETIME_MS;
            }
            return true;
        }

        void clear() {
            generation++;
            loading = downloading = false;
            installed = null;
            catalog = null;
        }
    }

    static ModuleCatalog parse(String json, String appVersion) throws Exception {
        if (json.length() > 8192) throw new IllegalArgumentException();
        JSONObject root = new JSONObject(json);
        if (root.getInt("api") != API) throw new IllegalArgumentException();
        JSONArray items = root.getJSONArray("modules");
        if (items.length() > 16) throw new IllegalArgumentException();
        ModuleCatalog result = new ModuleCatalog();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            if (item.getInt("api") != API || older(appVersion, item.getString("min_app"))) continue;
            String key = item.getString("id");
            Id id = "feeds".equals(key) ? Id.FEEDS : "pvp".equals(key) ? Id.PVP : null;
            if (id == null) continue;
            String version = item.getString("version");
            if (!version.matches("[0-9]{1,6}(\\.[0-9]{1,6}){2}") || result.versions.put(id, version) != null)
                throw new IllegalArgumentException();
            // Servers predating data packs only publish a listing.
            if (id == Id.PVP && item.opt("sha256") instanceof String) {
                String digest = item.getString("sha256");
                if (digest.matches("[0-9a-f]{64}")) result.pvp = new PvpDownload(version, digest);
            }
        }
        return result;
    }

    private static boolean older(String app, String minimum) {
        String[] a = app.replaceFirst("^v", "").split("-", 2)[0].split("\\.");
        if (a.length != 3 || !minimum.matches("[0-9]{1,6}(\\.[0-9]{1,6}){2}")) return true;
        String[] b = minimum.split("\\.");
        for (int i = 0; i < 3; i++) {
            int c = Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]));
            if (c != 0) return c < 0;
        }
        return false;
    }
}
