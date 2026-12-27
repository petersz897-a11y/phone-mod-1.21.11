package dev.craftphone.gametest;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.HeldPhones;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.GameMode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Two players on a Minecraft server WITHOUT the companion see the phone in each other's hand, through the account server.
 * Runs with -PtestSession=<port> and an account server started with --craftphone.mojang-session-url=http://127.0.0.1:<port>:
 * there this test answers in Mojang's place, because test players have no Minecraft account.
 */
final class NearbyPhoneCheck {
    private static final int PORT = Integer.getInteger("craftphone.testSession", 0);
    private static final int SEEN_TICKS = 400; // each game asks every 4 s, and both have to have reported the other
    static boolean on() { return PORT != 0; }

    private final ClientGameTestContext ctx;
    private final TwoClients.Sync sync;
    private final BiConsumer<Boolean, String> check;

    NearbyPhoneCheck(ClientGameTestContext ctx, TwoClients.Sync sync, BiConsumer<Boolean, String> check) {
        this.ctx = ctx; this.sync = sync; this.check = check;
    }

    /** A joins B's world. */
    void runA() throws IOException {
        HttpServer mojang = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        mojang.createContext("/session/minecraft/hasJoined", x -> {
            String name = x.getRequestURI().getQuery().replaceAll(".*username=([^&]*).*", "$1");
            byte[] body = ("{\"id\":\"" + offlineId(name).toString().replace("-", "") + "\",\"name\":\"" + name + "\"}").getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        mojang.start();
        try {
            link("A");
            sync.put("a-session", "1");
            String port = sync.await(ctx, "b-lan", 3000);
            check.accept(port != null, "B opened its world, which has no companion");
            ctx.setScreen(TitleScreen::new);
            ctx.runOnClient(c -> ConnectScreen.connect(new TitleScreen(), c, ServerAddress.parse("localhost:" + port),
                    new ServerInfo("Server B", "localhost:" + port, ServerInfo.ServerType.LAN), false, null));
            check.accept(TwoClients.waitFor(ctx, () -> MinecraftClient.getInstance().player != null && MinecraftClient.getInstance().currentScreen == null, 1200), "A joined B's world");
            check.accept(!ctx.computeOnClient(c -> HeldPhoneController.get().companionPresent()), "this server has no companion");
            sync.put("a-near", ctx.computeOnClient(c -> c.player.getUuid()).toString());
            UUID b = UUID.fromString(sync.await(ctx, "b-near", 1200));
            check.accept(sees(b, true), "A sees the phone in B's hand without the companion");
            ctx.waitTicks(20);
            ctx.takeScreenshot("craftphone-two-a-06-sees-b-without-companion");
            hold(true);
            sync.put("a-holds", "1");
            check.accept(sync.await(ctx, "b-saw", 1200) != null, "B saw the phone in A's hand and put its own away");
            check.accept(sees(b, false), "B's phone is gone for A after B put it away");
            sync.put("a-near-done", "1");
            hold(false);
            ctx.runOnClient(c -> c.disconnectWithProgressScreen());
            TwoClients.waitFor(ctx, () -> MinecraftClient.getInstance().world == null, 400);
            ctx.setScreen(TitleScreen::new);
        } finally {
            mojang.stop(0);
        }
    }

    /** B opens its own world, which has no companion. */
    void runB() {
        check.accept(sync.await(ctx, "a-session", 3000) != null, "A answers for Mojang");
        link("B");
        try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
            sp.getClientWorld().waitForChunksRender();
            int port;
            try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
            check.accept(sp.getServer().computeOnServer(s -> {
                s.setOnlineMode(false); // test world only: A is an offline dev account
                return ((IntegratedServer) s).openToLan(GameMode.SURVIVAL, false, port);
            }), "B's world is open to LAN");
            sync.put("b-lan", String.valueOf(port));
            UUID a = UUID.fromString(sync.await(ctx, "a-near", 3000));
            sp.getServer().runOnServer(s -> { // face to face
                ServerPlayerEntity ap = null, bp = null;
                for (ServerPlayerEntity p : s.getPlayerManager().getPlayerList()) { if (p.getUuid().equals(a)) ap = p; else bp = p; }
                bp.teleport(s.getOverworld(), bp.getX(), bp.getY(), bp.getZ(), java.util.Set.of(), 0, 0, false);
                ap.teleport(s.getOverworld(), bp.getX(), bp.getY(), bp.getZ() + 2.5, java.util.Set.of(), 180, 0, false);
            });
            hold(true);
            sync.put("b-near", ctx.computeOnClient(c -> c.player.getUuid()).toString());
            check.accept(sync.await(ctx, "a-holds", 1200) != null, "A takes its phone out");
            check.accept(sees(a, true), "B sees the phone in A's hand without the companion");
            ctx.waitTicks(20);
            ctx.takeScreenshot("craftphone-two-b-03-sees-a-without-companion");
            hold(false);
            sync.put("b-saw", "1");
            sync.await(ctx, "a-near-done", 1200);
            ctx.waitTicks(40); // A leaves first
        }
    }

    private static UUID offlineId(String name) { return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)); }

    private boolean sees(UUID player, boolean held) { return TwoClients.waitFor(ctx, () -> (HeldPhones.get(player) != null) == held, SEEN_TICKS); }

    private void hold(boolean held) {
        PhoneHold.State want = held ? PhoneHold.State.HELD : PhoneHold.State.STORED;
        if (ctx.computeOnClient(c -> HeldPhoneController.get().hold().state()) != want) ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        check.accept(TwoClients.waitFor(ctx, () -> HeldPhoneController.get().hold().state() == want, 100), held ? "phone in hand" : "phone put away");
    }

    /** What the link button does, without the game's own sign-in with Mojang, which a test player doesn't have. */
    private void link(String who) {
        ctx.runOnClient(c -> {
            var backend = PhoneOS.get().backend();
            backend.post("/api/v1/minecraft/link/start", null).thenCompose(r -> {
                JsonObject b = r.getAsJsonObject().deepCopy();
                b.addProperty("username", c.getSession().getUsername());
                return backend.post("/api/v1/minecraft/link/verify", b);
            }).thenAccept(me -> backend.updateMe(me.getAsJsonObject()));
        });
        check.accept(TwoClients.waitFor(ctx, () -> { JsonObject me = PhoneOS.get().backend().me();
            return me != null && me.has("minecraftVerified") && me.get("minecraftVerified").getAsBoolean(); }, 200), who + " linked a Minecraft account");
    }
}
