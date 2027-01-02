package dev.pgrazor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Properties;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * In-process "virtual Switch" for the postcard/Coin Bag link. Unity drives the game's
 * SaturdayBleService and expects a real Switch on the other end of BLE; on one device that
 * link can never exist (a radio cannot connect to itself), so while the Coin Bag module is
 * active the game's own Java callbacks are answered directly:
 *
 * <ul>
 *   <li>pair (mode 0): hand the game a stable applicationId; the game's C# state machine only
 *       needs the connect/disconnect edges, which the hooks leave in place.</li>
 *   <li>exchange (mode 1): Unity calls shareData(serverProto) and polls getShareAck(); we
 *       decode SaturdayBleSendProto, validate the echoed applicationId/nonce, ask the Live
 *       server to sign the transaction (the Switch key never ships in PGRazor) and hand the
 *       SaturdayCompleteProto back as the ack once the signature arrives. Unity then calls
 *       shareCompletionData(finalizeProto) and polls getShareComplete(); we validate the
 *       finalize echoes and flip the flag.</li>
 * </ul>
 *
 * <p>Everything is fail-open: while the module is inactive, or on any decode/validation
 * problem, the original BLE behaviour runs untouched, so a game update that reshapes these
 * messages degrades to "needs a real Switch", never to a broken in-game flow. State is keyed
 * by the service instance's identity; a new connectToSwitch always resets it.
 *
 * <p>The virtual console's applicationId is persisted per trainer in the game's private
 * storage ({@code pgrazor-saturday.properties}), like a real Switch's pseudo-device-id: the
 * game registers it when pairing and expects it on every later exchange. Nonces are ephemeral.
 */
final class SaturdayBridge {
    private SaturdayBridge() {}

    /** Signs SaturdayProto.encodeShare(transactionId, nonce); returns the 256-byte signature. */
    interface Signer { byte[] sign(long transactionId, String nonce) throws Exception; }

    private static volatile Consumer<String> log = detail -> {};
    private static volatile Signer signer;
    private static volatile Executor executor = task -> {
        Thread worker = new Thread(task, "pgrazor-coin-bag");
        worker.setDaemon(true);
        worker.start();
    };

    /** Diagnostics sink; set once at startup. */
    static void setLog(Consumer<String> sink) { if (sink != null) log = sink; }
    /** Test seam: run signing inline. */
    static void setExecutor(Executor run) { if (run != null) executor = run; }

    /** Set by {@link Modules} while the Coin Bag module is granted; null turns the virtual Switch off. */
    static void activate(Signer next) {
        boolean changed = (signer == null) != (next == null);
        signer = next;
        if (changed) event(next == null ? "inactive" : "active");
    }

    static boolean enabled() { return signer != null; }

    private static final java.util.Map<Object, State> STATES =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    private static final int MAX_STATES = 8;

    private static final class State {
        int generation;                // bumped on every connect/disconnect/new exchange
        boolean virtualLink;           // this connect skipped the game's BLE setup
        String trainerName;
        String applicationId;
        String nonce;
        byte[] shareAck;
        boolean shareComplete;
    }

    private static State state(Object service) {
        synchronized (STATES) {
            State s = STATES.get(service);
            if (s == null) {
                if (STATES.size() >= MAX_STATES) STATES.clear();
                s = new State();
                STATES.put(service, s);
            }
            return s;
        }
    }

    // ---- persisted virtual-console identity (one applicationId per trainer) ----
    private static final Object PERSIST_LOCK = new Object();
    private static File persistFile;
    private static final Properties PERSISTED = new Properties();
    private static boolean persistLoaded;

    /** Called once at startup with the game's files dir; loads any stored pairing ids. */
    static void init(File filesDir) {
        if (filesDir == null) return;
        synchronized (PERSIST_LOCK) {
            persistFile = new File(filesDir, "pgrazor-saturday.properties");
            if (!persistLoaded) {
                try (FileInputStream in = new FileInputStream(persistFile)) { PERSISTED.load(in); }
                catch (Throwable ignored) { /* first run: nothing paired yet */ }
                persistLoaded = true;
            }
        }
    }

