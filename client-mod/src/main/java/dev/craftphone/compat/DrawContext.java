//? file <1.20
package dev.craftphone.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.craftphone.render.LiveScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.Window;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
//? if >=1.19.3
import org.joml.Matrix4f;
//? else
//- import net.minecraft.util.math.Matrix4f;
//? end

import java.util.ArrayDeque;
import java.util.Deque;

/** The parts of Minecraft 1.20's class of this name that the phone uses. Everything is drawn at once, in order. */
public final class DrawContext {
    private static final int FULL_BRIGHT = 0xF000F0;
    private final MatrixStack matrices;
    private final VertexConsumerProvider.Immediate buffers;
    private final Deque<int[]> clips = new ArrayDeque<>();

    private DrawContext(MatrixStack matrices, VertexConsumerProvider.Immediate buffers) { this.matrices = matrices; this.buffers = buffers; }

    public DrawContext(MinecraftClient client, VertexConsumerProvider.Immediate buffers) { this(new MatrixStack(), buffers); }

    /** For what Minecraft draws with these matrices. */
    public static DrawContext of(MatrixStack matrices) {
        return new DrawContext(matrices, MinecraftClient.getInstance().getBufferBuilders().getEntityVertexConsumers());
    }

    public MatrixStack getMatrices() { return matrices; }

    public int getScaledWindowWidth() { return MinecraftClient.getInstance().getWindow().getScaledWidth(); }

    public int getScaledWindowHeight() { return MinecraftClient.getInstance().getWindow().getScaledHeight(); }

    public void draw() { buffers.draw(); }

    public void fill(int x1, int y1, int x2, int y2, int color) { fillGradient(x1, y1, x2, y2, color, color); }

    public void fillGradient(int x1, int y1, int x2, int y2, int top, int bottom) {
        float left = Math.min(x1, x2), right = Math.max(x1, x2), upper = Math.min(y1, y2), lower = Math.max(y1, y2);
        Matrix4f pose = matrices.peek().getPositionMatrix();
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(770, 771, 1, 771); // as usual, but what is drawn on stays opaque: the live screen is a texture itself
        RenderSystem.enableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        BufferBuilder b = Tessellator.getInstance().getBuffer();
        b.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        b.vertex(pose, left, upper, 0).color(top).next();
        b.vertex(pose, left, lower, 0).color(bottom).next();
        b.vertex(pose, right, lower, 0).color(bottom).next();
        b.vertex(pose, right, upper, 0).color(top).next();
        BufferRenderer.drawWithGlobalProgram(b.end());
        RenderSystem.disableDepthTest();
        RenderSystem.disableBlend();
    }

    public int drawText(TextRenderer font, String text, int x, int y, int color, boolean shadow) {
        int end = font.draw(text, x, y, color, shadow, matrices.peek().getPositionMatrix(), buffers, TextRenderer.TextLayerType.NORMAL, 0, FULL_BRIGHT);
        buffers.draw();
        return end;
    }

    public int drawText(TextRenderer font, OrderedText text, int x, int y, int color, boolean shadow) {
        int end = font.draw(text, x, y, color, shadow, matrices.peek().getPositionMatrix(), buffers, TextRenderer.TextLayerType.NORMAL, 0, FULL_BRIGHT);
        buffers.draw();
        return end;
    }

    public int drawText(TextRenderer font, Text text, int x, int y, int color, boolean shadow) { return drawText(font, text.asOrderedText(), x, y, color, shadow); }

    /** Clips to the rectangle and to every one that is still on. */
    public void enableScissor(int left, int top, int right, int bottom) {
        int[] outer = clips.peek();
        clips.push(outer == null ? new int[]{left, top, right, bottom}
                : new int[]{Math.max(left, outer[0]), Math.max(top, outer[1]), Math.min(right, outer[2]), Math.min(bottom, outer[3])});
        applyClip();
    }

    public void disableScissor() {
        clips.pop();
        applyClip();
    }

    private void applyClip() {
        int[] c = clips.peek();
        if (c == null) { RenderSystem.disableScissor(); return; }
        Window w = MinecraftClient.getInstance().getWindow();
        boolean live = LiveScreen.isRendering(); // measured on the phone's own texture instead of the window
        double scale = live ? 1 : w.getScaleFactor(); // the phone's is drawn in real pixels
        int height = live ? LiveScreen.H * LiveScreen.drawnScale() : w.getFramebufferHeight();
        RenderSystem.enableScissor((int) (c[0] * scale), (int) (height - c[3] * scale), Math.max(0, (int) ((c[2] - c[0]) * scale)), Math.max(0, (int) ((c[3] - c[1]) * scale)));
    }
}
