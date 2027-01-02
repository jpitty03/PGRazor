package dev.pgrazor;

import android.content.Context;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * PGRazor Root's replacement for the patched APK's DEX rewrites (tools/dex_bridge/BridgeRewriter):
 * the same game methods and the same GameBridgeDispatch calls, installed as ART hooks on the
 * unmodified game instead of rewritten method bodies.
 *
 * <p>Google browser sign-in is not hooked: the official app's own Google sign-in works. Location
 * callers that ART may have compiled with Location getters inlined are deoptimized so the getter
 * hooks (NativeLocationGetters) see them, standing in for the patched build's call-site rewrites.
 *
 * <p>The Saturday (postcard/Coin Bag) hooks are a separate, optional family: they answer Unity's
 * polls directly (see {@link SaturdayBridge}) and must never gate the location/game bridges, so a
 * game update that reshapes SaturdayBleService only loses the virtual Switch, not PGRazor.
 */
final class RootedHooks {
    private RootedHooks() {}
    // A partial installation forwards every call unchanged. No bridge becomes
    // active until the complete supported set has been installed successfully.
    private static volatile boolean active;

    private static final String[][] SPECS = {
        // kind, class, method, parameter types (framework classes only, or J for long)
        {"permission", "com.unity3d.player.UnityPermissions", "hasUserAuthorizedPermission", "android.content.Context", "java.lang.String"},
        {"permissionActivity", "com.unity3d.plugin.UnityAndroidPermissions", "IsPermissionGranted", "android.app.Activity", "java.lang.String"},
        {"status", "com.nianticlabs.platform.niaadvsyncpermissions.internal.InternalPermissionManager", "permissionStatus", "J"},
        {"afterStart", "com.nianticlabs.nia.contextservice.ContextService", "invokeOnStart"},
        {"afterResume", "com.nianticlabs.nia.contextservice.ContextService", "invokeOnResume"},
        {"beforeStop", "com.nianticlabs.nia.contextservice.ContextService", "invokeOnStop"},
        {"beforePause", "com.nianticlabs.nia.contextservice.ContextService", "invokeOnPause"},
        {"dialogCancel", "com.nianticlabs.background.configuration.InitialDialog", "onCreate", "android.os.Bundle"},
        {"dialogCancel", "com.nianticlabs.background.configuration.ManualPermissionDialog", "onCreate", "android.os.Bundle"},
        {"dialogClose", "com.nianticlabs.background.configuration.FinalDialog", "onCreate", "android.os.Bundle"},
        {"renderLoop", "com.unity3d.player.X", "handleMessage", "android.os.Message"},
        {"webAuth", "com.nianticlabs.webauthrunner.WebAuthRunner", "startFlow", "I", "java.lang.String", "java.lang.String", "android.app.Activity"},
    };

    // Optional family (never gates install): the game's SaturdayBleService, answered in-process
    // by SaturdayBridge while the Coin Bag module is active. Parameter mini-language: J/I primitives,
    // "[B" for byte[], otherwise a binary class name resolved through the game loader.
    private static final String SATURDAY_CLASS =
            "com.nianticproject.holoholo.libholoholo.saturday.SaturdayBleService";
    private static final String[][] SATURDAY_SPECS = {
        {"satConnect", SATURDAY_CLASS, "connectToSwitch", "java.lang.String", "I"},
        {"satShare", SATURDAY_CLASS, "shareData", "[B"},
        {"satShareComplete", SATURDAY_CLASS, "shareCompletionData", "[B"},
        {"satAck", SATURDAY_CLASS, "getShareAck"},
        {"satComplete", SATURDAY_CLASS, "getShareComplete"},
        {"satAppId", SATURDAY_CLASS, "getApplicationId"},
        {"satNonce", SATURDAY_CLASS, "getNonce"},
        {"satDisconnect", SATURDAY_CLASS, "disconnectFromSwitch"},
    };
    // Rooted builds may run where the radio can't be turned on (emulators): while the Coin Bag
    // module is active the game's Bluetooth checks (made from Unity through JNI) read "on".
    private static final String[][] BLUETOOTH_SPECS = {
        {"btEnabled", "android.bluetooth.BluetoothAdapter", "isEnabled"},
        {"btState", "android.bluetooth.BluetoothAdapter", "getState"},
        {"btAdvertising", "android.bluetooth.BluetoothAdapter", "isMultipleAdvertisementSupported"},
    };
    private static volatile boolean saturdayActive;

