package dev.craftphone.video;

import dev.onvoid.webrtc.media.FourCC;
import dev.onvoid.webrtc.media.video.VideoBufferConverter;
import dev.onvoid.webrtc.media.video.VideoFrame;
import dev.onvoid.webrtc.media.video.VideoFrameBuffer;

import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One video stream on its way to the screen. Decoded I420 frames are scaled (to at most what the screen shows) and
 * converted to RGBA on WebRTC's frame thread, then parked in a single "latest frame" slot. The render thread takes
 * the slot without waiting; older frames are simply replaced, so a slow game never builds up video delay.
 * Buffers move between the two threads through the slot and a free list, so each is owned by one thread at a time.
 */
public final class VideoFeed {
    /** Test runs set this to read the synthetic pattern's frame counter, and a content fingerprint, from received frames. */
    public static volatile boolean decodeTestPattern;
    public static final long STALL_NANOS = 1_000_000_000L;

    public record Frame(ByteBuffer rgba, int width, int height, long seq, long receivedNanos) {}

    private final AtomicReference<Frame> latest = new AtomicReference<>();
    private final ConcurrentLinkedQueue<ByteBuffer> free = new ConcurrentLinkedQueue<>();
    private volatile int maxWidth = 1280, maxHeight = 720;
    private volatile long frames, lastFrameNanos, seq;
    private volatile int sourceWidth, sourceHeight, patternCounter = -1, lastHash;
    private volatile long contentChanges;
    private final long[] times = new long[32];
    private int timeIdx;

    /** The renderer asks for at most this many pixels (it changes when going full-screen). */
    public void requestSize(int w, int h) { maxWidth = Math.max(64, w); maxHeight = Math.max(36, h); }

    /** Called on a WebRTC frame thread. The frame is only valid during the call. */
    public void accept(VideoFrame frame) {
        VideoFrameBuffer src = frame.buffer;
        int w = src.getWidth(), h = src.getHeight();
        if (frame.rotation == 90 || frame.rotation == 270) { int t = w; w = h; h = t; } // shortcut: rotation applied to size only; webcams on desktop report 0
        double s = Math.min(1.0, Math.min((double) maxWidth / w, (double) maxHeight / h));
        int tw = Math.max(2, (int) (w * s) & ~1), th = Math.max(2, (int) (h * s) & ~1);
        VideoFrameBuffer scaled = tw == src.getWidth() && th == src.getHeight() ? null : src.cropAndScale(0, 0, src.getWidth(), src.getHeight(), tw, th);
        try {
            ByteBuffer out = take(tw * th * 4);
            VideoBufferConverter.convertFromI420(scaled != null ? scaled : src, out, FourCC.ABGR); // ABGR in libyuv = R,G,B,A bytes
            long now = System.nanoTime();
            if (decodeTestPattern) {
                patternCounter = TestPattern.decodeRgba(out, tw, th);
                int hash = fingerprint(out, tw, th);
                if (hash != lastHash) contentChanges++;
                lastHash = hash;
            }
            synchronized (times) { times[timeIdx++ % times.length] = now; }
            sourceWidth = src.getWidth();
            sourceHeight = src.getHeight();
            lastFrameNanos = now;
            frames++;
            Frame old = latest.getAndSet(new Frame(out, tw, th, ++seq, now));
            if (old != null) free.offer(old.rgba());
        } catch (Exception e) {
            // a conversion failure drops this frame only
        } finally {
            if (scaled != null) scaled.release();
        }
    }

    private ByteBuffer take(int size) {
        ByteBuffer b;
        while ((b = free.poll()) != null) if (b.capacity() == size) { b.clear(); return b; }
        return ByteBuffer.allocateDirect(size);
    }

    /** Render thread: the newest unseen frame, or null. Hand it back with {@link #recycle} after copying. */
    public Frame poll() { return latest.getAndSet(null); }

    public void recycle(Frame f) { if (f != null && free.size() < 3) free.offer(f.rgba()); }

    public long frames() { return frames; }
    public int sourceWidth() { return sourceWidth; }
    public int sourceHeight() { return sourceHeight; }
    public int patternCounter() { return patternCounter; }
    /** Test probe: how many received frames differed from the previous one (a live camera's picture keeps changing). */
    public long contentChanges() { return contentChanges; }

    private static int fingerprint(ByteBuffer rgba, int w, int h) {
        int hash = 1;
        for (int i = 0; i < 64; i++) hash = hash * 31 + rgba.getInt((((i * 7919) % h) * w + (i * 104729) % w) * 4);
        return hash;
    }

    /** True once frames have arrived but none for a second: show "video paused", never the old picture as live. */
    public boolean stalled() { return frames > 0 && System.nanoTime() - lastFrameNanos > STALL_NANOS; }
    public long sinceLastFrameNanos() { return System.nanoTime() - lastFrameNanos; }
    public boolean live() { return frames > 0 && !stalled(); }

    /** Frames per second over the last ~32 frames, 0 when stalled. */
    public double fps() {
        if (!live()) return 0;
        synchronized (times) {
            int n = (int) Math.min(timeIdx, times.length);
            if (n < 2) return 0;
            long newest = times[(timeIdx - 1) % times.length], oldest = times[(timeIdx - n) % times.length];
            return newest == oldest ? 0 : (n - 1) * 1e9 / (newest - oldest);
        }
    }

    public void clear() { latest.set(null); free.clear(); frames = 0; patternCounter = -1; }
}
