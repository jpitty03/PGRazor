package dev.pgrazor.root;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

/** Persisted Quick Settings tile snapshot so opening the shade avoids repeated root probes. */
final class RootTileCache {
    private static final String PREFS = "pgrazor_tile_cache";
    private static final String KEY_HAS_CACHE = "hasCache";
    private static final String KEY_ROOTED = "rooted";
    private static final String KEY_INSTALLED = "installed";
    private static final String KEY_CAN_TOGGLE = "canToggle";
    private static final String KEY_INJECTION_OFF = "injectionOff";
    private static final String KEY_BOOT_COUNT = "bootCount";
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

    static void save(Context context, RootStatus status) {
        if (context == null || status == null) return;
        int boot = currentBootCount(context);
        if (boot <= 0) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit()
            .putBoolean(KEY_HAS_CACHE, true)
            .putBoolean(KEY_ROOTED, status.rooted)
            .putBoolean(KEY_INSTALLED, status.moduleInstalled())
            .putBoolean(KEY_CAN_TOGGLE, status.canToggle())
            .putBoolean(KEY_INJECTION_OFF, status.injectionOff)
            .putInt(KEY_BOOT_COUNT, boot)
            .putLong(KEY_SAVED_AT, System.currentTimeMillis())
            .apply();
    }

    static Snapshot load(Context context) {
        if (context == null) return new Snapshot(false, false, false, false, false);
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean hasCache = prefs.getBoolean(KEY_HAS_CACHE, false);
        int savedBoot = prefs.getInt(KEY_BOOT_COUNT, -1);
        long savedAt = prefs.getLong(KEY_SAVED_AT, -1L);
        boolean valid = RootModuleState.tileCacheValid(
            hasCache, savedBoot, currentBootCount(context), savedAt, System.currentTimeMillis());
        if (!valid) return new Snapshot(false, false, false, false, false);
        return new Snapshot(
            true,
            prefs.getBoolean(KEY_ROOTED, false),
            prefs.getBoolean(KEY_INSTALLED, false),
            prefs.getBoolean(KEY_CAN_TOGGLE, false),
            prefs.getBoolean(KEY_INJECTION_OFF, false));
    }

    private static int currentBootCount(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (RuntimeException ignored) {
            return -1;
        }
    }
}
