//? file <1.21.6
package dev.craftphone.compat;

import net.minecraft.client.gl.Framebuffer;

/** Where drawing goes instead of the game's own picture; newer versions have RenderSystem.outputColorTextureOverride. */
public final class DrawTarget {
    private DrawTarget() {}
    /** Null: the game's own. Render thread only; always set back in a finally block. */
    public static Framebuffer current;
}
