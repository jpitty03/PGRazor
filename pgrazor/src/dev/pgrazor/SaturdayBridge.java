package dev.pgrazor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.function.Consumer;

/**
 * In-process "virtual Switch" for the postcard/Coin Bag link. Unity drives the game's
 * SaturdayBleService and expects a real Switch on the other end of BLE; on one device that
 * link can never exist (a radio cannot connect to itself), so when the user opts in here,
 * the game's own Java callbacks are answered directly:
 *
 * <ul>
 *   <li>pair (mode 0): record the game's applicationId; there is nothing else to do —
 *       the game's C# state machine only needs the connect/disconnect edges, which the
 *       hook leaves in place (no advertising happens, but advertising was only ever a
 *       way for a second device to find the phone).</li>
 *   <li>exchange (mode 1): Unity calls shareData(serverProto) and polls getShareAck();
 *       we decode SaturdayBleSendProto, validate the echoed applicationId/nonce,
 *       RSA-sign the transaction, and hand the SaturdayCompleteProto back as the ack.
 *       Unity then calls shareCompletionData(finalizeProto) and polls getShareComplete();
 *       we validate the finalize echoes and flip the flag.</li>
 * </ul>
 *
 * <p>Everything is fail-open: any decode/validation problem leaves the original BLE
 * behaviour untouched (the hook runs the original method and returns its result), so a
 * game update that reshapes these messages degrades to "needs a real Switch", never to a
 * broken in-game flow. State is keyed by the service instance's identity; a new
 * connectToSwitch always resets it, mirroring the real disconnect/reconnect cycle
 * (pair and exchange are separate connections in the real protocol too).
 *
 * <p>The virtual console's applicationId is <b>persisted per trainer</b> (in the game's
 * private storage, {@code pgrazor-saturday.properties}), like a real Switch's
 * pseudo-device-id: the game registers that id when pairing and expects the same id on
 * every later exchange, across restarts. The per-exchange nonce stays ephemeral.
 */
final class SaturdayBridge {
    private SaturdayBridge() {}

    private static volatile Consumer<String> log = detail -> {};

    /** Root diagnostics sink; set once at startup. */
    static void setLog(Consumer<String> sink) { if (sink != null) log = sink; }

    // Identity-keyed: the service is a game-class instance only visible reflectively, and
    // there is a single live session at a time (pair and exchange are separate connect
    // cycles), so a plain identity map with a size cap is enough. (A WeakHashMap keyed by
    // a wrapper object would lose every entry as soon as the wrapper became unreachable.)
    private static final java.util.Map<Object, State> STATES =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    private static final int MAX_STATES = 8;

    private static final class State {
        int mode = -1;                 // 0 pair, 1 exchange; -1 unknown
        String trainerName;
        String pairedTrainer;          // last trainer seen on connect (traceability only)
        String applicationId;          // what the game wrote (real link) or we generated (virtual)
        String nonce;                  // the nonce we sent the game (virtual link)
        byte[] shareAck;               // SaturdayCompleteProto handed back via getShareAck()
        boolean shareComplete;         // via getShareComplete()
        long pairedAt;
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

    private static boolean enabled() {
        try { return Control.coinBag(); } catch (Throwable t) { return false; }
    }

    // ---- persisted virtual-console identity (one applicationId per trainer) ----
    private static final Object PERSIST_LOCK = new Object();
    private static volatile File persistFile;
    private static final Properties Persisted = new Properties();
    private static volatile boolean persistLoaded;

    /** Called once at startup with the game's files dir; loads any stored pairing ids. */
    static void init(File filesDir) {
        if (filesDir == null) return;
        synchronized (PERSIST_LOCK) {
            persistFile = new File(filesDir, "pgrazor-saturday.properties");
            if (!persistLoaded) {
                try (FileInputStream in = new FileInputStream(persistFile)) { Persisted.load(in); }
                catch (Throwable ignored) { /* first run: nothing paired yet */ }
                persistLoaded = true;
            }
        }
    }

    private static String persistedApplicationId(String trainer) {
        if (trainer == null || trainer.isEmpty()) return null;
        synchronized (PERSIST_LOCK) {
            if (!persistLoaded) return null;
            String v = Persisted.getProperty("appId." + trainer);
            return v != null && v.endsWith(SaturdayProto.APPLICATION_ID_SUFFIX) ? v : null;
        }
    }

