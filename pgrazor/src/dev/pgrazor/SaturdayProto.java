package dev.pgrazor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * Saturday (Nintendo Switch postcard link) wire protocol, clean-room from the published
 * PROTOCOL.md of na-ji/pokemon-go-coin-bag (no code copied; that repo has no licence file):
 * hand-rolled protobuf (varint + length-delimited only). Pure Java, no Android types, so the
 * host test in pgrazor/test/SaturdayProtoTest.java can exercise it on a desktop JDK.
 *
 * <p>The Switch's RSA signature is not made here: the key stays on the PGRazor Live server,
 * which signs {@link #encodeShare} for Discord members with the Coin Bag module
 * ({@code POST /v1/modules/coinbag/sign}); this class only frames the result.
 */
final class SaturdayProto {
    private SaturdayProto() {}

    static final String APPLICATION_ID_SUFFIX = "+titan";
    private static final byte[] UUID_V5_NAMESPACE = hexToBytes("6ba7b8109dad11d180b400c04fd430c8");
    private static final SecureRandom RANDOM = new SecureRandom();

    // ---- byte helpers ----
    static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] out = new byte[n];
        int off = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, out, off, p.length); off += p.length; }
        return out;
    }

    static byte[] hexToBytes(String hex) {
        if ((hex.length() & 1) != 0) throw new IllegalArgumentException("odd hex length");
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("bad hex");
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    static String bytesToHex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            out[i * 2] = digits[(bytes[i] >> 4) & 0xf];
            out[i * 2 + 1] = digits[bytes[i] & 0xf];
        }
        return new String(out);
    }

    // ---- protobuf primitives (wire types 0 and 2 only) ----
    static byte[] encodeVarint(long value) {
        List<Byte> out = new ArrayList<>();
        long v = value;
        while (true) {
            int septet = (int) (v & 0x7fL);
            v >>>= 7;
            if (v != 0) out.add((byte) (septet | 0x80));
            else { out.add((byte) septet); break; }
        }
        byte[] r = new byte[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    static final class Varint {
        final long value; final int offset;
        Varint(long v, int o) { value = v; offset = o; }
    }

    static Varint decodeVarint(byte[] data, int offset) {
        long value = 0;
        int shift = 0;
        int i = offset;
        while (i < data.length && shift < 70) {
            int octet = data[i] & 0xff;
            i++;
            value |= ((long) (octet & 0x7f)) << shift;
            if ((octet & 0x80) == 0) return new Varint(value, i);
            shift += 7;
        }
        throw new IllegalArgumentException("truncated varint");
    }

    static byte[] bytesField(int number, byte[] value) {
        return concat(encodeVarint(((number << 3) | 2L)), encodeVarint(value.length), value);
    }

    static byte[] stringField(int number, String value) {
        return bytesField(number, value.getBytes(StandardCharsets.UTF_8));
    }

    static byte[] varintField(int number, long value) {
        return concat(encodeVarint(((number << 3) & 0xffffffffL)), encodeVarint(value));
    }

    /** tag -> (wireType==0 ? Long : byte[]) */
    static java.util.Map<Integer, Object> parseFields(byte[] data) {
        java.util.Map<Integer, Object> fields = new java.util.LinkedHashMap<>();
        int offset = 0;
        while (offset < data.length) {
            Varint tag = decodeVarint(data, offset);
            offset = tag.offset;
            int number = (int) (tag.value >>> 3);
            int wire = (int) (tag.value & 7L);
            if (number == 0) throw new IllegalArgumentException("field zero");
            if (wire == 0) {
                Varint v = decodeVarint(data, offset);
                fields.put(number, v.value);
                offset = v.offset;
            } else if (wire == 2) {
                Varint len = decodeVarint(data, offset);
                offset = len.offset;
                if (len.value < 0 || len.value > Integer.MAX_VALUE) throw new IllegalArgumentException("bad length");
                long end = (long) offset + len.value;
                if (end > data.length) throw new IllegalArgumentException("truncated field");
                byte[] copy = new byte[(int) len.value];
                System.arraycopy(data, offset, copy, 0, copy.length);
                fields.put(number, copy);
                offset += copy.length;
            } else {
                throw new IllegalArgumentException("unsupported wire type " + wire);
            }
        }
        return fields;
    }

    static byte[] requireBytes(java.util.Map<Integer, Object> fields, int number) {
        Object v = fields.get(number);
        if (!(v instanceof byte[])) throw new IllegalArgumentException("field " + number + " not bytes");
        return (byte[]) v;
    }

    static long requireVarint(java.util.Map<Integer, Object> fields, int number) {
        Object v = fields.get(number);
        if (!(v instanceof Long)) throw new IllegalArgumentException("field " + number + " not varint");
        return (Long) v;
    }

    /** Tolerant readers: protobuf default value when the field is absent (proto3 semantics).
     *  Keeps a future game build that omits a zero/enum field from breaking the exchange. */
    static byte[] optBytes(java.util.Map<Integer, Object> fields, int number) {
        Object v = fields.get(number);
        return v instanceof byte[] ? (byte[]) v : new byte[0];
    }

    static long optVarint(java.util.Map<Integer, Object> fields, int number) {
        Object v = fields.get(number);
        return v instanceof Long ? (Long) v : 0L;
    }

    static String optString(java.util.Map<Integer, Object> fields, int number, String fallback) {
        Object v = fields.get(number);
        return v instanceof byte[] ? new String((byte[]) v, StandardCharsets.UTF_8) : fallback;
    }

    // ---- Saturday messages ----
    static final class BleSend {
        long data; long transactionId; String applicationId; String nonce; byte[] serverSignature;
    }

    static final class BleFinalize {
        String nonce; String applicationId; byte[] serverSignature;
    }

    static BleSend decodeSend(byte[] data) {
        java.util.Map<Integer, Object> outer = parseFields(data);
        java.util.Map<Integer, Object> prep = parseFields(requireBytes(outer, 1));
        BleSend s = new BleSend();
        s.data = optVarint(prep, 1);
        s.transactionId = optVarint(prep, 2);
        s.applicationId = optString(prep, 3, "");
        s.nonce = optString(prep, 4, "");
        s.serverSignature = optBytes(outer, 2);
        return s;
    }

    static BleFinalize decodeFinalize(byte[] data) {
        java.util.Map<Integer, Object> outer = parseFields(data);
        java.util.Map<Integer, Object> complete = parseFields(requireBytes(outer, 1));
        BleFinalize f = new BleFinalize();
        f.nonce = optString(complete, 1, "");
        f.applicationId = optString(complete, 2, "");
        f.serverSignature = optBytes(outer, 2);
        return f;
    }

    static byte[] encodeShare(long transactionId, String nonce) {
        return concat(varintField(1, transactionId), stringField(2, nonce));
    }

    /** SaturdayCompleteProto: share + the server's 256-byte RSA signature + its first 16 bytes. */
    static byte[] encodeComplete(long transactionId, String nonce, byte[] sig) {
        if (sig == null || sig.length != 256) throw new IllegalArgumentException("signature length");
        byte[] share = encodeShare(transactionId, nonce);
        byte[] firmware = new byte[16];
        System.arraycopy(sig, 0, firmware, 0, 16);
        return concat(bytesField(1, share), bytesField(2, sig), bytesField(3, firmware));
    }

    // ---- applicationId / nonce ----
    static String generateApplicationId() {
        byte[] name = new byte[16];
        RANDOM.nextBytes(name);
        return applicationIdFromRandom(name);
    }

    static String applicationIdFromRandom(byte[] name16) {
        byte[] hash;
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(UUID_V5_NAMESPACE);
            hash = sha1.digest(name16);
        } catch (Exception e) { throw new IllegalStateException(e); }
        hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
        hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
        String hex = bytesToHex(java.util.Arrays.copyOf(hash, 16));
        return hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16)
                + "-" + hex.substring(16, 20) + "-" + hex.substring(20, 32) + APPLICATION_ID_SUFFIX;
    }

    /** FNV-1a 64 over the 8 little-endian bytes of a tick, hex without padding. */
    static String nonceFromTick(long tick) {
        long value = 0xcbf29ce484222645L;
        for (int i = 0; i < 8; i++) {
            value ^= ((tick >>> (8 * i)) & 0xffL);
            value *= 0x100000001b3L;
        }
        return Long.toHexString(value);
    }

    static String randomNonce() {
        return nonceFromTick(RANDOM.nextLong());
    }

    static void validateSend(BleSend m, String expectedAppId, String expectedNonce) {
        if (!expectedAppId.equals(m.applicationId)) throw new IllegalArgumentException("appId mismatch");
        if (!expectedNonce.equals(m.nonce)) throw new IllegalArgumentException("nonce mismatch");
    }

    static void validateFinalize(BleFinalize m, String expectedAppId, String expectedNonce) {
        if (!expectedAppId.equals(m.applicationId)) throw new IllegalArgumentException("appId mismatch");
        if (!expectedNonce.equals(m.nonce)) throw new IllegalArgumentException("nonce mismatch");
    }
}