    /** Installs every bridge hook; false if any could not be installed (PGRazor then stays off). */
    static boolean install(Context context, ClassLoader game) {
        Method callback;
        try { callback = Hook.class.getMethod("invoke", Object[].class); }
        catch (NoSuchMethodException impossible) { return false; }
        int installed = 0, optionalMissing = 0;
        for (String[] spec : SPECS) {
            try {
                Class<?> owner = Class.forName(spec[1], false, game);
                Class<?>[] parameters = new Class<?>[spec.length - 3];
                for (int i = 3; i < spec.length; i++)
                    parameters[i - 3] = spec[i].equals("J") ? long.class : spec[i].equals("I") ? int.class : Class.forName(spec[i]);
                Method target = owner.getDeclaredMethod(spec[2], parameters);
                Hook hook = new Hook(spec[0], Modifier.isStatic(target.getModifiers()));
                synchronized (hook) {
                    hook.backup = NativeJavaHooks.hook(target, hook, callback);
                    if (hook.backup == null) throw new IllegalStateException("hook refused");
                    hook.backup.setAccessible(true);
                }
                installed++;
            } catch (Throwable failure) {
                Log.e(RootedRuntime.TAG, "bridge hook failed: " + spec[1] + "." + spec[2] + ": " + failure);
                // Only the imported-PTC sign-in page depends on this one; everything else works without it.
                if (spec[0].equals("webAuth")) optionalMissing++;
            }
        }
        Log.i(RootedRuntime.TAG, "bridge hooks " + installed + "/" + SPECS.length);
        if (installed + optionalMissing != SPECS.length) return false;
        deoptimizeLocationCallers(context, game);
        active = true;
        try {
            SaturdayBridge.setLog(d -> { Log.i(RootedRuntime.TAG, "coin-bag " + d); Control.event("coin-bag", d); });
            SaturdayBridge.init(context.getFilesDir());
        }
        catch (Throwable failure) { Log.w(RootedRuntime.TAG, "saturday bridge init failed: " + failure); }
        installSaturday(game, callback);
        return true;
    }

    private static Class<?> paramType(String spec, ClassLoader game) throws ClassNotFoundException {
        if (spec.equals("J")) return long.class;
        if (spec.equals("I")) return int.class;
        if (spec.equals("[B")) return byte[].class;
        return Class.forName(spec, false, game);
    }

    /** Best-effort Saturday family; any failure leaves the original BLE path untouched. */
    private static void installSaturday(ClassLoader game, Method callback) {
        int done = installOptional(SATURDAY_SPECS, game, callback);
        saturdayActive = done == SATURDAY_SPECS.length;
        Log.i(RootedRuntime.TAG, "saturday hooks " + done + "/" + SATURDAY_SPECS.length
                + (saturdayActive ? "" : " (virtual Switch unavailable)"));
        if (saturdayActive) Log.i(RootedRuntime.TAG, "bluetooth hooks "
                + installOptional(BLUETOOTH_SPECS, game, callback) + "/" + BLUETOOTH_SPECS.length);
    }

    private static int installOptional(String[][] specs, ClassLoader game, Method callback) {
        int done = 0;
        for (String[] spec : specs) {
            try {
                Class<?> owner = Class.forName(spec[1], false, game);
                Class<?>[] parameters = new Class<?>[spec.length - 3];
                for (int i = 3; i < spec.length; i++) parameters[i - 3] = paramType(spec[i], game);
                Method target = owner.getDeclaredMethod(spec[2], parameters);
                Hook hook = new Hook(spec[0], Modifier.isStatic(target.getModifiers()));
                synchronized (hook) {
                    hook.backup = NativeJavaHooks.hook(target, hook, callback);
                    if (hook.backup == null) throw new IllegalStateException("hook refused");
                    hook.backup.setAccessible(true);
                }
                done++;
            } catch (Throwable failure) {
                Log.w(RootedRuntime.TAG, "optional hook skipped: " + spec[2] + ": " + failure);
            }
        }
        return done;
    }

