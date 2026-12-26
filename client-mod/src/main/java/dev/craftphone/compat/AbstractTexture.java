//? file >=26.4
package dev.craftphone.compat;

import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Minecraft's class of this name, gone in 26.4: a texture made by the phone instead of loaded from a file. It is its own
 * provider, and a resource reload (release, then create again) leaves it as it is. Render thread only.
 */
public abstract class AbstractTexture implements TextureHandle, TextureProvider<AbstractTexture.Nothing, AbstractTexture> {
    public record Nothing() implements TextureProvider.IntermediaryResources { @Override public void close() { } }

    private static final Map<Identifier, AbstractTexture> OWN = new HashMap<>();

    protected GpuTexture texture;
    protected GpuTextureView textureView;
    protected GpuSampler sampler;

    public static void register(Identifier id, AbstractTexture t) {
        Minecraft.getInstance().getTextureManager().registerProvider(id, t);
        AbstractTexture old = OWN.put(id, t);
        if (old != null && old != t) old.close();
    }

    public static void release(Identifier id) {
        var textures = Minecraft.getInstance().getTextureManager(); // apart, or renames.txt would turn the next line into a call of this method
        textures.release(id);
        AbstractTexture t = OWN.remove(id);
        if (t != null) t.close();
    }

    public void close() {
        if (textureView != null) textureView.close();
        if (texture != null) texture.close();
        textureView = null;
        texture = null;
    }

    @Override public GpuTextureView textureView() { return textureView; }
    @Override public GpuSampler sampler() { return sampler; }

    @Override public Nothing prepareState(ResourceManager resources, Identifier id) { return new Nothing(); }
    @Override public Nothing missingState() { return new Nothing(); }
    @Override public AbstractTexture createTexture(Nothing nothing, Identifier id) { return this; }
    @Override public void dumpContents(Identifier id, Path directory, AbstractTexture t) { }
    @Override public void releaseTexture(AbstractTexture t) { if (!Minecraft.getInstance().isRunning()) t.close(); }
}
