package dev.craftphone.ui;

import dev.craftphone.mixin.TextRendererAccessor;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.MinecraftClient;
//? if >=1.21.9
import net.minecraft.client.font.EffectGlyph;
import net.minecraft.client.font.GlyphProvider;
import net.minecraft.text.StyleSpriteSource;
//? end
import net.minecraft.client.font.TextRenderer;
import net.minecraft.util.Identifier;

/**
 * The phone's own smooth font (Roboto, plus a symbol font for app icons) instead of Minecraft's pixel font. Characters
 * neither has fall back to Minecraft's. Render thread only.
 */
public final class PhoneFont {
    private PhoneFont() {}

    /** Glyph atlases of our fonts: sampled with linear filtering, unlike Minecraft's (GlyphGuiElementRenderStateMixin). */
    public static final Set<GpuTextureView> SMOOTH_ATLASES = Collections.newSetFromMap(new WeakHashMap<>());

    private static TextRenderer normal, big;

    public static TextRenderer get() {
        if (normal == null) normal = create("ui");
        return normal;
    }

    /** Same metrics, rasterised three times finer: for text drawn enlarged (clocks, app icons). */
    public static TextRenderer big() {
        if (big == null) big = create("ui_big");
        return big;
    }

    private static TextRenderer create(String font) {
        //? if >=1.21.9
        TextRenderer.GlyphsProvider vanilla = ((TextRendererAccessor) MinecraftClient.getInstance().textRenderer).craftphone$fonts();
        StyleSpriteSource ours = new StyleSpriteSource.Font(Identifier.of("craftphone", font));
        return new TextRenderer(new TextRenderer.GlyphsProvider() {
            @Override public GlyphProvider getGlyphs(StyleSpriteSource source) { return vanilla.getGlyphs(StyleSpriteSource.DEFAULT.equals(source) ? ours : source); }
            @Override public EffectGlyph getRectangleGlyph() { return vanilla.getRectangleGlyph(); }
        });
        //? else
        //- var vanilla = ((TextRendererAccessor) MinecraftClient.getInstance().textRenderer).craftphone$fonts();
        //- Identifier ours = Identifier.of("craftphone", font);
        //- return new TextRenderer(id -> vanilla.apply(net.minecraft.text.Style.DEFAULT_FONT_ID.equals(id) ? ours : id), false);
        //? end
    }
}
