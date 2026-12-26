//? file <1.20.5
package dev.craftphone.compat.net;

import net.minecraft.server.network.ServerPlayerEntity;

/** Fabric's typed messages on the server; as there, receivers run on the server's thread. */
public final class ServerPlayNetworking {
    private ServerPlayNetworking() {}

    public record Context(ServerPlayerEntity player) {}

    public interface Receiver<T> { void receive(T payload, Context ctx); }

    public static <T extends CustomPayload> void registerGlobalReceiver(CustomPayload.Id<T> id, Receiver<T> receiver) {
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(id.id(), (server, player, handler, buf, sender) -> {
            T payload = PayloadTypeRegistry.read(id, buf); // the bytes are only there until this returns
            server.execute(() -> receiver.receive(payload, new Context(player)));
        });
    }

    public static boolean canSend(ServerPlayerEntity player, CustomPayload.Id<?> id) {
        return net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(player, id.id());
    }

    public static void send(ServerPlayerEntity player, CustomPayload payload) {
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, payload.getId().id(), PayloadTypeRegistry.write(payload));
    }
}