    /** One hooked game method; dispatches exactly like the patched build's rewritten body. */
    public static final class Hook {
        private final String kind;
        private final boolean statik;
        private Method backup;

        Hook(String kind, boolean statik) { this.kind = kind; this.statik = statik; }

        public Object invoke(Object[] args) throws Throwable {
            Method original;
            synchronized (this) { original = backup; }
            if (original == null) throw new IllegalStateException("Bridge backup not published");
            Object self = statik ? null : args[0];
            Object[] params = new Object[args.length - (statik ? 0 : 1)];
            System.arraycopy(args, statik ? 0 : 1, params, 0, params.length);
            if (!active) return call(original, self, params);
            switch (kind) {
                case "webAuth":
                    if (GameBridgeDispatch.webAuthStartFlow(self, (Integer) params[0], (String) params[1], (String) params[2], (android.app.Activity) params[3])) return null;
                    return call(original, self, params);
                case "permission":
                    if (GameBridgeDispatch.locationPermission((String) params[1])) return Boolean.TRUE;
                    return call(original, self, params);
                case "permissionActivity":
                    if (params[0] != null && GameBridgeDispatch.locationPermission((String) params[1])) return Boolean.TRUE;
                    return call(original, self, params);
                case "status": {
                    Object status = GameBridgeDispatch.permissionStatus((Long) params[0]);
                    return status != null ? status : call(original, self, params);
                }
                case "afterStart": { Object result = call(original, self, params); GameBridgeDispatch.afterStart(self); return result; }
                case "afterResume": { Object result = call(original, self, params); GameBridgeDispatch.afterResume(self); return result; }
                case "beforeStop": GameBridgeDispatch.beforeStop(self); return call(original, self, params);
                case "beforePause": GameBridgeDispatch.beforePause(self); return call(original, self, params);
                case "dialogCancel": { Object result = call(original, self, params); GameBridgeDispatch.dismissDialog(self, "onClickCancel"); return result; }
                case "dialogClose": { Object result = call(original, self, params); GameBridgeDispatch.dismissDialog(self, "onClickClose"); return result; }
                case "renderLoop": {
                    // Runs after Unity's render-loop message returns normally. onRendered retries
                    // until IL2CPP is ready and is a no-op once gameplay has started.
                    Object result = call(original, self, params);
                    if (params[0] instanceof android.os.Message && ((android.os.Message) params[0]).what == 2269) {
                        BootstrapProvider.startRootedNativeAfterRender();
                        NativeRuntimeBootstrap.onRendered();
                    }
                    return result;
                }
                case "satConnect": {
                    if (saturdayActive) { try { if (SaturdayBridge.onConnect(self, (String) params[0], (Integer) params[1])) return null; } catch (Throwable failure) { Log.w(RootedRuntime.TAG, "satConnect bridge failed: " + failure); } }
                    return call(original, self, params);
                }
                case "satDisconnect": {
                    if (saturdayActive) { try { if (SaturdayBridge.onDisconnect(self)) return null; } catch (Throwable failure) { Log.w(RootedRuntime.TAG, "satDisconnect bridge failed: " + failure); } }
                    return call(original, self, params);
                }
                case "btEnabled": case "btAdvertising": {
                    if (saturdayActive && SaturdayBridge.enabled()) return Boolean.TRUE;
                    return call(original, self, params);
                }
                case "btState": {
                    if (saturdayActive && SaturdayBridge.enabled()) return 12;  // BluetoothAdapter.STATE_ON
                    return call(original, self, params);
                }
                case "satShare": {
                    if (saturdayActive && SaturdayBridge.enabled()) {
                        try { if (SaturdayBridge.onShareData(self, (byte[]) params[0])) return null; } catch (Throwable failure) { Log.w(RootedRuntime.TAG, "satShare bridge failed: " + failure); }
                    }
                    return call(original, self, params);
                }
                case "satShareComplete": {
                    if (saturdayActive && SaturdayBridge.enabled()) {
                        try { if (SaturdayBridge.onShareCompletionData(self, (byte[]) params[0])) return null; } catch (Throwable failure) { Log.w(RootedRuntime.TAG, "satShareComplete bridge failed: " + failure); }
                    }
                    return call(original, self, params);
                }
                case "satAck": {
                    if (saturdayActive && SaturdayBridge.enabled()) {
                        try { byte[] ack = SaturdayBridge.shareAck(self); if (ack != null) return ack; } catch (Throwable failure) { Log.w(RootedRuntime.TAG, "satAck bridge failed: " + failure); }
                    }
                    return call(original, self, params);
                }
                case "satComplete": {
                    if (saturdayActive && SaturdayBridge.enabled()) {
                        try { if (SaturdayBridge.shareComplete(self)) return Boolean.TRUE; } catch (Throwable failure) { Log.w(RootedRuntime.TAG, "satComplete bridge failed: " + failure); }
                    }
                    return call(original, self, params);
                }
                case "satAppId": {
                    if (saturdayActive && SaturdayBridge.enabled()) {
                        try { String v = SaturdayBridge.applicationId(self); if (v != null) return v; } catch (Throwable failure) { Log.w(RootedRuntime.TAG, "satAppId bridge failed: " + failure); }
                    }
                    return call(original, self, params);
                }
                case "satNonce": {
                    if (saturdayActive && SaturdayBridge.enabled()) {
                        try { String v = SaturdayBridge.nonce(self); if (v != null) return v; } catch (Throwable failure) { Log.w(RootedRuntime.TAG, "satNonce bridge failed: " + failure); }
                    }
                    return call(original, self, params);
                }
                default: throw new IllegalStateException("Unknown bridge " + kind);
            }
        }

