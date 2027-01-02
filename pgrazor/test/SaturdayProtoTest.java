package dev.pgrazor;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Host test for the Saturday wire protocol: shapes from the published PROTOCOL.md (field
 *  numbers, applicationId format, 256-byte signature). Signing itself is server-side. */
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

        // complete proto: the server's 256-byte signature, firmware = its first 16 bytes
        byte[] signature = new byte[256];
        for (int i = 0; i < signature.length; i++) signature[i] = (byte) (i * 7 + 3);
        byte[] c1 = SaturdayProto.encodeComplete(987654321L, "deadbeefcafe", signature);
        java.util.Map<Integer, Object> cf = SaturdayProto.parseFields(c1);
        byte[] sig = SaturdayProto.requireBytes(cf, 2);
        ok(Arrays.equals(signature, sig), "signature carried verbatim");
        boolean refused = false;
        try { SaturdayProto.encodeComplete(1L, "ab", new byte[255]); } catch (IllegalArgumentException expected) { refused = true; }
        ok(refused, "short signature refused");
        byte[] fw = SaturdayProto.requireBytes(cf, 3);
        eq(256, sig.length, "signature length");
        eq(16, fw.length, "firmware length");
        ok(Arrays.equals(Arrays.copyOf(sig, 16), fw), "firmware is signature prefix");
        byte[] shareBack = SaturdayProto.requireBytes(cf, 1);
        java.util.Map<Integer, Object> sf = SaturdayProto.parseFields(shareBack);
        eq(987654321L, SaturdayProto.requireVarint(sf, 1), "complete txn");
        eq("deadbeefcafe", new String(SaturdayProto.requireBytes(sf, 2), StandardCharsets.UTF_8), "complete nonce");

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

        // nonce determinism for a fixed tick
        eq(SaturdayProto.nonceFromTick(42L), SaturdayProto.nonceFromTick(42L), "nonce deterministic");
        ok(SaturdayProto.nonceFromTick(42L).matches("[0-9a-f]{1,16}"), "nonce is what the server accepts");

        System.out.println("SaturdayProto OK");
    }
}
