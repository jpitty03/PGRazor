package dev.pgrazor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Host-side fixture for {@link NativeRuntimeTransport}. It drives the real class through an injected pure-Java
 * {@link NativeRuntimeTransport.Exchange} seam (no native library), builds binary event frames exactly as the
 * native transport would, and verifies the typed snapshot the class emits. It never loads the native library.
 */
public final class NativeRuntimeTransportTest {
    // Wire constants mirror runtime_transport.h / NativeRuntimeTransport.
    private static final int MAGIC_SNAPSHOT = 0x53524750, MAGIC_EVENTS = 0x45524750, VERSION = 35;
    private static final int OFF_BOOLS = 32, OFF_INTS = 80, OFF_DOUBLES = 120, OFF_PULSES = 136, OFF_STRINGS = 160;
    private static final int EVENT_HEADER = 32;

    private static void require(boolean yes) { if (!yes) throw new AssertionError("transport fixture assertion"); }

    /** Captures the pushed snapshot and serves a single preloaded event frame (then empty), emulating consume. */
    private static final class Fake implements NativeRuntimeTransport.Exchange {
        byte[] lastSnapshot; byte[] nextEvents; int exchanges; boolean stopped; int ret;
        boolean healthThrows;int healthCalls;
        public long[] health(){healthCalls++;if(healthThrows)throw new UnsatisfiedLinkError("secret-diagnostic-detail");return null;}
        public int exchange(ByteBuffer snapshot, int length, ByteBuffer events) {
            exchanges++;
            lastSnapshot = new byte[length];
            for (int i = 0; i < length; i++) lastSnapshot[i] = snapshot.get(i);
            if (ret < 0) return ret;  // simulate a negative native status
            byte[] out = nextEvents != null ? nextEvents : emptyFrame();
            nextEvents = null;  // consume-before-dispatch: a drained batch is never served twice
            events.clear();  // reset any limit a prior decode left on the reused buffer
            events.put(out);
            return out.length;
        }
        public void stop() { stopped = true; }
    }

    private static byte[] emptyFrame() { return new FrameBuilder().build(); }

