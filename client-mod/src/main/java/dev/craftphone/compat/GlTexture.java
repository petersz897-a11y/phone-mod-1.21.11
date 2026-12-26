//? file <1.21.5
package dev.craftphone.compat;

/** A texture registered with Minecraft whose picture is a {@link GpuTexture}, as all are in newer versions. */
public abstract class GlTexture extends net.minecraft.client.texture.AbstractTexture {
    protected GpuTexture glTexture;

    @Override public int getGlId() { return glTexture == null ? super.getGlId() : glTexture.id(); }
    @Override public void clearGlId() { close(); }

    @Override public void close() {
        if (glTexture != null) glTexture.close();
        glTexture = null;
    }
}