    private static void persistApplicationId(String trainer, String applicationId) {
        if (trainer == null || trainer.isEmpty() || applicationId == null) return;
        synchronized (PERSIST_LOCK) {
            if (!persistLoaded || applicationId.equals(Persisted.getProperty("appId." + trainer))) return;
            Persisted.setProperty("appId." + trainer, applicationId);
            File f = persistFile;
            if (f == null) return;
            try (FileOutputStream out = new FileOutputStream(f)) { Persisted.store(out, "PGRazor virtual Switch pairing"); }
            catch (Throwable failure) { event("persist appId failed: " + failure); }
        }
    }

    private static void event(String detail) {
        try { log.accept(detail); } catch (Throwable ignored) {}
        try { Control.event("coin-bag", detail); } catch (Throwable ignored) {}
    }

    /** connectToSwitch(name, isShare): remember the session. The original still runs
     *  (it advertises harmlessly with no listener); we just arm the virtual side. */
    static void onConnect(Object service, String trainerName, int isShare) {
        State s = state(service);
        String appId;
        synchronized (s) {
            s.mode = isShare;
            s.trainerName = trainerName;
            s.shareAck = null;
            s.shareComplete = false;
            // Stable per-trainer identity, like a real console: reuse the persisted id
            // when this trainer has paired before; otherwise mint (and persist) a new one.
            appId = persistedApplicationId(trainerName);
            if (appId == null) appId = SaturdayProto.generateApplicationId();
            s.applicationId = appId;
            s.nonce = SaturdayProto.randomNonce();
            s.pairedAt = System.currentTimeMillis();
            // Paired trainers are remembered without the trainer-name check the real
            // Switch enforces (GO never validates it); recorded for traceability.
            s.pairedTrainer = trainerName;
        }
        persistApplicationId(trainerName, appId);
        event("connect mode=" + isShare + " trainer=" + trainerName + " virtual=" + enabled());
    }

    static void onDisconnect(Object service) {
        State s = state(service);
        synchronized (s) { s.mode = -1; s.shareAck = null; s.shareComplete = false; }
        event("disconnect");
    }

    /** shareData(bytes): Unity -> Switch (server proto). Returns true when handled
     *  virtually (caller must skip the original BLE send). */
    static boolean onShareData(Object service, byte[] data) {
        if (!enabled() || data == null) return false;
        State s = state(service);
        String wantApp, wantNonce;
        synchronized (s) { wantApp = s.applicationId; wantNonce = s.nonce; }
        try {
            SaturdayProto.BleSend send = SaturdayProto.decodeSend(data);
            synchronized (s) {
                if (s.applicationId == null) s.applicationId = SaturdayProto.generateApplicationId();
                if (s.nonce == null) s.nonce = SaturdayProto.randomNonce();
                wantApp = s.applicationId; wantNonce = s.nonce;
                SaturdayProto.validateSend(send, s.applicationId, s.nonce);
                // A fresh exchange supersedes any previous completion (retry safety):
                // the game must see complete=false until this txn finalizes.
                s.shareComplete = false;
                s.shareAck = SaturdayProto.encodeComplete(send.transactionId, send.nonce);
            }
            event("exchange signed txn=" + send.transactionId + " data=" + send.data);
            return true;
        } catch (Throwable failure) {
            event("exchange decode failed len=" + data.length + " err=" + failure
                    + " wantApp=" + wantApp + " wantNonce=" + wantNonce);
            return false;
        }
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
            event("finalize decode failed: " + failure);
            return false;
        }
    }

    // ---- getters polled by Unity C#; returning null/false keeps original behaviour ----
    static byte[] shareAck(Object service) {
        if (!enabled()) return null;
        State s = STATES.get(service);
        if (s == null) return null;
        synchronized (s) { return s.shareAck; }
    }

    static boolean shareComplete(Object service) {
        if (!enabled()) return false;
        State s = STATES.get(service);
        if (s == null) return false;
        synchronized (s) { return s.shareComplete; }
    }

    static String applicationId(Object service) {
        if (!enabled()) return null;
        State s = STATES.get(service);
        if (s == null) return null;
        synchronized (s) { return s.applicationId; }
    }

    static String nonce(Object service) {
        if (!enabled()) return null;
        State s = STATES.get(service);
        if (s == null) return null;
        synchronized (s) { return s.nonce; }
    }

    /** applicationId write observed on the real BLE path; keep it so a later virtual
     *  exchange validates against what the game actually paired with. */
    static void onApplicationIdWritten(Object service, String applicationId) {
        State s = state(service);
        synchronized (s) { if (applicationId != null && !applicationId.isEmpty()) s.applicationId = applicationId; }
    }

    static void onNonceWritten(Object service, String nonce) {
        State s = state(service);
        synchronized (s) { if (nonce != null && !nonce.isEmpty()) s.nonce = nonce; }
    }
}
