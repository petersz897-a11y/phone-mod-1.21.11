package dev.craftphone.ui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.entity.player.SkinTextures;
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

    private static final Map<UUID, SkinTextures> CACHE = new ConcurrentHashMap<>();
    private static final Set<UUID> REQUESTED = ConcurrentHashMap.newKeySet();

    public static void draw(DrawContext ctx, String uuid, int x, int y, int size) {
        UUID id;
        try { id = UUID.fromString(uuid); } catch (Exception e) { return; }
        PlayerSkinDrawer.draw(ctx, get(id), x, y, size);
    }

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
}
