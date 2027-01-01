//? file <1.21.6
package dev.craftphone.compat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;

/** Where drawing goes instead of the game's own picture; newer versions have RenderSystem.outputColorTextureOverride. */
public final class DrawTarget {
    private DrawTarget() {}
    private static Framebuffer current;
    /** While the flat phone is drawn; only 1.21.5 needs it (RenderLayerMixin). */
    public static boolean withoutDepth;

    /** Null: the game's own. Render thread only; always set back in a finally block. */
    public static void set(Framebuffer target) {
        current = target;
        //? if <1.21.5
        MinecraftClient.getInstance().getFramebuffer().beginWrite(true);
        //? end
    }

    public static Framebuffer get() { return current; }
}
