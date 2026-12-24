package dev.craftphone.e2ee;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Encrypts a call's audio frames (RFC 9605) for one audio session. The key id holds the epoch (8 bits), the sender's
 * leaf (16 bits) and 40 random bits chosen at every start and key change, so the counter can begin at zero each time
 * without ever repeating a nonce. The relay only sees the sender, a position and ciphertext.
 */
public final class CallCrypto {
    static final long KEEP_PREVIOUS_MS = 10_000; // frames sent just before a key change are still on their way
    private static final int WINDOW = 64, MAX_STREAMS = 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** What has been received under one key id. */
    private static final class Stream {
        final SFrame key;
        long highest = -1, seen; // bit i of seen: highest - i was received
        Stream(SFrame key) { this.key = key; }
        boolean fresh(long ctr) { return ctr >= 0 && (ctr > highest || highest - ctr < WINDOW && (seen >>> (highest - ctr) & 1) == 0); }
        void mark(long ctr) {
            if (ctr > highest) { seen = ctr - highest >= WINDOW ? 1 : seen << (ctr - highest) | 1; highest = ctr; }
            else seen |= 1L << (highest - ctr);
        }
    }
    private record Epoch(CallKeys keys, Map<Long, Stream> streams) {}

    private final LongSupplier clock;
    private Epoch current, previous;
    private long previousUntil, counter, keyId;
    private SFrame sending;

    public CallCrypto() { this(System::currentTimeMillis); }
    CallCrypto(LongSupplier clock) { this.clock = clock; }

    /** New keys after the group changed. */
    public synchronized void update(CallKeys k) {
        if (current != null && current.keys.group.equals(k.group) && current.keys.epoch == k.epoch) return;
        previous = current;
        previousUntil = clock.getAsLong() + KEEP_PREVIOUS_MS;
        current = new Epoch(k, new HashMap<>());
        counter = 0;
        renew();
    }

    /** A new random key id, also after a reconnect. The counter goes on there, so not even two equal ids could repeat a nonce. */
    public synchronized void renew() {
        if (current == null) return;
        CallKeys k = current.keys;
        keyId = (RANDOM.nextLong() & 0xFFFFFFFFFFL) << 24 | (long) k.myLeaf << 8 | k.epoch & 0xFF;
        sending = new SFrame(k.audioKey, keyId);
    }

    /** The key id in our frames; the relay sees it too. */
    public synchronized long keyId() { return keyId; }

    /** The keys may not be used any more (someone's safety number changed, or we are no longer in the group). */
    public synchronized void clear() { current = previous = null; sending = null; }

    public synchronized boolean ready() { return current != null; }

    /** The encrypted frame, or null while there are no keys: audio is then not sent at all. */
    public synchronized byte[] seal(int seq, byte[] opus) { return sending == null ? null : sending.seal(counter++, position(seq), opus); }

    /** The Opus packet, or null when the frame is forged, replayed, not from this user or made with keys we don't have. */
    public synchronized byte[] open(long fromUser, int seq, byte[] frame) {
        if (current == null) return null;
        try {
            SFrame.Header h = SFrame.header(frame);
            byte[] opus = open(current, h, fromUser, seq, frame);
            // Someone removed since then is no longer heard, even with the old keys.
            return opus != null || previous == null || clock.getAsLong() > previousUntil || !current.keys.has(fromUser) ? opus : open(previous, h, fromUser, seq, frame);
        } catch (E2eeException e) {
            return null;
        }
    }

    private static byte[] open(Epoch e, SFrame.Header h, long fromUser, int seq, byte[] frame) {
        MlsGroup.Member m = e.keys.member((int) (h.kid() >>> 8 & 0xFFFF));
        if ((h.kid() & 0xFF) != (e.keys.epoch & 0xFF) || m == null || m.userId() != fromUser) return null;
        Stream s = e.streams.get(h.kid());
        boolean first = s == null;
        if (first) {
            if (e.streams.size() >= MAX_STREAMS) return null;
            s = new Stream(new SFrame(e.keys.audioKey, h.kid()));
        }
        if (!s.fresh(h.ctr())) return null;
        byte[] opus;
        try { opus = s.key.open(h, position(seq), frame); } catch (E2eeException bad) { return null; }
        s.mark(h.ctr());
        if (first) e.streams.put(h.kid(), s); // only real frames may take up memory
        return opus;
    }

    private static byte[] position(int seq) { return new byte[]{(byte) (seq >> 8), (byte) seq}; }
}
