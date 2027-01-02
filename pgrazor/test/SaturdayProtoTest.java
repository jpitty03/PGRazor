package dev.pgrazor;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Host test for the Saturday wire protocol: golden vectors taken from the published
 *  PROTOCOL.md shapes (field numbers, 69-byte applicationId, 256-byte signature). */
public final class SaturdayProtoTest {
    private static void ok(boolean cond, String what) {
        if (!cond) throw new AssertionError("FAILED: " + what);
    }
    private static void eq(Object want, Object got, String what) {
        if (!java.util.Objects.equals(want, got))
            throw new AssertionError("FAILED: " + what + " want=<" + want + "> got=<" + got + ">");
    }

    public static void main(String[] args) throws Exception {
        // varint round-trip incl. large transaction ids
        for (long v : new long[]{0, 1, 127, 128, 300, 1L << 40, -1L}) {
            byte[] enc = SaturdayProto.encodeVarint(v);
            SaturdayProto.Varint dec = SaturdayProto.decodeVarint(enc, 0);
            eq(v, dec.value, "varint " + v);
            eq(enc.length, dec.offset, "varint len " + v);
        }
        // share proto: field1 varint transactionId, field2 string nonce
        byte[] share = SaturdayProto.encodeShare(1234567890123L, "abc123");
        java.util.Map<Integer, Object> f = SaturdayProto.parseFields(share);
        eq(1234567890123L, SaturdayProto.requireVarint(f, 1), "share txn");
        eq("abc123", new String(SaturdayProto.requireBytes(f, 2), StandardCharsets.UTF_8), "share nonce");

        // complete proto: 256-byte deterministic signature, firmware = first 16 bytes
        byte[] c1 = SaturdayProto.encodeComplete(987654321L, "deadbeefcafe");
        byte[] c2 = SaturdayProto.encodeComplete(987654321L, "deadbeefcafe");
        ok(Arrays.equals(c1, c2), "RSA sign deterministic");
        java.util.Map<Integer, Object> cf = SaturdayProto.parseFields(c1);
        byte[] sig = SaturdayProto.requireBytes(cf, 2);
        byte[] fw = SaturdayProto.requireBytes(cf, 3);
        eq(256, sig.length, "signature length");
        eq(16, fw.length, "firmware length");
        ok(Arrays.equals(Arrays.copyOf(sig, 16), fw), "firmware is signature prefix");
        byte[] shareBack = SaturdayProto.requireBytes(cf, 1);
        java.util.Map<Integer, Object> sf = SaturdayProto.parseFields(shareBack);
        eq(987654321L, SaturdayProto.requireVarint(sf, 1), "complete txn");
        eq("deadbeefcafe", new String(SaturdayProto.requireBytes(sf, 2), StandardCharsets.UTF_8), "complete nonce");

        // RSA known-answer: signing the fixed 5-byte share {08 01 12 01 61} with the published
        // key must start 501d5ef0 (computed independently from PROTOCOL.md constants). This is
        // what the game verifies; a truncated/wrong private exponent fails here even though
        // signing itself still "works" and returns 256 bytes.
        {
            byte[] known = SaturdayProto.rsaSign(new byte[]{0x08, 0x01, 0x12, 0x01, 0x61});
            eq(256, known.length, "known sig length");
            eq("501d5ef0", SaturdayProto.bytesToHex(Arrays.copyOf(known, 4)), "known sig prefix");
        }

        // fake a server BleSend: prep(data, txn, appId, nonce) + 256-byte signature blob
        String appId = SaturdayProto.applicationIdFromRandom(new byte[16]);
        ok(appId.endsWith("+titan"), "appId suffix");
        eq(42, appId.length(), "appId length"); // 36-char uuid + "+titan"
        byte[] prep = SaturdayProto.concat(
                SaturdayProto.varintField(1, 7),
                SaturdayProto.varintField(2, 555000111L),
                SaturdayProto.stringField(3, appId),
                SaturdayProto.stringField(4, "0123abcd"));
        byte[] send = SaturdayProto.concat(
                SaturdayProto.bytesField(1, prep),
                SaturdayProto.bytesField(2, new byte[256]));
        SaturdayProto.BleSend parsed = SaturdayProto.decodeSend(send);
        eq(7L, parsed.data, "send data enum");
        eq(555000111L, parsed.transactionId, "send txn");
        eq(appId, parsed.applicationId, "send appId");
        eq("0123abcd", parsed.nonce, "send nonce");
        SaturdayProto.validateSend(parsed, appId, "0123abcd");
        ok(SaturdayProto.isCompleteSend(send), "complete send decodes");
        ok(!SaturdayProto.isCompleteSend(Arrays.copyOf(send, send.length - 10)), "truncated send incomplete");
        ok(!SaturdayProto.isCompleteSend(Arrays.copyOf(send, 20)), "20-byte chunk incomplete");

        // finalize: inner(nonce, appId) + signature
        byte[] finInner = SaturdayProto.concat(
                SaturdayProto.stringField(1, "0123abcd"),
                SaturdayProto.stringField(2, appId));
        byte[] fin = SaturdayProto.concat(
                SaturdayProto.bytesField(1, finInner),
                SaturdayProto.bytesField(2, new byte[256]));
        SaturdayProto.BleFinalize fp = SaturdayProto.decodeFinalize(fin);
        eq("0123abcd", fp.nonce, "finalize nonce");
        eq(appId, fp.applicationId, "finalize appId");
        SaturdayProto.validateFinalize(fp, appId, "0123abcd");
        ok(SaturdayProto.isCompleteFinalize(fin), "complete finalize decodes");

        // GATT value shapes
        byte[] gatt = SaturdayProto.applicationIdGattValue(appId);
        eq(69, gatt.length, "gatt width");
        eq(appId, new String(Arrays.copyOf(gatt, appId.length()), StandardCharsets.UTF_8), "gatt prefix");
        ok(gatt[appId.length()] == 0, "gatt zero padded");
        byte[] init = SaturdayProto.initialNonceGattValue("abc");
        ok(init.length == 4 && init[3] == 0, "initial nonce NUL terminated");
        eq(3, SaturdayProto.finalNonceGattValue("abc").length, "final nonce no NUL");

        // nonce determinism for a fixed tick
        eq(SaturdayProto.nonceFromTick(42L), SaturdayProto.nonceFromTick(42L), "nonce deterministic");
        ok(SaturdayProto.nonceFromTick(42L).length() >= 14, "nonce hex length");

        System.out.println("SaturdayProto OK");
    }
}
