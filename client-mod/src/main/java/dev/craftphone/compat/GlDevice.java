//? file <1.21.5
package dev.craftphone.compat;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.craftphone.mixin.old.NativeImageAccessor;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Supplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.NativeImage;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

/** What newer versions call GpuDevice and CommandEncoder, as far as the phone uses them, in plain OpenGL. Render thread only. */
public final class GlDevice {
    private static final GlDevice INSTANCE = new GlDevice();
    private record Pending(long fence, Runnable done) {}
    private final Deque<Pending> pending = new ArrayDeque<>();
    private int readFramebuffer;

    private GlDevice() {}

    /** The colour as an image keeps it: red and blue the other way round. */
    public static int abgr(int argb) { return argb & 0xFF00FF00 | argb << 16 & 0xFF0000 | argb >> 16 & 0xFF; }

    public static GlDevice getDevice() { return INSTANCE; }
    public GlDevice createCommandEncoder() { return this; }

    /** The colour texture of a framebuffer. */
    public static GpuTexture color(Framebuffer fb) { return new GpuTexture(fb.getColorAttachment(), fb.textureWidth, fb.textureHeight, fb); }

    /** Linear filtering, whatever Minecraft would choose. */
    public static void smooth(AbstractTexture texture, boolean mipmap) {
        GlStateManager._bindTexture(texture.getGlId());
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, mipmap ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_LINEAR);
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
    }

    public GpuTexture createTexture(String name, TextureFormat format, int w, int h, int levels) {
        int id = TextureUtil.generateTextureId();
        TextureUtil.prepareImage(id, levels - 1, w, h);
        return new GpuTexture(id, w, h, null);
    }

    public void writeToTexture(GpuTexture t, NativeImage image, int level, int x, int y, int w, int h, int skipX, int skipY) {
        // Not image.upload: before 1.21.4 that also switches the texture to hard pixels.
        GlStateManager._bindTexture(t.id());
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, image.getWidth());
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, skipX);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, skipY);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, level, x, y, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, ((NativeImageAccessor) (Object) image).craftphone$pointer());
    }

    public void writeToTexture(GpuTexture t, IntBuffer rgba, NativeImage.Format format, int level, int x, int y, int w, int h) {
        GlStateManager._bindTexture(t.id());
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, level, x, y, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
    }

    public void clearColorTexture(GpuTexture t, int argb) { clear(t, argb, GL11.GL_COLOR_BUFFER_BIT); }

    public void clearColorAndDepthTextures(GpuTexture t, int argb, GpuTexture depth, double value) {
        RenderSystem.depthMask(true); // else the depth isn't cleared
        GL11.glClearDepth(value);
        clear(t, argb, GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
    }

    private static void clear(GpuTexture t, int argb, int what) {
        t.owner().beginWrite(true);
        GL11.glClearColor((argb >> 16 & 255) / 255f, (argb >> 8 & 255) / 255f, (argb & 255) / 255f, (argb >>> 24) / 255f);
        GL11.glClear(what);
        MinecraftClient.getInstance().getFramebuffer().beginWrite(true);
    }

    public GpuBuffer createBuffer(Supplier<String> name, BufferType type, BufferUsage usage, int size) {
        GpuBuffer b = new GpuBuffer(size);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, b.id);
        GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, size, GL15.GL_STREAM_READ);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        return b;
    }

    /** Queues the copy and returns at once; {@code done} runs in a later frame, when the pixels have arrived. */
    public void copyTextureToBuffer(GpuTexture t, GpuBuffer b, int offset, Runnable done, int level, int x, int y, int w, int h) {
        if (readFramebuffer == 0) readFramebuffer = GL30.glGenFramebuffers();
        int before = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
        GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, t.id(), level);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, b.id);
        GlStateManager._pixelStore(GL11.GL_PACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_PACK_ALIGNMENT, 4);
        GL11.glReadPixels(x, y, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) offset);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, before);
        pending.add(new Pending(GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0), done));
    }

    /** Once per frame: runs what waited for a copy that is complete now. Never waits. */
    public void poll() {
        while (!pending.isEmpty()) {
            int state = GL32.glClientWaitSync(pending.peek().fence(), 0, 0);
            if (state == GL32.GL_TIMEOUT_EXPIRED) return;
            Pending p = pending.poll();
            GL32.glDeleteSync(p.fence());
            p.done().run();
        }
    }

    public GpuBuffer.ReadView readBuffer(GpuBuffer b) {
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, b.id);
        ByteBuffer data = GL30.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER, 0, b.size(), GL30.GL_MAP_READ_BIT);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        if (data == null) throw new IllegalStateException("The graphics driver did not hand over the picture");
        return new GpuBuffer.ReadView() {
            @Override public ByteBuffer data() { return data; }
            @Override public void close() {
                if (b.isClosed()) return;
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, b.id);
                GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER);
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            }
        };
    }
}
