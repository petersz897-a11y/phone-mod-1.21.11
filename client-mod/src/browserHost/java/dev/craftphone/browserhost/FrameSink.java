package dev.craftphone.browserhost;

import org.cef.browser.CraftOsrBrowser;

import java.awt.Rectangle;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Writes the visible tab's frames into a file both processes map. Layout (little endian): int seq, int tab, int width,
 * int height, then RGBA pixels from byte 64. The sequence number is written last; Minecraft re-reads it after copying.
 */
final class FrameSink {
    static final int HEADER = 64, MAX_W = 1920, MAX_H = 1200;

    private final MappedByteBuffer map;
    private final IntBuffer pixels;
    private int seq, mainW, mainH;
    private int[] popup = new int[0];
    private int popupW, popupH;

    FrameSink(Path file) throws IOException {
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            map = ch.map(FileChannel.MapMode.READ_WRITE, 0, HEADER + (long) MAX_W * MAX_H * 4);
        }
        map.order(ByteOrder.LITTLE_ENDIAN);
        pixels = map.slice(HEADER, MAX_W * MAX_H * 4).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
    }

    /** One CEF paint for the visible tab. Swaps BGRA to RGBA so Minecraft can upload the bytes as they are. */
    synchronized void paint(int tab, CraftOsrBrowser b, boolean isPopup, ByteBuffer bgra, int w, int h) {
        if (w > MAX_W || h > MAX_H || w <= 0 || h <= 0) return;
        IntBuffer src = bgra.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        if (isPopup) {
            if (popup.length < w * h) popup = new int[w * h];
            src.get(0, popup, 0, w * h);
            popupW = w; popupH = h;
        } else {
            for (int i = 0, n = w * h; i < n; i++) pixels.put(i, swap(src.get(i)));
            mainW = w; mainH = h;
        }
        if (b.popupShown() && popupW > 0) blitPopup(b.popupRect());
        map.putInt(4, tab).putInt(8, mainW).putInt(12, mainH);
        map.putInt(0, ++seq);
    }

    private void blitPopup(Rectangle r) {
        for (int y = 0; y < popupH; y++) {
            int ty = r.y + y;
            if (ty < 0 || ty >= mainH) continue;
            for (int x = 0; x < popupW; x++) {
                int tx = r.x + x;
                if (tx >= 0 && tx < mainW) pixels.put(ty * mainW + tx, swap(popup[y * popupW + x]));
            }
        }
    }

    private static int swap(int p) { return (p & 0xFF00FF00) | ((p >>> 16) & 0xFF) | ((p & 0xFF) << 16); }
}
