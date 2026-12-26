//? file <1.20.5
package dev.craftphone.compat.net;

import net.minecraft.network.PacketByteBuf;

import java.util.UUID;

public final class PacketCodecs {
    private PacketCodecs() {}

    public static final PacketCodec<Boolean> BOOL = PacketCodec.of(PacketByteBuf::readBoolean, (buf, v) -> buf.writeBoolean(v));
    public static final PacketCodec<Integer> VAR_INT = PacketCodec.of(PacketByteBuf::readVarInt, (buf, v) -> buf.writeVarInt(v));
    public static final PacketCodec<Long> VAR_LONG = PacketCodec.of(PacketByteBuf::readVarLong, (buf, v) -> buf.writeVarLong(v));
    public static final PacketCodec<UUID> UUID = PacketCodec.of(PacketByteBuf::readUuid, (buf, v) -> buf.writeUuid(v));

    public static PacketCodec<String> string(int max) { return PacketCodec.of(buf -> buf.readString(max), (buf, v) -> buf.writeString(v, max)); }
}
