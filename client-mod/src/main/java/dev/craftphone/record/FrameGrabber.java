package dev.craftphone.record;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.CameraFeed;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.video.FullScreenVideo;
import dev.craftphone.video.VideoCallView;
import net.minecraft.client.MinecraftClient;

import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Render-thread side of recording. Called once per frame after everything (world, HUD, screens, the live phone
 * screen) is drawn and before the frame is shown. It never waits for the GPU:
 * <ol>
 *   <li>{@code copyTextureToBuffer} queues a copy of the frame (or a crop of it) into one of {@link Recorder#QUEUE}
 *       readback buffers and registers a fence;</li>
 *   <li>Minecraft runs the callback in a later frame once that fence has passed, so mapping the buffer doesn't stall;</li>
 *   <li>the mapped memory goes to the writer thread, which converts it and releases the buffer; the next frame here
 *       unmaps it. When every buffer is busy the picture is dropped and counted.</li>
 * </ol>
 * Only the game's own framebuffers are read, so nothing outside the game window can be captured.
 */
public final class FrameGrabber {
    private static final int FREE = 0, COPYING = 1, MAPPED = 2, RELEASED = 3;

    private static final class Slot {
        GpuBuffer buffer;
        //? if >=1.21.6
        GpuBuffer.MappedView view;
        //? else
        //- GpuBuffer.ReadView view;
        //? end
        volatile int state = FREE;
    }

    /** What to read: a texture and a rectangle in pixels (top-left origin). */
    public record Source(GpuTexture texture, int x, int y, int w, int h, List<YuvConverter.Mask> masks) {}

    private static final Slot[] slots = new Slot[Recorder.QUEUE];
    private static long idleSince;
    private static long frames;

    static { for (int i = 0; i < slots.length; i++) slots[i] = new Slot(); }

    private FrameGrabber() {}

    /** Every frame the game has rendered (for FPS comparisons with and without recording). */
    public static long frames() { return frames; }

    public static void onFrameRendered(MinecraftClient mc) {
        frames++;
        //? if <1.21.5
        //- dev.craftphone.compat.GlDevice.getDevice().poll();
        //? end
        reclaim();
        Recorder r = Recorder.active();
        if (r == null) { freeWhenIdle(); return; }
        idleSince = 0;
        if (!r.wantFrame()) return;
        long t = r.clockNanos();
        Source src = source(mc, RecordingStudio.settings(), r.session().mode());
        if (src == null) { r.submit(new Recorder.Frame(null, 0, 0, t, List.of(), () -> { })); return; }
        if (!copy(src, t, r::submit)) r.dropCapture();
    }

    /** A photo: the texture as it is now, handed over as an image (null when that fails) on a background thread. False when no buffer is free. */
    public static boolean photo(GpuTexture tex, Consumer<BufferedImage> to) {
        idleSince = 0;
        return copy(new Source(tex, 0, 0, tex.getWidth(0), tex.getHeight(0), List.of()), 0, f -> CompletableFuture.runAsync(() -> {
            BufferedImage image = null;
            try { image = image(f.data(), f.w(), f.h()); } catch (RuntimeException | OutOfMemoryError e) { LoggerFactory.getLogger("PhoneOS").warn("[PhoneOS] Photo not read", e); } finally { f.release().run(); }
            to.accept(image);
        }));
    }

    /** RGBA with the bottom row first, as OpenGL has it. */
    static BufferedImage image(ByteBuffer rgba, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            int at = (h - 1 - y) * w * 4;
            for (int x = 0; x < w; x++, at += 4) row[x] = (rgba.get(at) & 255) << 16 | (rgba.get(at + 1) & 255) << 8 | rgba.get(at + 2) & 255;
            out.setRGB(0, y, w, 1, row, 0, w);
        }
        return out;
    }

    /** Queues a copy; the pixels go to {@code to} in a later frame, which must release them. False when no buffer is free. */
    private static boolean copy(Source src, long t, Consumer<Recorder.Frame> to) {
        Slot slot = null;
        for (Slot sl : slots) if (sl.state == FREE) { slot = sl; break; }
        if (slot == null) return false;
        GpuTexture tex = src.texture();
        long need = (long) tex.getWidth(0) * tex.getHeight(0) * tex.getFormat().pixelSize(); // the copy checks the full texture size
        if (slot.buffer == null || slot.buffer.isClosed() || slot.buffer.size() < need) {
            if (slot.buffer != null) slot.buffer.close();
            //? if >=1.21.11
            slot.buffer = RenderSystem.getDevice().createBuffer(() -> "PhoneOS recording readback", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_HINT_CLIENT_STORAGE, need);
            //? elif >=1.21.6
            //- slot.buffer = RenderSystem.getDevice().createBuffer(() -> "PhoneOS recording readback", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_HINT_CLIENT_STORAGE, Math.toIntExact(need));
            //? else
            //- slot.buffer = RenderSystem.getDevice().createBuffer(() -> "PhoneOS recording readback", com.mojang.blaze3d.buffers.BufferType.PIXEL_PACK, com.mojang.blaze3d.buffers.BufferUsage.STREAM_READ, Math.toIntExact(need));
            //? end
        }
        Slot s = slot;
        s.state = COPYING;
        CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
        int glY = tex.getHeight(0) - (src.y() + src.h()); // GL rows start at the bottom
        try {
            enc.copyTextureToBuffer(tex, s.buffer, 0, () -> copied(s, to, t, src), 0, src.x(), glY, src.w(), src.h());
            return true;
        } catch (RuntimeException e) {
            s.state = FREE;
            return false;
        }
    }

    /** Runs on the render thread once the copy's fence has passed (no stall). */
    private static void copied(Slot s, Consumer<Recorder.Frame> to, long t, Source src) {
        if (s.buffer == null || s.buffer.isClosed()) { s.state = FREE; return; }
        //? if >=1.21.6
        s.view = RenderSystem.getDevice().createCommandEncoder().mapBuffer(s.buffer, true, false);
        //? else
        //- s.view = RenderSystem.getDevice().createCommandEncoder().readBuffer(s.buffer);
        //? end
        //? if =1.21.5
        //- bind(null);
        //? end
        s.state = MAPPED;
        to.accept(new Recorder.Frame(s.view.data(), src.w(), src.h(), t, src.masks(), () -> s.state = RELEASED));
    }

    private static void reclaim() {
        for (Slot s : slots) {
            if (s.state == RELEASED) {
                //? if =1.21.5
                //- bind(s.buffer);
                //- if (s.view != null) s.view.close();
                //- bind(null);
                //? else
                if (s.view != null) s.view.close();
                //? end
                s.view = null;
                s.state = FREE;
            }
        }
    }

    //? if =1.21.5
    //- private static void bind(GpuBuffer b) {
    //- com.mojang.blaze3d.opengl.GlStateManager._glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, b == null ? 0 : ((dev.craftphone.mixin.old.GlGpuBufferAccessor) b).craftphone$id());
    //- }
    //? end

    private static void freeWhenIdle() {
        long now = System.currentTimeMillis();
        if (idleSince == 0) { idleSince = now; return; }
        if (now - idleSince < 2000) return;
        for (Slot s : slots) {
            if (s.state == FREE && s.buffer != null) { s.buffer.close(); s.buffer = null; } // 33 MB each at 4K: give them back
        }
    }

    // ---- what to capture ----

    /** The source for a mode right now, or null for a black frame (phone closed, another app, no call video). */
    public static Source source(MinecraftClient mc, RecordingSettings set, String mode) {
        int k = mc.getWindow().getScaleFactor();
        GpuTexture main = mc.getFramebuffer().getColorAttachment();
        if (main == null) return null;
        return switch (mode) {
            case "PHONE" -> phone(mc, set, main, k);
            case "CALL" -> call(mc, set, main, k);
            case "CAMERA" -> camera();
            default -> new Source(main, 0, 0, main.getWidth(0), main.getHeight(0), windowMasks(set, k, 0, 0));
        };
    }

    private static Source camera() {
        var fb = CameraFeed.picture();
        if (fb == null) return null;
        GpuTexture tex = fb.getColorAttachment();
        return new Source(tex, 0, 0, fb.textureWidth, fb.textureHeight, List.of());
    }

    private static Source phone(MinecraftClient mc, RecordingSettings set, GpuTexture main, int k) {
        if (set.onlySelectedApp && !set.selectedApp.equals(PhoneOS.get().currentId())) return null;
        // The 3D phone: read the live screen's own texture (exact UI pixels, no world, no perspective, no hand bob).
        if (LiveScreen.physical() && LiveScreen.target() != null && LiveScreen.shown() == PhoneDisplay.View.LIVE) {
            GpuTexture tex = LiveScreen.target().getColorAttachment();
            int lk = tex.getWidth(0) / LiveScreen.W;
            return new Source(tex, 0, 0, tex.getWidth(0), tex.getHeight(0), liveMasks(set, lk, 0, 0));
        }
        // The flat 2D phone: crop its screen out of the game frame.
        Rect r = RecordingRegions.phone2d();
        if (r == null || !(mc.currentScreen instanceof PhoneScreen)) return null;
        return crop(main, r, k, windowMasks(set, k, r.x() * k, r.y() * k));
    }

    private static Source call(MinecraftClient mc, RecordingSettings set, GpuTexture main, int k) {
        Rect r = RecordingRegions.callOverride();
        RecordingRegions.Surface surface = RecordingRegions.callOverrideSurface();
        if (r == null) {
            r = VideoCallView.lastVideoRect();
            surface = mc.currentScreen instanceof FullScreenVideo || !LiveScreen.physical() ? RecordingRegions.Surface.WINDOW : RecordingRegions.Surface.LIVE_SCREEN;
        }
        if (r == null) return null;
        if (surface == RecordingRegions.Surface.LIVE_SCREEN) {
            if (LiveScreen.target() == null || !HeldPhoneController.get().hold().visible()) return null; // in the pocket it only holds an old picture
            GpuTexture tex = LiveScreen.target().getColorAttachment();
            int lk = tex.getWidth(0) / LiveScreen.W;
            return crop(tex, r, lk, liveMasks(set, lk, r.x() * lk, r.y() * lk));
        }
        return crop(main, r, k, windowMasks(set, k, r.x() * k, r.y() * k));
    }

    private static Source crop(GpuTexture tex, Rect gui, int k, List<YuvConverter.Mask> masks) {
        int tw = tex.getWidth(0), th = tex.getHeight(0);
        int x = Math.max(0, gui.x() * k), y = Math.max(0, gui.y() * k);
        int w = Math.min(tw - x, gui.w() * k), h = Math.min(th - y, gui.h() * k);
        return w < 16 || h < 16 ? null : new Source(tex, x, y, w, h, masks);
    }

    private static boolean masked(RecordingSettings set, RecordingRegions.Kind kind) {
        return kind == RecordingRegions.Kind.NOTIFICATION ? set.excludeNotifications : set.excludeSelfView;
    }

    /** Masks for a capture of the game window, offset to the crop origin (pixels). */
    private static List<YuvConverter.Mask> windowMasks(RecordingSettings set, int k, int ox, int oy) {
        List<YuvConverter.Mask> out = new ArrayList<>();
        for (RecordingRegions.Mark m : RecordingRegions.marks()) {
            if (!masked(set, m.kind())) continue;
            // A mark on the 3D phone's screen covers its projected bounding box in the window.
            Rect r = m.surface() == RecordingRegions.Surface.WINDOW ? m.rect() : LiveScreen.physical() ? LiveScreen.toWindow(m.rect()) : null;
            if (r != null) out.add(new YuvConverter.Mask(r.x() * k - ox, r.y() * k - oy, r.w() * k, r.h() * k));
        }
        return out;
    }

    private static List<YuvConverter.Mask> liveMasks(RecordingSettings set, int k, int ox, int oy) {
        List<YuvConverter.Mask> out = new ArrayList<>();
        for (RecordingRegions.Mark m : RecordingRegions.marks()) {
            if (masked(set, m.kind()) && m.surface() == RecordingRegions.Surface.LIVE_SCREEN)
                out.add(new YuvConverter.Mask(m.rect().x() * k - ox, m.rect().y() * k - oy, m.rect().w() * k, m.rect().h() * k));
        }
        return out;
    }
}
