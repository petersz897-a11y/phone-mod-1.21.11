//? file <1.21.9
package dev.craftphone.compat;

import java.util.function.BiConsumer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;

/** Minecraft's own class of this name, for versions that draw at once instead of queueing. */
public record OrderedRenderCommandQueue(VertexConsumerProvider buffers) {
    public void submitCustom(MatrixStack matrices, RenderLayer layer, BiConsumer<MatrixStack.Entry, VertexConsumer> drawer) {
        drawer.accept(matrices.peek(), buffers.getBuffer(layer));
    }
}
