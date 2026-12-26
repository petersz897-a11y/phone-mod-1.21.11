package dev.craftphone.video;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Render-thread side of a {@link VideoFeed}: copies the newest RGBA frame (if any) into a texture and draws it.
 * Never waits for a frame. Textures are kept per feed and freed when the feed goes away.
 */
public final class VideoTexture {
    private static final Map<VideoFeed, VideoTexture> TEXTURES = new IdentityHashMap<>();
    private static int counter;

    private final Identifier id = Identifier.of("craftphone", "video/" + counter++);
    private NativeImageBackedTexture texture;
    private int width, height;

    /** Linear filtering: video is shown scaled, nearest-neighbour would look blocky. */
    private static final class Linear extends NativeImageBackedTexture {
        //? if >=1.21.11
        Linear(Identifier id, NativeImage img) { super(id::toString, img); sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR); }
        //? else
        //- Linear(Identifier id, NativeImage img) { super(id::toString, img); setFilter(true, false); }
        //? end
        //? if <1.21.6
        //- @Override public void setFilter(net.minecraft.util.TriState blur, boolean mipmap) { } // render layers would switch it to hard pixels
        //? end
    }

    public static VideoTexture of(VideoFeed feed) { return TEXTURES.computeIfAbsent(feed, f -> new VideoTexture()); }

    /** Frees textures of feeds that are no longer shown. */
    public static void retainOnly(Set<VideoFeed> live) {
        TEXTURES.entrySet().removeIf(e -> { if (live.contains(e.getKey())) return false; e.getValue().close(); return true; });
    }

    /** Uploads the newest frame if there is one. Returns true if a picture is available to draw. */
    public boolean update(VideoFeed feed) {
        VideoFeed.Frame f = feed.poll();
        if (f != null) {
            if (texture == null || f.width() != width || f.height() != height) {
                close();
                width = f.width();
                height = f.height();
                texture = new Linear(id, new NativeImage(width, height, false));
                MinecraftClient.getInstance().getTextureManager().registerTexture(id, texture);
            }
            MemoryUtil.memCopy(MemoryUtil.memAddress(f.rgba(), 0), texture.getImage().imageId(), (long) width * height * 4);
            texture.upload();
            //? if <1.21.4
            //- dev.craftphone.compat.GlDevice.smooth(texture, false); // the upload switched it to hard pixels
            //? end
            feed.recycle(f);
            PhoneOS.get().touch(); // watching counts as use: the phone must not lock during a video call
        }
        return texture != null;
    }

    /** Draws the picture covering {@code r} (cropped to keep its aspect ratio), optionally mirrored. */
    public void draw(DrawContext ctx, Rect r, boolean mirror) { draw(ctx, r, mirror, false); }

    /**
     * Like {@link #draw(DrawContext, Rect, boolean)}; with {@code fitWhenVeryDifferent} a picture whose shape differs a
     * lot from the tile (landscape video in a portrait phone) is shown whole with bars instead of mostly cropped away.
     */
    public void draw(DrawContext ctx, Rect r, boolean mirror, boolean fitWhenVeryDifferent) {
        if (texture == null || r.w() <= 0 || r.h() <= 0) return;
        float ta = (float) width / height, ra = (float) r.w() / r.h();
        if (fitWhenVeryDifferent && Math.max(ta / ra, ra / ta) > 1.4f) {
            int w = ta > ra ? r.w() : Math.round(r.h() * ta), h = ta > ra ? Math.round(r.w() / ta) : r.h();
            r = new Rect(r.x() + (r.w() - w) / 2, r.y() + (r.h() - h) / 2, w, h);
            ra = ta;
        }
        float u0 = 0, u1 = 1, v0 = 0, v1 = 1;
        if (ta > ra) { float k = ra / ta; u0 = (1 - k) / 2; u1 = 1 - u0; } else { float k = ta / ra; v0 = (1 - k) / 2; v1 = 1 - v0; }
        if (mirror) { float t = u0; u0 = u1; u1 = t; }
        //? if >=1.21.6
        ctx.drawTexturedQuad(id, r.x(), r.y(), r.right(), r.bottom(), u0, u1, v0, v1);
        //? else
        //- int unit = 1 << 14; // the picture's size as this version counts it; fine enough for any crop
        //- ctx.drawTexture(net.minecraft.client.render.RenderLayer::getGuiTextured, id, r.x(), r.y(), u0 * unit, v0 * unit, r.w(), r.h(), Math.round((u1 - u0) * unit), Math.round((v1 - v0) * unit), unit, unit);
        //? end
    }

    public int width() { return width; }
    public int height() { return height; }

    private void close() {
        if (texture != null) MinecraftClient.getInstance().getTextureManager().destroyTexture(id);
        texture = null;
    }
}
