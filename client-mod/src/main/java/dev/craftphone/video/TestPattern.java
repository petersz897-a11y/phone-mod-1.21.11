package dev.craftphone.video;

import java.nio.ByteBuffer;

/**
 * Synthetic moving test pattern for automated liveness checks (never used as a stand-in for a real camera in the
 * product). Each frame carries a 16-bit frame counter as big black/white blocks in the top row, framed by a fixed
 * marker so a decoder can tell a real pattern from noise, plus a vertical bar that moves every frame.
 * Blocks are relative to the frame size, so the counter survives scaling and lossy coding.
 */
public final class TestPattern {
    static final int MARKER = 0b1011, BITS = 4 + 16 + 4; // marker, counter, checksum
    private TestPattern() {}

    static int checksum(int counter) { return (counter ^ (counter >> 4) ^ (counter >> 8) ^ (counter >> 12)) & 0xF; }

    static int word(int counter) { return (MARKER << 20) | ((counter & 0xFFFF) << 4) | checksum(counter & 0xFFFF); }

    /** Fills planar Y/U/V (I420) buffers with the pattern for this counter. */
    public static void fillI420(ByteBuffer y, int strideY, ByteBuffer u, int strideU, ByteBuffer v, int strideV, int w, int h, int counter) {
        int block = Math.max(4, w / (BITS + 2)), bar = Math.max(4, w / 32), barX = (counter * Math.max(2, w / 120)) % Math.max(1, w - bar);
        int bits = word(counter);
        byte[] row = new byte[w];
        for (int py = 0; py < h; py++) {
            boolean codeRow = py >= block / 2 && py < block / 2 + block;
            for (int px = 0; px < w; px++) {
                int val = 40 + (px * 120 / Math.max(1, w)) + (py * 60 / Math.max(1, h)); // gentle gradient background
                if (px >= barX && px < barX + bar) val = 220;
                if (codeRow) {
                    int i = px / block - 1;
                    if (i >= 0 && i < BITS) val = ((bits >> (BITS - 1 - i)) & 1) != 0 ? 235 : 16;
                }
                row[px] = (byte) val;
            }
            y.put(py * strideY, row, 0, w);
        }
        int cw = (w + 1) / 2, ch = (h + 1) / 2;
        byte[] ur = new byte[cw], vr = new byte[cw];
        for (int py = 0; py < ch; py++) {
            for (int px = 0; px < cw; px++) {
                boolean code = py * 2 >= block / 2 && py * 2 < block / 2 + block;
                ur[px] = (byte) (code ? 128 : 128 + ((counter + px) & 31) - 16);
                vr[px] = (byte) (code ? 128 : 128 + ((counter + py) & 31) - 16);
            }
            u.put(py * strideU, ur, 0, cw);
            v.put(py * strideV, vr, 0, cw);
        }
    }

    /** Reads the counter from RGBA pixels (R,G,B,A bytes, as decoded for the screen); -1 if no valid pattern is visible. */
    public static int decodeRgba(ByteBuffer rgba, int w, int h) {
        int block = Math.max(4, w / (BITS + 2));
        if (block / 2 + block >= h) return -1;
        int y = block / 2 + block / 2, bits = 0;
        for (int i = 0; i < BITS; i++) {
            int x = (i + 1) * block + block / 2, o = (y * w + x) * 4;
            int luma = ((rgba.get(o) & 0xFF) * 3 + (rgba.get(o + 1) & 0xFF) * 6 + (rgba.get(o + 2) & 0xFF)) / 10;
            bits = (bits << 1) | (luma > 128 ? 1 : 0);
        }
        int counter = (bits >> 4) & 0xFFFF;
        return (bits >>> 20) == MARKER && (bits & 0xF) == checksum(counter) ? counter : -1;
    }
}
