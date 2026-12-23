package dev.craftphone.e2ee;

import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.generators.HKDFBytesGenerator;
import org.bouncycastle.crypto.params.HKDFParameters;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** Media frame encryption from RFC 9605, cipher suite AES_128_GCM_SHA256_128. One instance is one key id. */
final class SFrame {
    record Header(long kid, long ctr, int length) {}

    static final int KEY = 16;
    private static final short SUITE = 4;
    private final long kid;
    private final byte[] key, salt;

    SFrame(byte[] baseKey, long kid) {
        this.kid = kid;
        this.key = derive(baseKey, "SFrame 1.0 Secret key ", kid, KEY);
        this.salt = derive(baseKey, "SFrame 1.0 Secret salt ", kid, Aes.NONCE);
    }

    private static byte[] derive(byte[] baseKey, String label, long kid, int length) {
        byte[] l = label.getBytes(StandardCharsets.US_ASCII);
        HKDFBytesGenerator hkdf = new HKDFBytesGenerator(new SHA256Digest());
        hkdf.init(new HKDFParameters(baseKey, null, ByteBuffer.allocate(l.length + 10).put(l).putLong(kid).putShort(SUITE).array()));
        byte[] out = new byte[length];
        hkdf.generateBytes(out, 0, length);
        return out;
    }

    /** The caller passes every counter value once. */
    byte[] seal(long ctr, byte[] metadata, byte[] plain) {
        byte[] h = encode(kid, ctr);
        return join(h, Aes.seal(key, nonce(ctr), join(h, metadata), plain));
    }

    byte[] open(Header h, byte[] metadata, byte[] frame) {
        return Aes.open(key, nonce(h.ctr), join(java.util.Arrays.copyOf(frame, h.length), metadata), frame, h.length);
    }

    private byte[] nonce(long ctr) {
        byte[] n = ByteBuffer.allocate(Aes.NONCE).putInt(0).putLong(ctr).array();
        for (int i = 0; i < n.length; i++) n[i] ^= salt[i];
        return n;
    }

    static byte[] encode(long kid, long ctr) {
        int k = size(kid), c = size(ctr);
        ByteBuffer b = ByteBuffer.allocate(1 + k + c);
        b.put((byte) (config(kid, k) << 4 | config(ctr, c)));
        for (int i = k - 1; i >= 0; i--) b.put((byte) (kid >>> 8 * i));
        for (int i = c - 1; i >= 0; i--) b.put((byte) (ctr >>> 8 * i));
        return b.array();
    }

    // Values 0-7 fit in the first byte; others take 1-8 bytes of their own.
    private static int size(long v) { return v >= 0 && v < 8 ? 0 : (71 - Long.numberOfLeadingZeros(v)) / 8; }
    private static int config(long v, int size) { return size == 0 ? (int) v : 8 | size - 1; }

    static Header header(byte[] frame) {
        try {
            ByteBuffer b = ByteBuffer.wrap(frame);
            int config = b.get() & 0xFF;
            return new Header(value(b, config >> 4), value(b, config & 15), b.position());
        } catch (java.nio.BufferUnderflowException e) {
            throw new E2eeException("The frame is too short");
        }
    }

    private static long value(ByteBuffer b, int config) {
        if (config < 8) return config;
        long v = 0;
        for (int i = config - 7; i > 0; i--) v = v << 8 | b.get() & 0xFF;
        return v;
    }

    private static byte[] join(byte[] a, byte[] b) { return ByteBuffer.allocate(a.length + b.length).put(a).put(b).array(); }
}
