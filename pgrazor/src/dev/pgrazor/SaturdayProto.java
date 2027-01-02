package dev.pgrazor;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * Saturday (Nintendo Switch postcard link) wire protocol, clean-room from the published
 * PROTOCOL.md of na-ji/pokemon-go-coin-bag (no code copied; that repo has no licence file):
 * hand-rolled protobuf (varint + length-delimited only) and RSA-2048 PKCS#1 v1.5 SHA-256
 * signing with the Switch accessory key. Pure Java, no Android types, so the host test in
 * pgrazor/test/SaturdayProtoTest.java can exercise it on a desktop JDK.
 *
 * <p>Used in-process: PGRazor intercepts the game's own SaturdayBleService
 * (shareData/shareCompletionData in, getShareAck/getShareComplete out) and plays the
 * Switch side here, so no second device and no live BLE link are involved.
 */
final class SaturdayProto {
    private SaturdayProto() {}

    // Switch accessory RSA key (protocol constant; the phone trusts this signature).
    private static final BigInteger RSA_MODULUS = new BigInteger(
            "00cf9edb2ab214b636f3a4ea63f76e82f2067b746563b37b68d01fcb5272c1307a222ab7d9ac5d8e909bc02"
            + "061b071059529431574cca75ad3f63997294accf1c35ed9d79b18f7da90eeff246e3ac806f57f40e4cbe421f"
            + "ded58669591be6a8948e630474622676c822a0482becf2c93ffbe153ae1a13292ac1713934959c7a6695d53d7c"
            + "faf8b7f001c222f7554a1a93309bca085ff3844fe37d1888e76f6d36b7a59f0bd3ce1be79583be1c3a60c7db39"
            + "6941d8d7a8a406d3202810d93e4fc59ef2bed02e1e27b68228f515f9c2c2c2a538641941279128337404b85d6e"
            + "356447a66bbcf53653d21f26761932f011c00e16c570fc82977ff209ad96f65ecf1d7", 16);
    private static final BigInteger RSA_PRIVATE_EXPONENT = new BigInteger(
            "495ee224dc79e54ad61f5995aa432b934c2724a30ff0c593ecb8cfa97b543a45"
            + "6efd99ab1af69503158777ea0de86308ab644198dd19e74730a4797ee62836e7"
            + "cc053fe457967f6ee886d1e10274ddc0b40fc2cb2afbb838c01cc08e98b41d7f"
            + "dd9902170ee16dbf320a160a483c80b0c803c8a323cc33790d4ea5a62e4c17ca"
            + "5163fa01d63d653429c309c6452c00f0e19fd8afa76d316f899790a53d9e2989"
            + "1ac5e992249475443526271a11ea5a68f803190a896d4efc5fa33dcad3e1f615"
            + "5e2531654757f737e15814d16f396eb25833c518fbeb53fcc39394510a79b07a"
            + "384fc26a0ef4f3524ba6062aebc06fa26bbe6fcaa1435304904498ed5c9a42c1", 16);
    private static final byte[] SHA256_DIGEST_INFO_PREFIX = hexToBytes("3031300d060960864801650304020105000420");
    static final int APPLICATION_ID_GATT_WIDTH = 69;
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

    private static BigInteger bytesToBigInt(byte[] bytes) {
        return bytes.length == 0 ? BigInteger.ZERO : new BigInteger(1, bytes);
    }

    private static byte[] bigIntToBytes(BigInteger value, int width) {
        if (value.signum() < 0) throw new IllegalArgumentException("negative");
        byte[] mag = value.toByteArray();
        int src = (mag.length > 1 && mag[0] == 0) ? 1 : 0;
        int len = mag.length - src;
        if (len > width) throw new IllegalArgumentException("too wide");
        byte[] out = new byte[width];
        System.arraycopy(mag, src, out, width - len, len);
        return out;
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

    /** SaturdayCompleteProto: share + RSA signature + first 16 bytes of it. */
    static byte[] encodeComplete(long transactionId, String nonce) {
        byte[] share = encodeShare(transactionId, nonce);
        byte[] sig = rsaSign(share);
        byte[] firmware = new byte[16];
        System.arraycopy(sig, 0, firmware, 0, 16);
        return concat(bytesField(1, share), bytesField(2, sig), bytesField(3, firmware));
    }

    /** RSA-2048 PKCS#1 v1.5 SHA-256, deterministic. */
    static byte[] rsaSign(byte[] message) {
        byte[] digest;
        try { digest = MessageDigest.getInstance("SHA-256").digest(message); }
        catch (Exception e) { throw new IllegalStateException(e); }
        int pad = 256 - 3 - SHA256_DIGEST_INFO_PREFIX.length - digest.length;
        if (pad < 8) throw new IllegalArgumentException("digest too long");
        byte[] ff = new byte[pad];
        java.util.Arrays.fill(ff, (byte) 0xff);
        byte[] encoded = concat(new byte[]{0x00, 0x01}, ff, new byte[]{0x00}, SHA256_DIGEST_INFO_PREFIX, digest);
        return bigIntToBytes(bytesToBigInt(encoded).modPow(RSA_PRIVATE_EXPONENT, RSA_MODULUS), 256);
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

    static byte[] applicationIdGattValue(String applicationId) {
        if (!applicationId.endsWith(APPLICATION_ID_SUFFIX)) throw new IllegalArgumentException("suffix");
        byte[] encoded = applicationId.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > APPLICATION_ID_GATT_WIDTH) throw new IllegalArgumentException("width");
        byte[] out = new byte[APPLICATION_ID_GATT_WIDTH];
        System.arraycopy(encoded, 0, out, 0, encoded.length);
        return out;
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

    static byte[] initialNonceGattValue(String nonce) {
        byte[] encoded = nonce.getBytes(StandardCharsets.UTF_8);
        for (byte b : encoded) if (b == 0) throw new IllegalArgumentException("nul");
        return concat(encoded, new byte[]{0});
    }

    static byte[] finalNonceGattValue(String nonce) {
        return nonce.getBytes(StandardCharsets.UTF_8);
    }

    static void validateSend(BleSend m, String expectedAppId, String expectedNonce) {
        if (!expectedAppId.equals(m.applicationId)) throw new IllegalArgumentException("appId mismatch");
        if (!expectedNonce.equals(m.nonce)) throw new IllegalArgumentException("nonce mismatch");
    }

    static void validateFinalize(BleFinalize m, String expectedAppId, String expectedNonce) {
        if (!expectedAppId.equals(m.applicationId)) throw new IllegalArgumentException("appId mismatch");
        if (!expectedNonce.equals(m.nonce)) throw new IllegalArgumentException("nonce mismatch");
    }

    /** True when {@code data} has field 1 (the prep payload); a truncated 20-byte chunk
     *  still parses field-by-field, so completeness is judged on the signature field. */
    static boolean isCompleteSend(byte[] data) {
        try {
            java.util.Map<Integer, Object> outer = parseFields(data);
            return outer.get(1) instanceof byte[] && outer.get(2) instanceof byte[]
                    && ((byte[]) outer.get(2)).length == 256;
        } catch (Throwable t) { return false; }
    }

    static boolean isCompleteFinalize(byte[] data) {
        try {
            java.util.Map<Integer, Object> outer = parseFields(data);
            return outer.get(1) instanceof byte[] && outer.get(2) instanceof byte[]
                    && ((byte[]) outer.get(2)).length == 256;
        } catch (Throwable t) { return false; }
    }
}
