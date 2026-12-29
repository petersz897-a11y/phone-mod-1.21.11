package dev.craftphone.gametest;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The second Minecraft client ("Blake", game folder clientGameTestB). Plays in its own singleplayer world whose server
 * has no CraftPhone companion, so it is on a different server from client A; later it joins A's world (with companion).
 */
final class ClientB {
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private final LeakCheck leaks;
    private final TwoClients.Sync sync = new TwoClients.Sync(Path.of(System.getProperty("craftphone.sync")));
    private final String base = System.getProperty("craftphone.testBackend"), me = System.getProperty("craftphone.bname");

    ClientB(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.check = check; this.log = log;
        this.leaks = new LeakCheck(ctx, check);
    }

    void run() {
        try {
            script();
            sync.put("b-result", "PASS");
        } catch (Throwable t) {
            sync.put("b-result", "FAIL " + t.getMessage());
            throw t;
        }
    }

    private void script() {
        TwoClients.register(ctx, base, me, "Blake");
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().backend().signedIn()), "B registered a CraftPhone account");
        TwoClients.patchMe(ctx, "{\"showStatus\":\"everyone\",\"shareServer\":\"friends\"}");
        ctx.runOnClient(c -> {
            PhoneOS.get().settings().shareServerAddress = true;
            PhoneOS.get().settings().noiseSuppression = false; // the test tone is steady: noise to it
            PhoneOS.get().settings().callVolume = 0;
            PhoneOS.get().calls().setTestSource(TwoClients.TONE); // never open the real microphone
        });
        long myId = ctx.computeOnClient(c -> PhoneOS.get().backend().myId());
        long aId;
        try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
            sp.getClientWorld().waitForChunksRender();
            ctx.waitTicks(20);
            check.accept(!ctx.computeOnClient(c -> HeldPhoneController.get().companionPresent()), "B's world runs WITHOUT the server companion");
            sync.put("b-ready", String.valueOf(myId));

            // A finds B and sends a friend request; B is notified and accepts from A's profile.
            aId = Long.parseLong(sync.await(ctx, "a-ready", 3000));
            check.accept(TwoClients.waitFor(ctx, () -> TwoClients.hasNotification("wants to be friends"), 1200), "B notified of A's friend request");
            TwoClients.openPhone(ctx, "discover", "user:" + aId);
            ctx.waitTicks(20);
            ctx.takeScreenshot("craftphone-two-b-01-request-profile");
            check.accept(TwoClients.click(ctx, "Accept"), "B taps Accept on A's profile");
            boolean friends = false;
            for (int i = 0; i < 30 && !friends; i++) { friends = "friend".equals(TwoClients.view(ctx, aId).get("relationship").getAsString()); if (!friends) ctx.waitTicks(10); }
            check.accept(friends, "B and A are friends");
            sync.put("b-accepted", "1");

            // Messages across servers.
            check.accept(TwoClients.waitFor(ctx, () -> TwoClients.hasNotification("Hi from server A"), 1200), "B notified of A's message");
            TwoClients.openPhone(ctx, "messages", "user:" + aId);
            ctx.waitTicks(30);
            ctx.getInput().typeChars("Hi back from server B");
            ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
            ctx.waitTicks(20);
            ctx.takeScreenshot("craftphone-two-b-02-chat");
            sync.put("b-replied", "1");
            long chat = TwoClients.directChat(ctx, aId);
            String number = sync.await(ctx, "a-number", 1200);
            check.accept(number != null && number.equals(TwoClients.encrypted(ctx, e -> e.safetyNumber(chat, aId))), "B's phone shows the same safety number as A's");
            sync.put("b-number", "1");
            new GamesCheck(ctx, check).withFriend(sync, false, aId);

            // A calls B: answer on the call screen.
            check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.INCOMING, 1200), "B's phone rings");
            TwoClients.openPhone(ctx, "phone", null);
            ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
            check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL, 200), "B answered: in a call with A");
            sync.put("b-in-call", "1");
            ctx.waitTicks(20);
            check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().audioRoute()) == dev.craftphone.video.AudioRoute.CRAFTPHONE_VOICE, "B's own world (no shared server): call audio uses the CraftPhone relay");
            check.accept(ctx.computeOnClient(c -> dev.craftphone.svc.SvcClient.serverSvc()) == null, "B's own world has no companion: nothing routed through Simple Voice Chat");
            TwoClients.encryptedCall(ctx, "B", aId, check);
            if (LeakCheck.captureDir() != null) leaks.addKeys(chat, ctx.computeOnClient(c -> PhoneOS.get().calls().callId()));
            if ("true".equals(sync.await(ctx, "a-rec-available", 1200))) RecordingConsentCheck.runB(ctx, sync, check);
            if (TwoClients.restartDir() != null) {
                check.accept(sync.await(ctx, "a-restart", 1200) != null, "A starts the backend restart");
                sync.put("b-restart-ready", "1");
                TwoClients.surviveBackendRestart(ctx, "B", check);
                sync.put("b-restart-ok", "1");
            }
            check.accept(TwoClients.waitFor(ctx, () -> !PhoneOS.get().calls().active(), 1200), "call ended for B when A hung up");
            ctx.setScreen(() -> null);
            if (!Boolean.getBoolean("craftphone.skipVideo")) new VideoCallCheck(ctx, sync, check, log).runB(aId);

            String port = sync.await(ctx, "a-lan", 3000);
            check.accept(port != null, "A opened its world to LAN");
            ctx.waitTicks(5);
        }
        // Join A's world: same server, companion installed there.
        String port = sync.await(ctx, "a-lan", 10);
        ctx.runOnClient(c -> ConnectScreen.connect(new TitleScreen(), c, ServerAddress.parse("localhost:" + port),
                new ServerInfo("Server A", "localhost:" + port, ServerInfo.ServerType.LAN), false, null));
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get() != null && net.minecraft.client.MinecraftClient.getInstance().player != null
                && net.minecraft.client.MinecraftClient.getInstance().currentScreen == null, 1200), "B joined A's world");
        ctx.waitTicks(40);
        check.accept(ctx.computeOnClient(c -> HeldPhoneController.get().companionPresent()), "B sees the companion on A's server");
        ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        check.accept(TwoClients.waitFor(ctx, () -> HeldPhoneController.get().hold().state() == PhoneHold.State.HELD, 60), "B holds its phone on A's server");
        com.google.gson.JsonObject a = TwoClients.view(ctx, aId);
        check.accept("busy".equals(a.has("status") ? a.get("status").getAsString() : ""), "B sees A's status change to Busy");
        check.accept(a.has("inMinecraft") && a.get("inMinecraft").getAsBoolean(), "B sees A in Minecraft");
        sync.put("b-joined", "1");
        if (SvcCheck.active()) new SvcCheck(ctx, sync, check, log).runB("lan");
        sync.await(ctx, "a-done", 3000);
        ctx.runOnClient(c -> c.disconnectWithProgressScreen());
        TwoClients.waitFor(ctx, () -> net.minecraft.client.MinecraftClient.getInstance().world == null, 400);
        if (SvcCheck.active()) { // then a real dedicated server with Simple Voice Chat + companion
            String dport = sync.await(ctx, "a-ded", 3000);
            check.accept(dport != null, "A started a dedicated server");
            ctx.setScreen(TitleScreen::new);
            ctx.runOnClient(c -> ConnectScreen.connect(new TitleScreen(), c, ServerAddress.parse("localhost:" + dport),
                    new ServerInfo("Dedicated", "localhost:" + dport, ServerInfo.ServerType.OTHER), false, null));
            check.accept(TwoClients.waitFor(ctx, () -> net.minecraft.client.MinecraftClient.getInstance().player != null
                    && net.minecraft.client.MinecraftClient.getInstance().currentScreen == null, 1200), "B joined the dedicated server");
            ctx.waitTicks(20);
            sync.put("b-ded-joined", "1");
            new SvcCheck(ctx, sync, check, log).runB("dedicated");
            sync.await(ctx, "a-ded-done", 3000);
            ctx.runOnClient(c -> c.disconnectWithProgressScreen());
            TwoClients.waitFor(ctx, () -> net.minecraft.client.MinecraftClient.getInstance().world == null, 400);
            sync.put("b-ded-left", "1");
        }
        ctx.setScreen(TitleScreen::new);
        ctx.waitTicks(10);
        if (NearbyPhoneCheck.on()) new NearbyPhoneCheck(ctx, sync, check).runB();
        if (LeakCheck.captureDir() != null) {
            leaks.scan("everything the server received and sent (B's keys)", LeakCheck.captureDir().resolve("wire"), me);
            leaks.scan("B's game folder", net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir(), me);
        }
        TwoClients.forgetKey(ctx);
        ctx.runOnClient(c -> PhoneOS.get().backend().logout());
        log.accept("client B done");
    }
}
