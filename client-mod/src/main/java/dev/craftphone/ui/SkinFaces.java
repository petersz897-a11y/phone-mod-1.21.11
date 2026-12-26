package dev.craftphone.ui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.util.DefaultSkinHelper;
//? if >=1.20.2
import net.minecraft.entity.player.SkinTextures;
//? end
import net.minecraft.util.Util;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Minecraft skin faces for verified accounts, fetched once in the background; the default skin until then. */
public final class SkinFaces {
    private SkinFaces() {}

    //? if >=1.20.2
    private static final Map<UUID, SkinTextures> CACHE = new ConcurrentHashMap<>();
    //? else
    //- private static final Map<UUID, net.minecraft.util.Identifier> CACHE = new ConcurrentHashMap<>();
    //? end
    private static final Set<UUID> REQUESTED = ConcurrentHashMap.newKeySet();

    public static void draw(DrawContext ctx, String uuid, int x, int y, int size) {
        UUID id;
        try { id = UUID.fromString(uuid); } catch (Exception e) { return; }
        PlayerSkinDrawer.draw(ctx, get(id), x, y, size);
    }

    //? if >=1.20.2
    private static SkinTextures get(UUID id) {
        SkinTextures t = CACHE.get(id);
        if (t != null) return t;
        if (REQUESTED.add(id)) {
            MinecraftClient c = MinecraftClient.getInstance();
            CompletableFuture.supplyAsync(() -> c.getApiServices().sessionService().fetchProfile(id, false), Util.getDownloadWorkerExecutor())
                    .thenCompose(r -> r == null ? CompletableFuture.completedFuture(Optional.<SkinTextures>empty()) : c.getSkinProvider().fetchSkinTextures(r.profile()))
                    .thenAccept(o -> o.ifPresent(s -> CACHE.put(id, s)))
                    .exceptionally(e -> null); // offline: keep the default face
        }
        return DefaultSkinHelper.getSkinTextures(id);
    }
    //? else
    //- private static net.minecraft.util.Identifier get(UUID id) {
    //-     net.minecraft.util.Identifier t = CACHE.get(id);
    //-     if (t != null) return t;
    //-     if (REQUESTED.add(id)) {
    //-         MinecraftClient c = MinecraftClient.getInstance();
    //-         CompletableFuture.supplyAsync(() -> c.getSessionService().fillProfileProperties(new com.mojang.authlib.GameProfile(id, null), false), Util.getIoWorkerExecutor())
    //-                 .thenAccept(p -> c.getSkinProvider().loadSkin(p, (type, texture, skin) -> {
    //-                     if (type == com.mojang.authlib.minecraft.MinecraftProfileTexture.Type.SKIN) CACHE.put(id, texture);
    //-                 }, false))
    //-                 .exceptionally(e -> null); // offline: keep the default face
    //-     }
    //-     return DefaultSkinHelper.getTexture(id);
    //- }
    //? end
}