    /** The trainer's stored virtual-console id, minting and storing one on first use. */
    private static String applicationIdFor(String trainer) {
        if (trainer == null || trainer.isEmpty()) return SaturdayProto.generateApplicationId();
        synchronized (PERSIST_LOCK) {
            String key = "appId." + trainer, stored = PERSISTED.getProperty(key);
            if (stored != null && stored.endsWith(SaturdayProto.APPLICATION_ID_SUFFIX)) return stored;
            String minted = SaturdayProto.generateApplicationId();
            if (!persistLoaded || persistFile == null) return minted;
            PERSISTED.setProperty(key, minted);
            try (FileOutputStream out = new FileOutputStream(persistFile)) { PERSISTED.store(out, "PGRazor virtual Switch pairing"); }
            catch (Throwable failure) { event("pairing id not saved: " + failure.getClass().getSimpleName()); }
            return minted;
        }
    }

    private static void event(String detail) {
        try { log.accept(detail); } catch (Throwable ignored) {}
    }

    /** connectToSwitch(name, isShare): while active, arms the virtual side and returns true so
     *  the caller skips the game's GATT server and advertiser (they need a working radio, and
     *  nothing would ever connect to them). Otherwise resets and returns false. */
    static boolean onConnect(Object service, String trainerName, int isShare) {
        State s = state(service);
        boolean on = enabled();
        String appId = on ? applicationIdFor(trainerName) : null;
        synchronized (s) {
            s.generation++;
            s.trainerName = trainerName;
            s.applicationId = appId;
            s.nonce = on ? SaturdayProto.randomNonce() : null;
            s.shareAck = null;
            s.shareComplete = false;
            s.virtualLink = on;
        }
        if (on) event("connect mode=" + isShare);
        return on;
    }

    /** disconnectFromSwitch: true when the connect was virtual, so there is no BLE state to
     *  tear down and the caller skips the original. */
    static boolean onDisconnect(Object service) {
        State s = state(service);
        boolean virtual;
        synchronized (s) { s.generation++; s.shareAck = null; s.shareComplete = false; virtual = s.virtualLink; s.virtualLink = false; }
        if (virtual) event("disconnect");
        return virtual;
    }

    /** shareData(bytes): Unity -> Switch (server proto). True when handled virtually (the
     *  caller skips the original BLE send); the ack appears once the server has signed. */
    static boolean onShareData(Object service, byte[] data) {
        Signer sign = signer;
        if (sign == null || data == null) return false;
        State s = state(service);
        final SaturdayProto.BleSend send;
        final int ticket;
        try {
            send = SaturdayProto.decodeSend(data);
            synchronized (s) {
                if (s.applicationId == null || s.nonce == null) return false;
                SaturdayProto.validateSend(send, s.applicationId, s.nonce);
                // A fresh exchange supersedes any previous completion (retry safety).
                ticket = ++s.generation;
                s.shareAck = null;
                s.shareComplete = false;
            }
        } catch (Throwable failure) {
            event("exchange not recognised (" + data.length + " bytes): " + failure.getMessage());
            return false;
        }
        executor.execute(() -> {
            try {
                byte[] ack = SaturdayProto.encodeComplete(send.transactionId, send.nonce,
                        sign.sign(send.transactionId, send.nonce));
                synchronized (s) { if (s.generation == ticket) s.shareAck = ack; }
                event("exchange signed");
            } catch (Throwable failure) {
                event("signing failed: " + failure.getMessage());
            }
        });
        return true;
    }

    /** shareCompletionData(bytes): Unity -> Switch (finalize proto). */
    static boolean onShareCompletionData(Object service, byte[] data) {
        if (!enabled() || data == null) return false;
        State s = state(service);
        try {
            SaturdayProto.BleFinalize fin = SaturdayProto.decodeFinalize(data);
            synchronized (s) {
                if (s.applicationId == null || s.nonce == null) return false;
                SaturdayProto.validateFinalize(fin, s.applicationId, s.nonce);
                s.shareComplete = true;
            }
            event("exchange finalized");
            return true;
        } catch (Throwable failure) {
            event("finalize not recognised: " + failure.getMessage());
            return false;
        }
    }

    // ---- getters polled by Unity C#; returning null/false keeps original behaviour ----
    static byte[] shareAck(Object service) {
        State s = enabled() ? STATES.get(service) : null;
        if (s == null) return null;
        synchronized (s) { return s.shareAck; }
    }

    static boolean shareComplete(Object service) {
        State s = enabled() ? STATES.get(service) : null;
        if (s == null) return false;
        synchronized (s) { return s.shareComplete; }
    }

    static String applicationId(Object service) {
        State s = enabled() ? STATES.get(service) : null;
        if (s == null) return null;
        synchronized (s) { return s.applicationId; }
    }

    static String nonce(Object service) {
        State s = enabled() ? STATES.get(service) : null;
        if (s == null) return null;
        synchronized (s) { return s.nonce; }
    }
}
