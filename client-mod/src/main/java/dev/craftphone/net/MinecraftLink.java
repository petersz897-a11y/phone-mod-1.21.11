package dev.craftphone.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.os.PhoneOS;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.session.Session;
import net.minecraft.util.Util;

import java.util.concurrent.CompletableFuture;

/**
 * Links the Minecraft account this game is signed in with to the CraftPhone account, the way an online-mode server
 * checks a player: the game tells Mojang's session server it is joining a one-off server id (using the game's own
 * login, inside the game, exactly as when joining a server), then the CraftPhone backend asks Mojang to confirm.
 * No password or token ever goes to CraftPhone, and nothing about the Microsoft login is stored.
 */
public final class MinecraftLink {
    private MinecraftLink() {}

    /** Completes with the updated profile, or fails with a readable message. */
    public static CompletableFuture<JsonElement> link() {
        BackendClient backend = PhoneOS.get().backend();
        return backend.post("/api/v1/minecraft/link/start", null).thenCompose(r -> {
            String serverId = r.getAsJsonObject().get("serverId").getAsString();
            MinecraftClient c = MinecraftClient.getInstance();
            Session s = c.getSession();
            return CompletableFuture.supplyAsync(() -> {
                if (s.getUuidOrNull() == null) throw new IllegalStateException("This game is not signed in to a Minecraft account");
                try {
                    c.getApiServices().sessionService().joinServer(s.getUuidOrNull(), s.getAccessToken(), serverId);
                } catch (Exception e) {
                    throw new IllegalStateException("Mojang did not accept this game's login (offline or test account?)");
                }
                return s.getUsername();
            }, Util.getDownloadWorkerExecutor()).thenCompose(name -> {
                JsonObject body = new JsonObject();
                body.addProperty("serverId", serverId);
                body.addProperty("username", name);
                return backend.post("/api/v1/minecraft/link/verify", body);
            });
        }).thenApply(me -> { backend.updateMe(me.getAsJsonObject()); return me; });
    }

    public static CompletableFuture<JsonElement> unlink() {
        BackendClient backend = PhoneOS.get().backend();
        return backend.delete("/api/v1/minecraft/link").thenCompose(x -> backend.get("/api/v1/users/me"))
                .thenApply(me -> { backend.updateMe(me.getAsJsonObject()); return me; });
    }
}
