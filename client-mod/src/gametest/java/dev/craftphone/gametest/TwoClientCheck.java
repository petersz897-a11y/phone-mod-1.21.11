package dev.craftphone.gametest;

import com.google.gson.JsonObject;
import dev.craftphone.apps.DiscoverApp;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.HeldPhones;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.GameMode;
import org.lwjgl.glfw.GLFW;

import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Two real Minecraft clients with PhoneOS, each in its own world (two different servers; A's has the companion,
 * B's has not): they find each other through Discover, become friends, see each other's status, chat, call, and
 * then B joins A's world, where A sees B holding the phone through the companion.
 */
final class TwoClientCheck {
    private final ClientGameTestContext ctx;
    private final String base;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    TwoClientCheck(ClientGameTestContext ctx, String base, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.base = base; this.check = check; this.log = log;
        this.leaks = new LeakCheck(ctx, check);
    }

    private long bIdSeen;
    private final LeakCheck leaks;

    private DiscoverApp discover() { return (DiscoverApp) PhoneOS.get().currentApp(); }

    void run() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String aName = "pa_" + suffix, bName = "pb_" + suffix;
        Path gameDir = FabricLoader.getInstance().getGameDir();
        Path syncDir = gameDir.resolveSibling("twoclient-" + suffix);
        Files.createDirectories(syncDir);
        TwoClients.Sync sync = new TwoClients.Sync(syncDir);
        Process b = TwoClients.launchClientB(gameDir.resolveSibling("clientGameTestB-" + suffix), syncDir, base, bName);
        log.accept("launched client B (log: " + syncDir.resolve("client-b.log") + ")");
        try {
            TwoClients.register(ctx, base, aName, "Alex");
            check.accept(ctx.computeOnClient(c -> PhoneOS.get().backend().signedIn()), "A registered a PhoneOS account");
            TwoClients.patchMe(ctx, "{\"showStatus\":\"everyone\",\"shareServer\":\"friends\"}");
            ctx.runOnClient(c -> {
                PhoneOS.get().settings().shareServerAddress = true;
                PhoneOS.get().settings().noiseSuppression = false; // the test tone is steady: noise to it
                PhoneOS.get().settings().callVolume = 0;
                PhoneOS.get().settings().directVoice = LeakCheck.captureDir() == null; // that test listens at the server
                PhoneOS.get().calls().setTestSource(TwoClients.TONE);
            });
            long aId = ctx.computeOnClient(c -> PhoneOS.get().backend().myId());
            try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
                sp.getClientWorld().waitForChunksRender();
                check.accept(ctx.computeOnClient(c -> HeldPhoneController.get().companionPresent()), "A's world runs WITH the server companion");
                String bIdText = sync.await(ctx, "b-ready", 4000);
                if (bIdText == null && b.isAlive()) { // it stood still while starting once in some hundred starts: where?
                    new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "jstack").toString(), "-l", "" + b.pid()).redirectErrorStream(true)
                            .redirectOutput(syncDir.resolve("client-b-threads.txt").toFile()).start().waitFor(30, java.util.concurrent.TimeUnit.SECONDS);
                }
                check.accept(bIdText != null, "client B started, registered and is in its own world");
                long bId = Long.parseLong(bIdText.strip());
                bIdSeen = bId;

                // Discover B from a different server, through the PhoneOS backend.
                TwoClients.openPhone(ctx, "discover", null);
                ctx.runOnClient(c -> discover().search(bName));
                check.accept(TwoClients.waitFor(ctx, () -> discover().shows(bId), 200), "A finds B by username in Discover");
                ctx.runOnClient(c -> discover().search("Blake"));
                check.accept(TwoClients.waitFor(ctx, () -> discover().shows(bId), 200), "A finds B by display name");
                ctx.takeScreenshot("craftphone-two-a-01-discover");
                JsonObject v = TwoClients.view(ctx, bId);
                check.accept(v.has("online") && v.get("online").getAsBoolean(), "A sees B online (B shows status to everyone)");
                check.accept(v.has("inMinecraft") && v.get("inMinecraft").getAsBoolean(), "A sees B is in Minecraft, on another server");
                check.accept(!v.has("server"), "B's server is hidden from A while they are not friends");

                // Profile -> Add friend button.
                ctx.runOnClient(c -> discover().openTarget("user:" + bId));
                ctx.waitTicks(20);
                ctx.takeScreenshot("craftphone-two-a-02-profile");
                check.accept(TwoClients.click(ctx, "Add friend"), "A taps Add friend on B's profile");
                sync.put("a-ready", String.valueOf(aId));
                check.accept(sync.await(ctx, "b-accepted", 3000) != null, "B accepted");
                check.accept(TwoClients.waitFor(ctx, () -> TwoClients.hasNotification("accepted your request"), 400), "A notified that B accepted");
                v = TwoClients.view(ctx, bId);
                check.accept("friend".equals(v.get("relationship").getAsString()), "A and B are friends");
                check.accept("Singleplayer".equals(v.has("server") ? v.get("server").getAsString() : ""), "as a friend, A now sees where B plays");
                ctx.runOnClient(c -> PhoneOS.get().open("discover", "user:" + bId));
                ctx.waitTicks(20);
                ctx.takeScreenshot("craftphone-two-a-03-friend-profile");

                // Chat across servers.
                TwoClients.openPhone(ctx, "messages", "user:" + bId);
                ctx.waitTicks(30);
                ctx.getInput().typeChars("Hi from server A");
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
                check.accept(sync.await(ctx, "b-replied", 3000) != null, "B received the message and replied");
                check.accept(replyArrived(bId), "A received B's reply (shown in the open chat)");
                ctx.takeScreenshot("craftphone-two-a-04-chat");
                long chat = TwoClients.directChat(ctx, bId);
                String number = TwoClients.encrypted(ctx, e -> e.safetyNumber(chat, bId));
                check.accept(number != null && number.matches("(\\d{5} ){11}\\d{5}"), "A has a safety number for the encrypted chat with B");
                sync.put("a-number", number);
                check.accept(sync.await(ctx, "b-number", 1200) != null, "B's phone shows the same safety number");
                check.accept(TwoClients.click(ctx, "Encryption status"), "A opens the chat's encryption screen");
                ctx.waitTicks(20);
                ctx.takeScreenshot("craftphone-two-a-04b-safety-number");
                check.accept(TwoClients.click(ctx, "The numbers match"), "A marks B's safety number as compared");
                check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().backend().encryption(chat).verified().contains(bId), 100), "A's phone remembers that B is verified");
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
                new GamesCheck(ctx, check).withFriend(sync, true, bId);

                // Call B, while already recording gameplay.
                dev.craftphone.record.Recorder early = RecordingConsentCheck.available() ? RecordingConsentCheck.startBeforeCall(ctx, check) : null;
                if (early == null) log.accept("SKIPPED recording consent checks: no FFmpeg");
                sync.put("a-rec-available", String.valueOf(early != null));
                ctx.runOnClient(c -> PhoneOS.get().backend().post("/api/v1/conversations/direct", body("userId", bId))
                        .thenAccept(r -> PhoneOS.get().calls().start(r.getAsJsonObject().get("id").getAsLong())));
                check.accept(sync.await(ctx, "b-in-call", 1500) != null, "B answered A's call");
                check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL, 200), "A is in the call with B");
                ctx.waitTicks(40);
                // Different servers: the call stays on the PhoneOS relay even though A's server has Simple Voice Chat.
                check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().audioRoute()) == dev.craftphone.video.AudioRoute.CRAFTPHONE_VOICE,
                        "A and B on different servers: A's call audio uses PhoneOS's own voice");
                if (LeakCheck.captureDir() == null) {
                    check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().directAudio(), 400), "A's sound goes straight to B, not through the server");
                    long direct = ctx.computeOnClient(c -> PhoneOS.get().calls().directPacketsReceived());
                    check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().directPacketsReceived() > direct + 50, 200), "A hears B over the direct connection");
                }
                TwoClients.encryptedCall(ctx, "A", bId, check);
                ctx.takeScreenshot("craftphone-two-a-04c-encrypted-call");
                if (LeakCheck.captureDir() != null) leaks.addKeys(chat, ctx.computeOnClient(c -> PhoneOS.get().calls().callId()));
                if (early != null) RecordingConsentCheck.runA(ctx, sync, check, early);
                if (TwoClients.restartDir() != null) {
                    check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().audioPacketsReceived() > 50, 400), "A hears B before the restart");
                    sync.put("a-restart", "1");
                    check.accept(sync.await(ctx, "b-restart-ready", 400) != null, "B is ready for the backend restart");
                    new TwoClients.Sync(TwoClients.restartDir()).put("kill", "1");
                    TwoClients.surviveBackendRestart(ctx, "A", check);
                    check.accept(sync.await(ctx, "b-restart-ok", 2400) != null, "B got back into the call too");
                }
                if (SvcCheck.active()) {
                    check.accept(Boolean.TRUE.equals(ctx.computeOnClient(c -> dev.craftphone.svc.SvcClient.serverSvc())), "A's own server: companion with Simple Voice Chat");
                    String why = ctx.computeOnClient(c -> dev.craftphone.svc.SvcClient.detail());
                    check.accept(why.contains("not on this server"), "companion keeps the relay because B is elsewhere: '" + why + "'");
                }
                ctx.runOnClient(c -> PhoneOS.get().calls().hangUp());
                check.accept(TwoClients.waitFor(ctx, () -> !PhoneOS.get().calls().active(), 100), "A hung up");
                ctx.setScreen(() -> null);

                // Video calls: synthetic pattern, group of three, then the real webcams.
                if (!Boolean.getBoolean("craftphone.skipVideo")) new VideoCallCheck(ctx, sync, check, log).runA(bId, base);
                else log.accept("SKIP video calls (-Dcraftphone.skipVideo)");

                // Status changes are seen by friends.
                TwoClients.patchMe(ctx, "{\"status\":\"busy\"}");
                ctx.waitTicks(10);

                // Same server: open A's world to LAN, B joins (companion installed here).
                int port;
                try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
                boolean opened = sp.getServer().computeOnServer(s -> {
                    s.setOnlineMode(false); // test world only: B is an offline dev account
                    return ((IntegratedServer) s).openToLan(GameMode.SURVIVAL, false, port);
                });
                check.accept(opened, "A's world is open to LAN on port " + port);
                sync.put("a-lan", String.valueOf(port));
                check.accept(sync.await(ctx, "b-joined", 3000) != null, "B joined A's world and took its phone out");
                UUID bUuid = sp.getServer().computeOnServer(s -> {
                    for (ServerPlayerEntity p : s.getPlayerManager().getPlayerList()) if (p.getGameProfile().name().equals("PhoneB")) return p.getUuid();
                    return null;
                });
                check.accept(bUuid != null, "B is a player on A's server");
                check.accept(TwoClients.waitFor(ctx, () -> HeldPhones.get(bUuid) != null, 200), "A's client knows B holds a phone (companion relay)");
                // Put B in front of A, facing A, and look.
                sp.getServer().runOnServer(s -> {
                    ServerPlayerEntity a = null, bp = null;
                    for (ServerPlayerEntity p : s.getPlayerManager().getPlayerList()) { if (p.getUuid().equals(bUuid)) bp = p; else a = p; }
                    a.teleport(s.getOverworld(), a.getX(), a.getY(), a.getZ(), java.util.Set.of(), 0, 0, false);
                    bp.teleport(s.getOverworld(), a.getX(), a.getY(), a.getZ() + 2.5, java.util.Set.of(), 180, 0, false);
                });
                ctx.waitTicks(40);
                ctx.takeScreenshot("craftphone-two-a-05-sees-b-holding-phone");
                if (SvcCheck.active()) new SvcCheck(ctx, sync, check, log).runA("lan", sp.getServer(), bId);
                sync.put("a-done", "1");
            }
            if (SvcCheck.active()) dedicatedServer(sync, bIdSeen);
            if (NearbyPhoneCheck.on()) new NearbyPhoneCheck(ctx, sync, check).runA();
            String bResult = sync.await(ctx, "b-result", 2400);
            check.accept(bResult != null && bResult.startsWith("PASS"), "client B's own checks: " + bResult);
            if (LeakCheck.captureDir() != null) leaks.scan("A's game folder", gameDir, aName); // before signing out, which clears the profile it looks for
        } finally {
            if (!b.waitFor(90, TimeUnit.SECONDS)) b.destroy();
            ctx.runOnClient(c -> PhoneOS.get().calls().setTestSource(null));
            TwoClients.forgetKey(ctx);
            ctx.runOnClient(c -> PhoneOS.get().backend().logout());
            ctx.setScreen(() -> null);
        }
        Path captured = LeakCheck.captureDir();
        if (captured != null) {
            leaks.listenAtTheRelay(captured.resolve("wire"));
            leaks.addText("a=fingerprint:sha-256"); // the video's keys are tied to these: the server must not see or swap them
            leaks.scan("everything the server received and sent", captured.resolve("wire"), LeakCheck.OLD_PLAIN_MESSAGE);

            Files.createFile(captured.resolve("stop-backend"));
            check.accept(new TwoClients.Sync(captured).await(ctx, "backend-stopped", 600) != null, "backend stopped, so its database can be read");
            leaks.scan("the server's database", captured.resolve("db"), LeakCheck.OLD_PLAIN_MESSAGE);
            leaks.scan("the server's log", captured.resolve("backend.log"), "Started CraftPhoneBackend");
        }
        log.accept("two-client checks done");
    }

    /** A real dedicated server (in this JVM) with Simple Voice Chat + the companion; A and B both connect over the network. */
    private void dedicatedServer(TwoClients.Sync sync, long bId) throws java.io.IOException {
        int port;
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        java.util.Properties props = new java.util.Properties();
        props.setProperty("online-mode", "false"); // dev accounts
        props.setProperty("server-port", String.valueOf(port));
        props.setProperty("max-players", "4"); // the test server defaults to one slot
        try (net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext ds = ctx.worldBuilder().createServer(props);
             net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection conn = ds.connect()) {
            conn.getClientWorld().waitForChunksRender();
            check.accept(ds.computeOnServer(s -> s instanceof net.minecraft.server.dedicated.MinecraftDedicatedServer), "dedicated server running on port " + port + ", A connected");
            sync.put("a-ded", String.valueOf(port));
            check.accept(sync.await(ctx, "b-ded-joined", 3000) != null, "B connected to the dedicated server");
            new SvcCheck(ctx, sync, check, log).runA("dedicated", ds, bId);
            sync.put("a-ded-done", "1");
            sync.await(ctx, "b-ded-left", 1200);
        }
    }

    /** The chat with B is open on A's phone, so the reply shows there instead of as a notification: read the conversation. */
    private boolean replyArrived(long bId) {
        for (int i = 0; i < 60; i++) {
            String[] text = {null};
            ctx.runOnClient(c -> PhoneOS.get().backend().post("/api/v1/conversations/direct", body("userId", bId))
                    .thenCompose(r -> PhoneOS.get().backend().get("/api/v1/conversations/" + r.getAsJsonObject().get("id").getAsLong() + "/messages"))
                    .thenAccept(r -> text[0] = r.toString()));
            ctx.waitTicks(10);
            if (text[0] != null && text[0].contains("Hi back from server B")) return true;
        }
        return false;
    }

    private static JsonObject body(String k, long v) { JsonObject o = new JsonObject(); o.addProperty(k, v); return o; }
}