    /** Builds a native-style event frame (little-endian). */
    private static final class FrameBuilder {
        private final ByteBuffer body = ByteBuffer.allocate(1 << 20).order(ByteOrder.LITTLE_ENDIAN);
        private int count;
        private long baseSeq = 1, generation = 7;  // defaults match a single first batch of a fresh instance
        { body.position(EVENT_HEADER); }
        FrameBuilder baseSeq(long value) { baseSeq = value; return this; }
        FrameBuilder generation(long value) { generation = value; return this; }
        FrameBuilder event(int opcode, long[] scalars, String[] strings) {
            body.putInt(opcode).putInt(scalars.length).putInt(strings.length);
            for (long s : scalars) body.putLong(s);
            for (String s : strings) { byte[] b = s.getBytes(StandardCharsets.UTF_8); body.putInt(b.length).put(b); }
            count++;
            return this;
        }
        byte[] build() {
            int size = body.position();
            body.putInt(0, MAGIC_EVENTS).putInt(4, VERSION).putInt(8, size).putInt(12, count)
                .putLong(16, baseSeq).putLong(24, generation);
            byte[] out = new byte[size];
            body.position(0);
            body.get(out, 0, size);
            return out;
        }
        byte[] buildCorrupt(int magic) { byte[] f = build(); ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).putInt(0, magic); return f; }
    }

    private static long bits(double d) { return Double.doubleToRawLongBits(d); }

    private static NativeRuntimeTransport fresh(Fake fake) throws Exception {
        Control.reset();
        return NativeRuntimeTransport.createForTest(fake);
    }

    public static void main(String[] args) throws Exception {
        // 1. Inert factory: no Control reads and no exchange before start()/tick().
        Fake fake = new Fake();
        NativeRuntimeTransport t = fresh(fake);
        require(Control.reads == 0 && Control.mutations == 0 && fake.exchanges == 0 && fake.lastSnapshot == null);

        t.tick();require(Control.lastDiagnostic.equals("runtime-gates") && Control.lastDiagnosticDetail.contains("hook execution unverified"));
        require(Control.lastDiagnosticDetail.contains("itemAccessAllowed="));
        int healthCount=Control.diagnostics;
        for(int n=0;n<100;n++)t.tick();
        require(Control.diagnostics==healthCount); // idle transport must not flood logs at its 50ms cadence
        fake=new Fake();t=fresh(fake);

        fake.healthThrows=true;t.tick();
        for(int n=0;n<100;n++)t.tick();
        require(!t.isStopped() && fake.healthCalls==1); // optional diagnostic failure never revokes gameplay or loops
        require(!Control.lastDiagnosticDetail.contains("secret"));
        fake=new Fake();t=fresh(fake);

        // 2. First tick builds a well-formed typed snapshot from the Control getters.
        Control.pulse = true;
        t.tick();
        require(fake.exchanges == 1 && Control.reads > 0);
        ByteBuffer snap = ByteBuffer.wrap(fake.lastSnapshot).order(ByteOrder.LITTLE_ENDIAN);
        require(snap.getInt(0) == MAGIC_SNAPSHOT && snap.getInt(4) == VERSION && snap.getInt(8) == fake.lastSnapshot.length);
        require(snap.get(OFF_BOOLS + 3) == 0);         // active default false
        require(snap.get(OFF_BOOLS + 40) == 0);        // gymRepeatEnabled slot 40 (frame v35, 46 bools)
        require(snap.get(OFF_BOOLS + 41) == 0);        // raidPremiumCatch slot 41 (frame v35, 46 bools)
        require(snap.get(OFF_BOOLS + 42) == 0);        // pinapGuaranteedCatches slot 42 (frame v35, 46 bools)
        require(snap.get(OFF_BOOLS + 43) == 0);        // scatterbugPinap slot 43 (frame v35, 46 bools)
        require(snap.get(OFF_BOOLS + 44) == 0);        // PvP readiness
        require(snap.get(OFF_BOOLS + 45) == 0);        // Coin Bag active
        for (int i = OFF_BOOLS + 46; i < OFF_INTS; i++) require(snap.get(i) == 0);  // 2 zero padding bytes after 46 bools
        require(snap.getInt(OFF_INTS) == 0);           // battleOptions default 0
        require(Double.isNaN(snap.getDouble(OFF_DOUBLES)));         // latitude NaN -> null coord
        require(Double.isNaN(snap.getDouble(OFF_DOUBLES + 8)));     // longitude NaN
        require(snap.getLong(OFF_PULSES) == 1);        // one pulse edge counted this tick
        require(snap.getLong(OFF_PULSES + 8) == 0 && snap.getLong(OFF_PULSES + 16) == 0);
        // String heap: 5 scalar strings (all ""), then the account command/token pair.
        int at = OFF_STRINGS;
        for (int i = 0; i < 5; i++) { require(snap.getInt(at) == 0); at += 4; }
        require(readString(snap, at).equals("command")); at += 4 + "command".length();
        require(readString(snap, at).equals("18446744073709551615"));
        at += 4 + "18446744073709551615".length();
        require(readString(snap, at).isEmpty()); at += 4; // Smart Catcher retains slot 7.
        require(readString(snap, at).equals("1;1;0;0;50;10")); at += 4 + "1;1;0;0;50;10".length(); // Gym config is slot 8.
        require(readString(snap, at).isEmpty()); at += 4; // Buddy config slot 9.
        require(readString(snap, at).isEmpty()); at += 4; // Buddy history slot 10.
        require(readString(snap, at).isEmpty()); at += 4; // Batch evolution slot 11.
        require(readString(snap, at).equals("1|123|0|0|0|0|0|0"));
        at += 4 + "1|123|0|0|0|0|0|0".length(); // One-shot automation slot 12.
        require(readString(snap, at).equals("R1|1|1|CHALLENGE_CATCH_EASY"));
        at += 4 + "R1|1|1|CHALLENGE_CATCH_EASY".length(); // Field research slot 13.
        require(readString(snap, at).equals("S2|2|2|3"));
        at += 4 + "S2|2|2|3".length(); // Storage IV slot 14.
        require(readString(snap, at).equals("C1|1|0|75"));
        at += 4 + "C1|1|0|75".length(); // Catch chance slot 15.
        require(readString(snap, at).equals("P2|50|10|0|150"));
        at += 4 + "P2|50|10|0|150".length(); // PvP keep slot 16.
        require(readString(snap, at).equals("K1|1"));
        at += 4 + "K1|1".length(); // Skip cutscenes slot 17.
        require(readString(snap, at).equals("H2|1|2|75|1|0"));
        at += 4 + "H2|1|2|75|1|0".length(); // Smart healing slot 18.
        require(readString(snap, at).equals("S1|7|123456789|0|1"));
        at += 4 + "S1|7|123456789|0|1".length(); // Shundo Sniper slot 19.
        require(readString(snap, at).equals("B3|1|0|1|0|1"));
        at += 4 + "B3|1|0|1|0|1".length(); // Battery usage slot 20.
        require(readString(snap, at).equals("F2|1|"));
        at += 4 + "F2|1|".length(); // Smart battling slot 21.
        require(readString(snap, at).equals("1|1|1|2|10,13"));
        at += 4 + "1|1|1|2|10,13".length(); // Evolve/transfer slot 22.
        require(readString(snap, at).equals("N3|5|1|700|2|8000|1|1|0|25,129"));
        at += 4 + "N3|5|1|700|2|8000|1|1|0|25,129".length(); // Shiny Scanner slot 23.
        require(readString(snap, at).equals("M1|1"));
        at += 4 + "M1|1".length(); // Mateo gift exchange slot 24.
        require(readString(snap, at).equals("K1|85"));
        at += 4 + "K1|85".length(); // Transfer keep-IV cutoff slot 25.
        require(readString(snap, at).equals("B1|1|0"));
        at += 4 + "B1|1|0".length(); // Auto Lucky Egg / Star Piece slot 26.
        require(readString(snap, at).equals("E1|1"));
        at += 4 + "E1|1".length(); // Egg Preview slot 27.
        require(readString(snap, at).equals("Y1|9|1"));
        at += 4 + "Y1|9|1".length(); // Nearby Pokemon slot 28.
        require(readString(snap, at).equals("D|42"));
        at += 4 + "D|42".length(); // Owned-Pokemon export slot 29.
        require(readString(snap, at).equals("U2|1|Player42"));
        at += 4 + "U2|1|Player42".length(); // Conceal username slot 30.
        require(readString(snap, at).equals("B1|1"));
        at += 4 + "B1|1".length(); // Bulk transfer slot 31.
        require(readString(snap, at).equals("P1|1"));
        at += 4 + "P1|1".length(); // PvP auto-attack slot 32.
        require(at == fake.lastSnapshot.length);

        // The new setting must reach native as true, then clear on the following snapshot.
        Control.gymRepeat = true;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 40] == 1);
        Control.gymRepeat = false;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 40] == 0);
        Control.raidPremium = true;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 41] == 1);
        Control.raidPremium = false;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 41] == 0);
        Control.pvpReady = true;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 44] == 1);
        require(fake.lastSnapshot[OFF_BOOLS + 42] == 0 && fake.lastSnapshot[OFF_BOOLS + 43] == 0);
        Control.pvpReady = false;
        Control.coinBag = true;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 45] == 1 && fake.lastSnapshot[OFF_BOOLS + 44] == 0);
        Control.coinBag = false;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 45] == 0);
        Control.pinapGuaranteed = true;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 42] == 1);
        require(fake.lastSnapshot[OFF_BOOLS + 44] == 0);
        Control.pinapGuaranteed = false;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 42] == 0);
        Control.scatterbugPinap = true;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 43] == 1);
        Control.scatterbugPinap = false;
        t.tick();
        require(fake.lastSnapshot[OFF_BOOLS + 43] == 0);

        // 3. A valid event batch dispatches to Control exactly once (no replay on the next tick).
        fake.nextEvents = new FrameBuilder()
            .event(0 /*accountIdentity*/, new long[0], new String[]{"id", "name"})
            .event(6 /*accountSessionSaved*/, new long[0], new String[0]).build();
        t.tick();
        require(Control.mutations == 2);
        t.tick();
        require(Control.mutations == 2);  // empty frame now: nothing replays

        // 4. Exact 64-bit scalars + domain checks: updateCameraHeadingAt carries a large exact long.
        t = fresh(fake);
        fake.nextEvents = new FrameBuilder()
            .event(57 /*updateCameraHeadingAt: double,int,boolean,long*/,
                   new long[]{bits(20.0), 7, 1, 9007199254740991L}, new String[0]).build();
        t.tick();
        require(Control.timestamp == 9007199254740991L && !t.isStopped());
        int point = (751 << 16) | 1202;
        fake.nextEvents = new FrameBuilder().baseSeq(2).event(60, new long[]{bits(37.5),bits(-122.25),7,12345678901L,point}, new String[0]).build();
        t.tick();
        require(Control.timestamp == 12345678901L && Control.screenXY == point && !t.isStopped());

        // 5. Validation / domain / type rejections all fault closed (stop + constant diagnostic, no secrets).
        requireFault(57, new long[]{bits(20.0), 7, 1, -1}, new String[0]);                 // negative long arg
        requireFault(57, new long[]{bits(20.0), 7, 2, 0}, new String[0]);                   // boolean not 0/1
        requireFault(57, new long[]{bits(20.0), 1L << 40, 1, 0}, new String[0]);            // int out of range
        requireFault(57, new long[]{bits(Double.POSITIVE_INFINITY), 7, 1, 0}, new String[0]); // nonfinite double
        requireFault(10 /*applyMapTap*/, new long[]{bits(91), bits(0), 1, 0, bits(100)}, new String[0]); // lat > 90
        requireFault(60, new long[]{bits(0),bits(-181),7,100,point}, new String[0]);
        requireFault(60, new long[]{bits(0),bits(0),7,-1,point}, new String[0]);
        requireFault(57, new long[]{bits(20.0), 7, 1, 0, 0}, new String[0]);                // wrong scalar arity

        // 6. Malformed frames fault: bad magic, negative native status.
        t = fresh(fake);
        fake.nextEvents = new FrameBuilder().event(6, new long[0], new String[0]).buildCorrupt(0xDEADBEEF);
        t.tick();
        require(t.isStopped() && Control.mutations == 0 && Control.lastDiagnostic.equals("native-transport-error"));
        t = fresh(fake);
        fake.ret = -14;  // negative transport status
        t.tick();
        require(t.isStopped());
        require(Control.lastDiagnosticDetail.contains("stage=native-exchange") && Control.lastDiagnosticDetail.contains("nativeStatus=-14"));
        fake.ret = 0;

        // 7. Reentry: a Control setter that re-enters tick() is guarded (no double dispatch, no corruption).
        t = fresh(fake);
        NativeRuntimeTransport reentry = t;
        Control.onMutation = () -> reentry.tick();
        fake.nextEvents = new FrameBuilder().event(0, new long[0], new String[]{"id", "name"}).build();
        t.tick();
        require(Control.mutations == 1 && !t.isStopped());

        // 8. Stop during dispatch abandons the remaining calls in the batch.
        t = fresh(fake);
        NativeRuntimeTransport stopper = t;
        Control.onMutation = () -> stopper.stop();
        fake.nextEvents = new FrameBuilder()
            .event(0, new long[0], new String[]{"id", "name"})
            .event(6, new long[0], new String[0]).build();
        t.tick();
        require(Control.mutations == 1 && fake.stopped);

        // 9. Account snapshot shape is enforced: a non-2 pair faults.
        t = fresh(fake);
        Control.snapshot = new String[]{"only-one"};
        t.tick();
        require(t.isStopped());

        // 10. Java owns the cadence: start() is idempotent and a stopped transport cannot restart.
        fake = new Fake();
        t = fresh(fake);
        t.start();
        t.start();
        long deadline = System.nanoTime() + 2_000_000_000L;
        while (fake.exchanges == 0 && System.nanoTime() < deadline) Thread.sleep(10);
        t.stop();
        require(fake.exchanges > 0 && fake.stopped);
        int after = fake.exchanges;
        t.start();
        Thread.sleep(80);
        require(fake.exchanges == after);  // no restart after stop

        // 11. A native session-generation change (restart WITHOUT revival) faults closed, never resumes.
        fake = new Fake();
        t = fresh(fake);
        t.tick();  // first frame (empty, generation 7) latches the generation
        require(!t.isStopped());
        fake.nextEvents = new FrameBuilder().generation(8).event(6, new long[0], new String[0]).build();
        t.tick();
        require(t.isStopped() && Control.mutations == 0 && Control.lastDiagnostic.equals("native-transport-error"));

        // 12. A stale/replayed event frame (base seq not advancing) is refused, never re-dispatched.
        fake = new Fake();
        t = fresh(fake);
        fake.nextEvents = new FrameBuilder().baseSeq(1).event(6, new long[0], new String[0]).build();
        t.tick();
        require(Control.mutations == 1 && !t.isStopped());  // seq 1 dispatched once
        fake.nextEvents = new FrameBuilder().baseSeq(1).event(6, new long[0], new String[0]).build();
        t.tick();
        require(t.isStopped() && Control.mutations == 1);  // replay of seq 1 refused, no second dispatch

        // 13. Exact 64-bit long: Long.MAX_VALUE survives the typed boundary (no JS safe-integer clamp).
        t = fresh(fake);
        fake.nextEvents = new FrameBuilder()
            .event(57 /*updateCameraHeadingAt: double,int,boolean,long*/,
                   new long[]{bits(20.0), 7, 1, Long.MAX_VALUE}, new String[0]).build();
        t.tick();
        require(Control.timestamp == Long.MAX_VALUE && !t.isStopped());

        // 14. Strict UTF-8 encoding: a Control string with an unpaired surrogate faults closed instead of
        // silently shipping U+FFFD-substituted bytes across the typed boundary.
        fake = new Fake();
        t = fresh(fake);
        Control.badBerry = "\uD800";  // lone high surrogate -> malformed UTF-16
        t.tick();
        require(t.isStopped() && Control.lastDiagnostic.equals("native-transport-error"));

        require(Control.lastDiagnosticDetail.contains("stage=snapshot") && Control.lastDiagnosticDetail.contains("method=effectiveBerryPriority"));
        fake=new Fake(); t=fresh(fake);Control.throwMutation=true;
        fake.nextEvents=new FrameBuilder().event(0,new long[0],new String[]{"id-secret","name-secret"}).build();
        t.tick();
        require(t.isStopped() && Control.lastDiagnosticDetail.contains("stage=event-dispatch")
            && Control.lastDiagnosticDetail.contains("method=accountIdentity")
            && Control.lastDiagnosticDetail.contains("exception=RuntimeException")
            && !Control.lastDiagnosticDetail.contains("secret"));

        // Compiled lifecycle has one owner and revokes immediately on transport failure.
        fake = new Fake(); t = fresh(fake);
        Control.connects = Control.renewals = Control.disconnects = 0;
        t.ownLifecycle(); t.ownLifecycle();
        require(Control.connects == 1);
        t.tick(); require(Control.renewals == 1 && !t.isStopped());
        t.stop(); t.stop(); t.ownLifecycle(); t.tick();
        require(Control.disconnects == 1 && Control.connects == 1 && Control.renewals == 1);
        fake = new Fake(); t = fresh(fake); t.ownLifecycle();
        Control.badBerry = "\uD800";
        t.tick();
        require(t.isStopped() && Control.disconnects == 2);

        System.out.println("PASS NativeRuntimeTransport: inert factory, typed binary snapshot (bool/int/NaN-coord/"
            + "pulse/command-pair), valid batch dispatch + no replay, exact 64-bit scalars (incl. Long.MAX_VALUE), "
            + "type/domain/arity rejection, malformed-frame + negative-status fault, reentry guard, stop during "
            + "dispatch, snapshot shape, Java-owned start/stop cadence, event-frame generation-mismatch + "
            + "replay-seq fault, strict UTF-8 encode fault");
    }

    private static void requireFault(int opcode, long[] scalars, String[] strings) throws Exception {
        Fake fake = new Fake();
        NativeRuntimeTransport t = fresh(fake);
        fake.nextEvents = new FrameBuilder().event(opcode, scalars, strings).build();
        t.tick();
        require(t.isStopped() && Control.lastDiagnostic.equals("native-transport-error"));
        require(!Control.lastDiagnostic.contains("id-secret"));
    }

    private static String readString(ByteBuffer buffer, int offset) {
        int len = buffer.getInt(offset);
        byte[] bytes = new byte[len];
        for (int i = 0; i < len; i++) bytes[i] = buffer.get(offset + 4 + i);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
