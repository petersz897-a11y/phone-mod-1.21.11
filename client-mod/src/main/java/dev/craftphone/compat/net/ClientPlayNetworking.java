//? file <1.20.5
package dev.craftphone.compat.net;

import net.minecraft.client.MinecraftClient;

/** Fabric's typed messages on the client; as there, receivers run on the game's thread. */
public final class ClientPlayNetworking {
    private ClientPlayNetworking() {}

    public record Context(MinecraftClient client) {}

    public interface Receiver<T> { void receive(T payload, Context ctx); }

    public static <T extends CustomPayload> void registerGlobalReceiver(CustomPayload.Id<T> id, Receiver<T> receiver) {
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(id.id(), (client, handler, buf, sender) -> {
            T payload = PayloadTypeRegistry.read(id, buf);
            client.execute(() -> receiver.receive(payload, new Context(client)));
        });
    }

    public static boolean canSend(CustomPayload.Id<?> id) { return net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.canSend(id.id()); }

    public static void send(CustomPayload payload) {
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(payload.getId().id(), PayloadTypeRegistry.write(payload));
    }
}
