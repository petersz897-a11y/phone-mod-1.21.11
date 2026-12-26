//? file <1.20.5
package dev.craftphone.compat.net;

import net.minecraft.util.Identifier;

/** Minecraft's typed messages, for versions that only have named channels with bytes. */
public interface CustomPayload {
    Id<? extends CustomPayload> getId();

    record Id<T>(Identifier id) {}
}
