//? file <1.20.5
package dev.craftphone.compat.net;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** How each message is read and written. */
public final class PayloadTypeRegistry {
    private static final PayloadTypeRegistry ALL = new PayloadTypeRegistry();
    private final Map<Identifier, PacketCodec<?>> codecs = new ConcurrentHashMap<>();

    private PayloadTypeRegistry() {}

    public static PayloadTypeRegistry playC2S() { return ALL; }

    public static PayloadTypeRegistry playS2C() { return ALL; }

    public <T extends CustomPayload> void register(CustomPayload.Id<T> id, PacketCodec<T> codec) { codecs.put(id.id(), codec); }

    @SuppressWarnings("unchecked") // register() pairs them
    static <T extends CustomPayload> T read(CustomPayload.Id<T> id, PacketByteBuf buf) { return ((PacketCodec<T>) ALL.codecs.get(id.id())).decode(buf); }

    @SuppressWarnings("unchecked")
    static <T extends CustomPayload> PacketByteBuf write(T payload) {
        PacketByteBuf buf = PacketByteBufs.create();
        ((PacketCodec<T>) ALL.codecs.get(payload.getId().id())).encode(buf, payload);
        return buf;
    }
}
