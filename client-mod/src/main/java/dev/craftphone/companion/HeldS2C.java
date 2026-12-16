package dev.craftphone.companion;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.Uuids;

import java.util.UUID;

/** Companion -> clients: another player's held-phone state. */
public record HeldS2C(UUID player, boolean held, boolean screenOn) implements CustomPayload {
    public static final Id<HeldS2C> ID = new Id<>(Identifier.of(CraftPhoneCommon.MOD_ID, "held_state"));
    public static final PacketCodec<RegistryByteBuf, HeldS2C> CODEC = PacketCodec.tuple(
            Uuids.PACKET_CODEC, HeldS2C::player, PacketCodecs.BOOLEAN, HeldS2C::held, PacketCodecs.BOOLEAN, HeldS2C::screenOn, HeldS2C::new);

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
