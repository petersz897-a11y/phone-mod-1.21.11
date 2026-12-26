//? file <1.21.6
package dev.craftphone.compat;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

/** Fabric's own interface of this name, for versions whose Fabric API doesn't have it. */
public interface HudElement {
    void render(DrawContext ctx, RenderTickCounter counter);
}
