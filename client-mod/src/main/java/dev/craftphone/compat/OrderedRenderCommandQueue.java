//? file <1.21.9
package dev.craftphone.compat;

import java.util.function.BiConsumer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.OrderedText;

/** Minecraft's own class of this name, for versions that draw at once instead of queueing. */
public record OrderedRenderCommandQueue(VertexConsumerProvider buffers) {
    public void submitCustom(MatrixStack matrices, RenderLayer layer, BiConsumer<MatrixStack.Entry, VertexConsumer> drawer) {
        drawer.accept(matrices.peek(), buffers.getBuffer(layer));
    }

    public void submitText(MatrixStack matrices, float x, float y, OrderedText text, boolean shadow, TextRenderer.TextLayerType layer, int light, int color, int background, int outline) {
        MinecraftClient.getInstance().textRenderer.draw(text, x, y, color, shadow, matrices.peek().getPositionMatrix(), buffers, layer, background, light);
    }
}
