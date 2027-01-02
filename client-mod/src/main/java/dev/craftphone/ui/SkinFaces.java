package dev.craftphone.ui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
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

    public record Skin(net.minecraft.util.Identifier texture, boolean slim) {}

    /** The whole skin of this game's own player, as the server shows it; on the title screen the account's. */
    public static Skin own() {
        MinecraftClient c = MinecraftClient.getInstance();
        UUID id = c.getSession().getUuidOrNull();
        if (id == null) id = new UUID(0, 0);
        //? if >=1.21.9
        SkinTextures s = c.player != null ? c.player.getSkin() : get(id);
        return new Skin(s.body().texturePath(), s.model() == net.minecraft.entity.player.PlayerSkinType.SLIM);
        //? elif >=1.20.2
        //- SkinTextures s = c.player != null ? c.player.getSkinTextures() : get(id);
        //- return new Skin(s.texture(), s.model() == SkinTextures.Model.SLIM);
        //? else
        //- return c.player != null ? new Skin(c.player.getSkinTexture(), c.player.getModel().equals("slim")) : new Skin(get(id), DefaultSkinHelper.getModel(id).equals("slim"));
        //? end
    }

    /** The front of the player's skin from the middle of its top, so many units a pixel. */
    static void drawFigure(DrawContext ctx, float middle, float top, float pixel) {
        Skin s = own();
        int arm = s.slim() ? 3 : 4;
        int[][] parts = {{-4, 0, 8, 8, 8, 8, 40, 8}, {-4, 8, 8, 12, 20, 20, 20, 36}, {-4 - arm, 8, arm, 12, 44, 20, 44, 36}, {4, 8, arm, 12, 36, 52, 52, 52},
                {-4, 20, 4, 12, 4, 20, 4, 36}, {0, 20, 4, 12, 20, 52, 4, 52}};
        Gfx.push(ctx, middle, top, pixel);
        for (int[] p : parts) for (int layer = 4; layer <= 6; layer += 2)
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, s.texture(), p[0], p[1], p[layer], p[layer + 1], p[2], p[3], p[2], p[3], 64, 64, 0xFFFFFFFF);
        Gfx.pop(ctx);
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
