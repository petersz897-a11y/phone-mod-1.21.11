//? file <1.21.6
package dev.craftphone.compat;

import net.minecraft.util.Identifier;

/** The parts of the HUD the phone hangs its own drawing on; see mixin.old.InGameHudMixin. */
public final class VanillaHudElements {
    private VanillaHudElements() {}
    public static final Identifier MISC_OVERLAYS = Identifier.of("minecraft", "misc_overlays");
    public static final Identifier CROSSHAIR = Identifier.of("minecraft", "crosshair");
    public static final Identifier CHAT = Identifier.of("minecraft", "chat");
}
