package dev.craftphone.companion;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Client -> companion: "I am (not) holding my phone; its screen is on/off". */
public record HeldC2S(boolean held, boolean screenOn) implements CustomPayload {
    public static final Id<HeldC2S> ID = new Id<>(Identifier.of(CraftPhoneCommon.MOD_ID, "held"));
    public static final PacketCodec<RegistryByteBuf, HeldC2S> CODEC = PacketCodec.tuple(
            PacketCodecs.BOOLEAN, HeldC2S::held, PacketCodecs.BOOLEAN, HeldC2S::screenOn, HeldC2S::new);

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
