package dev.craftphone.companion;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The optional server companion. The same jar works client-only on any server; installed on a server it adds:
 * <ul>
 *   <li>a real, server-recognised {@code craftphone:phone} item (craft it, or /give) that counts as the held phone;</li>
 *   <li>a relay so players see who is holding a CraftPhone (cosmetic phone or item) in third person.</li>
 * </ul>
 * Finding friends, messages, notifications and calls never need it: they go through the CraftPhone backend.
 * Clients detect the companion by whether the server accepts the held-phone channel.
 */
public final class CraftPhoneCommon implements ModInitializer {
    public static final String MOD_ID = "craftphone";
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    public static final RegistryKey<Item> PHONE_KEY = RegistryKey.of(RegistryKeys.ITEM, Identifier.of(MOD_ID, "phone"));
    public static Item PHONE;

    /** Server side: who holds a phone right now, so players who join later see it too. */
    private static final Map<UUID, HeldS2C> HELD = new ConcurrentHashMap<>();

    @Override
    public void onInitialize() {
        PHONE = Registry.register(Registries.ITEM, PHONE_KEY, new Item(new Item.Settings().registryKey(PHONE_KEY).maxCount(1)));
        PayloadTypeRegistry.playC2S().register(HeldC2S.ID, HeldC2S.CODEC);
        PayloadTypeRegistry.playS2C().register(HeldS2C.ID, HeldS2C.CODEC);
        dev.craftphone.svc.CallRouter.registerPayloads();
        // Test hook: lets the client game test run a world whose server behaves as if the companion were absent.
        if (Boolean.getBoolean("craftphone.companion.disabled")) { LOG.info("[CraftPhone] Server companion disabled"); return; }
        ServerPlayNetworking.registerGlobalReceiver(HeldC2S.ID, (payload, ctx) -> {
            ServerPlayerEntity p = ctx.player();
            HeldS2C state = new HeldS2C(p.getUuid(), payload.held(), payload.screenOn());
            if (payload.held()) HELD.put(p.getUuid(), state); else HELD.remove(p.getUuid());
            broadcast(ctx.server(), state);
        });
        ServerPlayConnectionEvents.JOIN.register((ServerPlayNetworkHandler h, PacketSender sender, MinecraftServer server) -> {
            if (!ServerPlayNetworking.canSend(h.player, HeldS2C.ID)) return;
            for (HeldS2C s : HELD.values()) ServerPlayNetworking.send(h.player, s);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((h, server) -> {
            if (HELD.remove(h.player.getUuid()) != null) broadcast(server, new HeldS2C(h.player.getUuid(), false, false));
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> HELD.clear()); // singleplayer worlds share the JVM
        dev.craftphone.svc.CallRouter.initServer(); // call audio in a Simple Voice Chat group when everyone is here
        LOG.info("[CraftPhone] Server companion active: phone item and held-phone relay");
    }

    private static void broadcast(MinecraftServer server, HeldS2C state) {
        for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList()) {
            if (!other.getUuid().equals(state.player()) && ServerPlayNetworking.canSend(other, HeldS2C.ID)) ServerPlayNetworking.send(other, state);
        }
    }
}
