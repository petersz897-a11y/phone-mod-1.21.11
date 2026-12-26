//? file <1.21.5
package dev.craftphone.compat;

import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.gl.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

/** Minecraft's own class of this name, over a plain OpenGL texture. {@code owner}: the framebuffer it belongs to, or null. */
public record GpuTexture(int id, int width, int height, Framebuffer owner) implements AutoCloseable {
    public int getWidth(int level) { return width >> level; }
    public int getHeight(int level) { return height >> level; }
    public TextureFormat getFormat() { return TextureFormat.RGBA8; }

    public void setAddressMode(AddressMode mode) {
        int wrap = mode == AddressMode.REPEAT ? GL11.GL_REPEAT : GL12.GL_CLAMP_TO_EDGE;
        GlStateManager._bindTexture(id);
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, wrap);
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, wrap);
    }

    @Override public void close() { if (owner == null) GlStateManager._deleteTexture(id); }
}
