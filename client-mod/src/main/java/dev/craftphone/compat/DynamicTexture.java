//? file >=26.4
package dev.craftphone.compat;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;

import java.util.function.Supplier;

/** Minecraft's class of this name, gone in 26.4: a picture in memory and its copy on the graphics card. */
public class DynamicTexture extends AbstractTexture {
    private final NativeImage pixels;

    public DynamicTexture(Supplier<String> name, NativeImage pixels) {
        this.pixels = pixels;
        texture = RenderSystem.getDevice().createTexture(name, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA8_UNORM, pixels.getWidth(), pixels.getHeight(), 1, 1);
        textureView = RenderSystem.getDevice().createTextureView(texture);
        sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        upload();
    }

    public NativeImage getPixels() { return pixels; }

    public void upload() { write(texture, pixels, 0); }

    /** The whole picture into one mip level. */
    public static void write(GpuTexture to, NativeImage from, int level) {
        int w = from.getWidth(), h = from.getHeight();
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(to, from.getPixelBytes(), level, 0, 0, 0, w, h);
    }

    @Override public void close() { super.close(); pixels.close(); }
}
