package dev.craftphone.voice;

import java.util.TreeMap;

/**
 * Reorders packets from one speaker and hides network jitter. Playback starts once TARGET packets are queued, then
 * one packet is taken every 20 ms. A gap yields LOST (decode with error correction or concealment); a long silence
 * resets the buffer so the next talk spurt starts fresh instead of drifting behind. Sequence numbers are 16-bit and wrap.
 */
public final class JitterBuffer {
    public static final byte[] LOST = new byte[0];
    static final int TARGET = 3;        // 60 ms of buffering
    static final int MAX = 25;          // 500 ms: beyond this we are too far behind; skip ahead
    static final int MAX_MISSES = 10;   // 200 ms of nothing: treat as end of a talk spurt

    private final TreeMap<Integer, byte[]> packets = new TreeMap<>(); // keyed by unwrapped sequence
    private boolean playing;
    private int next;          // unwrapped sequence expected next
    private int lastRaw = -1;  // last raw 16-bit sequence seen, for unwrapping
    private int base;          // unwrapped value of lastRaw
    private int misses;

    public synchronized void push(int seq16, byte[] payload) {
        int seq = unwrap(seq16 & 0xFFFF);
        if (playing && seq < next) return; // too late
        packets.put(seq, payload);
        if (packets.size() > MAX) { // fell behind: drop the oldest and jump forward
            while (packets.size() > TARGET) packets.pollFirstEntry();
            next = packets.firstKey();
        }
    }

    private int unwrap(int raw) {
        if (lastRaw < 0) { lastRaw = raw; base = raw; return raw; }
        int diff = (raw - lastRaw) & 0xFFFF;
        if (diff >= 0x8000) diff -= 0x10000; // older packet
        if (diff <= 0) return base + diff;   // late/duplicate: don't move the reference point
        base += diff;
        lastRaw = raw;
        return base;
    }

    /** Next packet to decode; LOST for a gap; null when not playing (silence). */
    public synchronized byte[] pull() {
        if (!playing) {
            if (packets.size() < TARGET) return null;
            playing = true;
            next = packets.firstKey();
            misses = 0;
        }
        byte[] p = packets.remove(next);
        if (p != null) { next++; misses = 0; return p; }
        if (packets.isEmpty()) {
            if (++misses > MAX_MISSES) playing = false;
            return misses <= 2 ? LOST : null; // conceal briefly, then fade to silence
        }
        next++;
        return LOST;
    }

    /** The packet after the one just reported LOST, if already here (used for Opus in-band error correction). */
    public synchronized byte[] peekNext() { return packets.get(next); }

    public synchronized boolean isPlaying() { return playing; }
    public synchronized int size() { return packets.size(); }
}