        private static Object call(Method original, Object self, Object[] params) throws Throwable {
            try { return original.invoke(self, params); }
            catch (InvocationTargetException error) { throw error.getCause(); }
        }
    }

    /** Game methods that call Location getters, listed at packaging time from the game's DEX. */
    private static void deoptimizeLocationCallers(Context context, ClassLoader game) {
        int done = 0, skipped = 0;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                PgAssets.open(context, "pgrazor/rooted/location-callers.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                try {
                    Method method = resolve(line, game);
                    if (method != null && NativeJavaHooks.deoptimize(method)) done++; else skipped++;
                } catch (Throwable failure) {
                    skipped++;
                }
            }
        } catch (Throwable failure) {
            Log.e(RootedRuntime.TAG, "Location caller list unavailable: " + failure);
        }
        Log.i(RootedRuntime.TAG, "Location callers deoptimized " + done + ", skipped " + skipped);
    }

    /** Resolves {@code Lpkg/Cls;->name(params)ret}; constructors are skipped (null). */
    private static Method resolve(String descriptor, ClassLoader game) throws ClassNotFoundException, NoSuchMethodException {
        int arrow = descriptor.indexOf("->"), open = descriptor.indexOf('(', arrow), close = descriptor.indexOf(')', open);
        String name = descriptor.substring(arrow + 2, open);
        if (name.startsWith("<")) return null;
        Class<?> owner = type(descriptor.substring(0, arrow), game);
        List<Class<?>> parameters = new ArrayList<>();
        String list = descriptor.substring(open + 1, close);
        for (int i = 0; i < list.length(); ) {
            int start = i;
            while (list.charAt(i) == '[') i++;
            if (list.charAt(i) == 'L') i = list.indexOf(';', i);
            i++;
            parameters.add(type(list.substring(start, i), game));
        }
        return owner.getDeclaredMethod(name, parameters.toArray(new Class<?>[0]));
    }

    private static Class<?> type(String descriptor, ClassLoader game) throws ClassNotFoundException {
        switch (descriptor) {
            case "Z": return boolean.class;
            case "B": return byte.class;
            case "C": return char.class;
            case "S": return short.class;
            case "I": return int.class;
            case "J": return long.class;
            case "F": return float.class;
            case "D": return double.class;
            default:
                String name = descriptor.startsWith("[") ? descriptor.replace('/', '.')
                    : descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
                return Class.forName(name, false, game);
        }
    }
}
