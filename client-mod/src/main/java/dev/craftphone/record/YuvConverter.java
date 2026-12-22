package dev.craftphone.record;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * GPU readback (RGBA8, rows bottom-up) to I420 (BT.709, limited range, rows top-down), split over worker threads.
 * Sending 1.5 bytes per pixel instead of 4 is what lets 3840x2160 at 60 fps fit through the pipe to FFmpeg
 * (measured on this machine: RGBA tops out near 43 fps, I420 runs at 100 fps). The source may differ in size from
 * the output (window resized mid-recording); it is then resampled to the fixed output size.
 */
public final class YuvConverter implements AutoCloseable {
    public record Mask(int x, int y, int w, int h) {} // output pixels, top-left origin

    private final int w, h, threads;
    private final byte[] out;
    private final ExecutorService pool;

    public YuvConverter(int width, int height, int threads) {
        if ((width & 1) != 0 || (height & 1) != 0) throw new IllegalArgumentException("I420 needs even sizes: " + width + "x" + height);
        this.w = width;
        this.h = height;
        this.threads = Math.max(1, threads);
        this.out = new byte[w * h * 3 / 2];
        this.pool = this.threads == 1 ? null : Executors.newFixedThreadPool(this.threads, r -> {
            Thread t = new Thread(r, "CraftPhone-RecYuv");
            t.setDaemon(true);
            return t;
        });
    }

    public byte[] frame() { return out; }

    /** A black frame (Y=16, U=V=128): phone closed, other app, no call video. */
    public byte[] black() {
        java.util.Arrays.fill(out, 0, w * h, (byte) 16);
        java.util.Arrays.fill(out, w * h, out.length, (byte) 128);
        return out;
    }

    /** Converts src (srcW x srcH RGBA, bottom-up, tightly packed) into the reusable output array. */
    public byte[] convert(ByteBuffer src, int srcW, int srcH, List<Mask> masks) throws Exception {
        ByteBuffer le = src.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int pairs = h / 2;
        if (pool == null) rows(le, srcW, srcH, 0, pairs);
        else {
            Future<?>[] parts = new Future<?>[threads];
            for (int i = 0; i < threads; i++) {
                int from = pairs * i / threads, to = pairs * (i + 1) / threads;
                parts[i] = pool.submit(() -> rows(le, srcW, srcH, from, to));
            }
            for (Future<?> f : parts) f.get();
        }
        for (Mask m : masks) fill(m);
        return out;
    }

    private void rows(ByteBuffer src, int srcW, int srcH, int fromPair, int toPair) {
        boolean same = srcW == w && srcH == h;
        int uOff = w * h, vOff = uOff + (w / 2) * (h / 2), cw = w / 2;
        for (int py = fromPair; py < toPair; py++) {
            int y0 = py * 2;
            int s0 = row(same, y0, srcH), s1 = row(same, y0 + 1, srcH);
            for (int x = 0; x < w; x += 2) {
                int sx0 = same ? x : (int) ((long) x * srcW / w), sx1 = same ? x + 1 : (int) ((long) (x + 1) * srcW / w);
                int a = src.getInt((s0 * srcW + sx0) * 4), b = src.getInt((s0 * srcW + sx1) * 4);
                int c = src.getInt((s1 * srcW + sx0) * 4), d = src.getInt((s1 * srcW + sx1) * 4);
                out[y0 * w + x] = luma(a);
                out[y0 * w + x + 1] = luma(b);
                out[(y0 + 1) * w + x] = luma(c);
                out[(y0 + 1) * w + x + 1] = luma(d);
                int r = (a & 0xFF) + (b & 0xFF) + (c & 0xFF) + (d & 0xFF);
                int g = ((a >> 8) & 0xFF) + ((b >> 8) & 0xFF) + ((c >> 8) & 0xFF) + ((d >> 8) & 0xFF);
                int bl = ((a >> 16) & 0xFF) + ((b >> 16) & 0xFF) + ((c >> 16) & 0xFF) + ((d >> 16) & 0xFF);
                int ci = py * cw + x / 2;
                out[uOff + ci] = (byte) ((((-26 * r - 87 * g + 112 * bl) >> 2) + 128 * 256 + 128) >> 8);
                out[vOff + ci] = (byte) ((((112 * r - 102 * g - 10 * bl) >> 2) + 128 * 256 + 128) >> 8);
            }
        }
    }

    /** Source row (bottom-up storage) for output row y (top-down). */
    private int row(boolean same, int y, int srcH) {
        int sy = same ? y : (int) ((long) y * srcH / h);
        return srcH - 1 - sy;
    }

    private static byte luma(int p) {
        int r = p & 0xFF, g = (p >> 8) & 0xFF, b = (p >> 16) & 0xFF;
        return (byte) (((47 * r + 157 * g + 16 * b + 128) >> 8) + 16);
    }

    private void fill(Mask m) {
        int x0 = Math.max(0, m.x()) & ~1, y0 = Math.max(0, m.y()) & ~1;
        int x1 = Math.min(w, m.x() + m.w() + 1) & ~1, y1 = Math.min(h, m.y() + m.h() + 1) & ~1;
        if (x1 <= x0 || y1 <= y0) return;
        int uOff = w * h, vOff = uOff + (w / 2) * (h / 2), cw = w / 2;
        for (int y = y0; y < y1; y++) java.util.Arrays.fill(out, y * w + x0, y * w + x1, (byte) 16);
        for (int y = y0 / 2; y < y1 / 2; y++) {
            java.util.Arrays.fill(out, uOff + y * cw + x0 / 2, uOff + y * cw + x1 / 2, (byte) 128);
            java.util.Arrays.fill(out, vOff + y * cw + x0 / 2, vOff + y * cw + x1 / 2, (byte) 128);
        }
    }

    @Override public void close() { if (pool != null) pool.shutdownNow(); }
}
