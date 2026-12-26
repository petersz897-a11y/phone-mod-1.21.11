//? file <1.21.2
package dev.craftphone.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
//? if >=1.19.3
import org.joml.Matrix4f;
//? else
//- import net.minecraft.util.math.Matrix4f;
//? end

/** DrawContext.drawTexture as it is in newer versions: see-through parts blend, and it takes a colour. */
public final class Blit {
    private Blit() {}

    public static void draw(DrawContext ctx, Identifier texture, int x, int y, float u, float v, int w, int h, int regionW, int regionH, int textureW, int textureH) {
        draw(ctx, texture, x, y, u, v, w, h, regionW, regionH, textureW, textureH, -1);
    }

    public static void draw(DrawContext ctx, Identifier texture, int x, int y, float u, float v, int w, int h, int regionW, int regionH, int textureW, int textureH, int color) {
        ctx.draw(); // what was drawn before stays below
        RenderSystem.setShaderTexture(0, texture);
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(770, 771, 1, 771); // as usual, but what is drawn on stays opaque: the live screen is a texture itself
        quad(ctx.getMatrices().peek().getPositionMatrix(), x, y, w, h, u / textureW, v / textureH, (u + regionW) / textureW, (v + regionH) / textureH, color);
        RenderSystem.disableBlend();
    }

    /** With the texture and blending that are set. */
    static void quad(Matrix4f pose, int x, int y, int w, int h, float u0, float v0, float u1, float v1, int color) {
        RenderSystem.setShader(GameRenderer::getPositionTexColorProgram);
        BufferBuilder b = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE_COLOR);
        b.vertex(pose, x, y, 0).texture(u0, v0).color(color);
        b.vertex(pose, x, y + h, 0).texture(u0, v1).color(color);
        b.vertex(pose, x + w, y + h, 0).texture(u1, v1).color(color);
        b.vertex(pose, x + w, y, 0).texture(u1, v0).color(color);
        BufferRenderer.drawWithGlobalProgram(b.end());
    }
}
