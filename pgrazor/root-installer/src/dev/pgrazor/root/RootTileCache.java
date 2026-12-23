package dev.pgrazor.root;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

/** Persisted Quick Settings tile snapshot so opening the shade avoids repeated root probes. */
final class RootTileCache {
    private static final String PREFS = "pgrazor_tile_cache";
    private static final String KEY_HAS_CACHE = "hasCache";
    private static final String KEY_ROOTED = "rooted";
    private static final String KEY_INSTALLED = "installed";
    private static final String KEY_CAN_TOGGLE = "canToggle";
    private static final String KEY_INJECTION_OFF = "injectionOff";
    private static final String KEY_BOOT_MARKER = "bootMarker";
    private static final String KEY_SAVED_AT = "savedAtMs";

    private RootTileCache() {}

    static final class Snapshot {
        final boolean valid;
        final boolean rooted;
        final boolean installed;
        final boolean canToggle;
        final boolean injectionOff;

        Snapshot(boolean valid, boolean rooted, boolean installed, boolean canToggle, boolean injectionOff) {
            this.valid = valid;
            this.rooted = rooted;
            this.installed = installed;
            this.canToggle = canToggle;
            this.injectionOff = injectionOff;
        }
    }

    static long save(Context context, RootStatus status) {
        if (context == null || status == null) return -1L;
        String boot = currentBootMarker(context);
        if (boot.isEmpty()) return -1L;
        long savedAt = System.currentTimeMillis();
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit()
            .putBoolean(KEY_HAS_CACHE, true)
            .putBoolean(KEY_ROOTED, status.rooted)
            .putBoolean(KEY_INSTALLED, status.moduleInstalled())
            .putBoolean(KEY_CAN_TOGGLE, status.canToggle())
            .putBoolean(KEY_INJECTION_OFF, status.injectionOff)
            .putString(KEY_BOOT_MARKER, boot)
            .putLong(KEY_SAVED_AT, savedAt)
            .apply();
        return savedAt;
    }

    static long savedAt(Context context) {
        if (context == null) return -1L;
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_SAVED_AT, -1L);
    }

    static Snapshot load(Context context) {
        if (context == null) return new Snapshot(false, false, false, false, false);
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean hasCache = prefs.getBoolean(KEY_HAS_CACHE, false);
        String savedBoot = prefs.getString(KEY_BOOT_MARKER, "");
        long savedAt = prefs.getLong(KEY_SAVED_AT, -1L);
        boolean valid = RootModuleState.tileCacheValid(
            hasCache, savedBoot, currentBootMarker(context), savedAt, System.currentTimeMillis());
        if (!valid) return new Snapshot(false, false, false, false, false);
        return new Snapshot(
            true,
            prefs.getBoolean(KEY_ROOTED, false),
            prefs.getBoolean(KEY_INSTALLED, false),
            prefs.getBoolean(KEY_CAN_TOGGLE, false),
            prefs.getBoolean(KEY_INJECTION_OFF, false));
    }

    private static String currentBootMarker(Context context) {
        try {
            int count = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            if (count > 0) return "bc:" + count;
        } catch (RuntimeException ignored) {}
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/sys/kernel/random/boot_id"))) {
            String line = reader.readLine();
            if (line != null && !line.trim().isEmpty()) return "id:" + line.trim();
        } catch (IOException | RuntimeException ignored) {}
        return "";
    }
}
