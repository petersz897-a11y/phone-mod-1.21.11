package dev.craftphone.gametest;

import com.google.gson.JsonObject;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.Notification;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Shared helpers for the two-client test: a file mailbox between the two games, UI clicks, waiting, and launching client B. */
final class TwoClients {
    private TwoClients() {}

    /** Tiny mailbox in a folder both game processes can see. */
    record Sync(Path dir) {
        void put(String name, String value) {
            try {
                Path tmp = dir.resolve(name + ".tmp");
                Files.writeString(tmp, value);
                Files.move(tmp, dir.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) { throw new RuntimeException(e); }
        }

        /** Waits for a message from the other game; null on timeout. */
        String await(ClientGameTestContext ctx, String name, int maxTicks) {
            Path p = dir.resolve(name);
            for (int i = 0; i < maxTicks; i++) {
                if (Files.exists(p)) try { return Files.readString(p); } catch (IOException ignored) {}
                ctx.waitTick();
            }
            return null;
        }
    }

    /** Test microphone: a quiet 440 Hz tone (never the real microphone; both clients play at volume 0). */
    static final dev.craftphone.voice.AudioEngine.FrameSource TONE = new dev.craftphone.voice.AudioEngine.FrameSource() {
        private int n;
        public boolean read(short[] frame) {
            for (int i = 0; i < frame.length; i++) frame[i] = (short) (4000 * Math.sin(2 * Math.PI * 440 * n++ / 48000.0));
            n %= 48000;
            return true;
        }
    };

    /** Folder shared with the outside script that kills and restarts the backend; null = that phase is skipped. */
    static Path restartDir() { String d = System.getProperty("craftphone.restartDir"); return d == null ? null : Path.of(d); }

    /** In a call while the backend process is killed and restarted: notices, gets back into the same call, audio flows again. */
    static void surviveBackendRestart(ClientGameTestContext ctx, String who, java.util.function.BiConsumer<Boolean, String> check) {
        long id = ctx.computeOnClient(c -> PhoneOS.get().calls().callId()), key = ctx.computeOnClient(c -> PhoneOS.get().calls().audioKeyId());
        check.accept(waitFor(ctx, () -> PhoneOS.get().backend().state() != BackendClient.State.ONLINE, 1200), who + " notices the killed backend");
        long chat = ctx.computeOnClient(c -> PhoneOS.get().calls().call().get("conversationId").getAsLong());
        String text = "Written by " + who + " without a server";
        ctx.runOnClient(c -> PhoneOS.get().backend().outbox().add(chat, text, null, null));
        ctx.waitTicks(20);
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().backend().outbox().waiting()) == 1, who + "'s text waits while the server is away");
        check.accept(waitFor(ctx, () -> PhoneOS.get().backend().state() == BackendClient.State.ONLINE, 2400), who + " reconnects to the restarted backend");
        check.accept(waitFor(ctx, () -> PhoneOS.get().backend().outbox().waiting() == 0 && PhoneOS.get().backend().outbox().of(chat).isEmpty(), 600), who + "'s waiting text was sent by itself afterwards");
        long t0 = System.nanoTime(), before = ctx.computeOnClient(c -> PhoneOS.get().calls().audioPacketsReceived());
        check.accept(waitFor(ctx, () -> PhoneOS.get().calls().audioPacketsReceived() > before + 50, 1200), who + " hears the other side again after the restart");
        long ms = (System.nanoTime() - t0) / 1_000_000;
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().callId() == id && PhoneOS.get().calls().state() == dev.craftphone.voice.CallManager.State.IN_CALL),
                who + " is still in the same call " + id + " (audio back " + ms + " ms after reconnecting)");
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().joinedCount()) == 2, who + ": two participants, no duplicates");
        // audioPacketsReceived counts only frames that decrypted, so what is heard above was encrypted.
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().endToEnd() && PhoneOS.get().calls().protection().startsWith("End-to-end encrypted")),
                who + "'s call screen after the restart says: " + ctx.computeOnClient(c -> PhoneOS.get().calls().protection()));
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().audioKeyId()) != key, who + " sends with a new random key id after the restart");
    }

    /** Asks this client's encryption something and waits for the answer. */
    static <T> T encrypted(ClientGameTestContext ctx, java.util.function.Function<dev.craftphone.e2ee.E2ee, java.util.concurrent.CompletableFuture<T>> action) {
        java.util.concurrent.CompletableFuture<T> f = ctx.computeOnClient(c -> PhoneOS.get().backend().encrypted(action));
        for (int i = 0; i < 400 && !f.isDone(); i++) ctx.waitTick();
        return f.getNow(null);
    }

    /** Removes this test account's key from the real credential store. The running session keeps working. */
    static void forgetKey(ClientGameTestContext ctx) {
        if (ctx.computeOnClient(c -> PhoneOS.get().backend().signedIn())) encrypted(ctx, dev.craftphone.e2ee.E2eeSecrets::forget);
    }

    static long directChat(ClientGameTestContext ctx, long user) {
        long[] id = {-1};
        JsonObject b = new JsonObject();
        b.addProperty("userId", user);
        ctx.runOnClient(c -> PhoneOS.get().backend().post("/api/v1/conversations/direct", b).thenAccept(r -> id[0] = r.getAsJsonObject().get("id").getAsLong()));
        for (int i = 0; i < 100 && id[0] < 0; i++) ctx.waitTick();
        return id[0];
    }

    /** In a call over PhoneOS's relay: the sound is encrypted, says so, and the other side's tone is heard. */
    static void encryptedCall(ClientGameTestContext ctx, String who, long other, java.util.function.BiConsumer<Boolean, String> check) {
        check.accept(waitFor(ctx, () -> PhoneOS.get().calls().endToEnd() && PhoneOS.get().calls().protection().startsWith("End-to-end encrypted"), 300),
                who + "'s call screen says: " + ctx.computeOnClient(c -> PhoneOS.get().calls().protection()));
        check.accept(waitFor(ctx, () -> PhoneOS.get().calls().audioPacketsReceived() > 50 && PhoneOS.get().calls().engine() != null
                && PhoneOS.get().calls().engine().speakerLevel(other) > 0.05, 400), who + " hears the other side's tone in the encrypted call");
    }

    static boolean waitFor(ClientGameTestContext ctx, BooleanSupplier onClient, int maxTicks) {
        for (int i = 0; i < maxTicks; i++) {
            if (ctx.computeOnClient(c -> onClient.getAsBoolean())) return true;
            ctx.waitTick();
        }
        return false;
    }

    static boolean hasNotification(String text) {
        for (Notification n : PhoneOS.get().notifications().all()) if ((n.title() + " " + n.body()).contains(text)) return true;
        return false;
    }

    /** Clicks a button the phone drew in the last frame, with the real mouse. */
    /** Until the phone is where it stays: it goes down to the hand when the player starts to move, and up again some time after. */
    static void settled(ClientGameTestContext ctx) {
        ctx.waitTicks(3); // until the phone knows that the player moves
        for (int i = 0; i < 80 && !ctx.computeOnClient(c -> {
            float aside = dev.craftphone.hold.HeldPhoneController.get().hold().aside();
            return dev.craftphone.hold.Walking.onTheMove() ? aside > 0.998f : aside < 0.002f;
        }); i++) ctx.waitTick();
    }

    static boolean click(ClientGameTestContext ctx, String label) {
        ctx.waitTicks(2);
        settled(ctx);
        Rect r = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen(label)); // on the raised 3D phone or the flat one
        if (r == null) return false;
        double scale = ctx.computeOnClient(c -> c.getWindow().getScaleFactor());
        ctx.getInput().setCursorPos((r.cx() + 0.5) * scale, (r.cy() + 0.5) * scale);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
        return true;
    }

    static void openPhone(ClientGameTestContext ctx, String app, String target) {
        if (!ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen)) ctx.setScreen(PhoneScreen::new);
        ctx.runOnClient(c -> {
            if (PhoneOS.get().locked()) PhoneOS.get().unlock("");
            if (target == null) PhoneOS.get().open(app); else PhoneOS.get().open(app, target);
        });
        ctx.waitTicks(25); // opening animation
    }

    static void register(ClientGameTestContext ctx, String base, String user, String display) {
        ctx.runOnClient(c -> {
            if (PhoneOS.get().backend().signedIn()) PhoneOS.get().backend().logout();
            PhoneOS.get().settings().backendUrl = base;
            PhoneOS.get().backend().register(user, display, "two-client-password", "");
        });
        waitFor(ctx, () -> PhoneOS.get().backend().state() == BackendClient.State.ONLINE, 300);
    }

    static void patchMe(ClientGameTestContext ctx, String json) {
        ctx.runOnClient(c -> PhoneOS.get().backend().patch("/api/v1/users/me", com.google.gson.JsonParser.parseString(json).getAsJsonObject())
                .thenAccept(r -> PhoneOS.get().backend().updateMe(r.getAsJsonObject())));
        ctx.waitTicks(10);
    }

    /** Fetches a user as this client sees them (through the client's own backend connection). */
    static JsonObject view(ClientGameTestContext ctx, long id) {
        JsonObject[] out = {null};
        ctx.runOnClient(c -> PhoneOS.get().backend().get("/api/v1/users/" + id).thenAccept(r -> out[0] = r.getAsJsonObject()));
        for (int i = 0; i < 100 && out[0] == null; i++) ctx.waitTick();
        return out[0] == null ? new JsonObject() : out[0];
    }

    /** Launches a second Minecraft client (same build, own game folder) running {@link ClientB}. */
    static Process launchClientB(Path runDir, Path sync, String backend, String bName) throws IOException {
        Files.createDirectories(runDir);
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>();
        cmd.add(java);
        for (String a : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (a.startsWith("-agentlib:jdwp") || a.startsWith("-Dcraftphone.")) continue;
            cmd.add(a);
        }
        if (restartDir() != null) cmd.add("-Dcraftphone.restartDir=" + restartDir());
        if (LeakCheck.captureDir() != null) cmd.add("-Dcraftphone.captureDir=" + LeakCheck.captureDir());
        cmd.add("-Dcraftphone.role=B");
        if (System.getProperty("craftphone.serverDir") != null) cmd.add("-Dcraftphone.serverDir=" + System.getProperty("craftphone.serverDir")); // never the player's own server
        cmd.add("-Dcraftphone.sync=" + sync.toAbsolutePath());
        cmd.add("-Dcraftphone.testBackend=" + backend);
        cmd.add("-Dcraftphone.bname=" + bName);
        cmd.add("-Dcraftphone.companion.disabled=true"); // B's own world runs without the server companion
        if (NearbyPhoneCheck.on()) cmd.add("-Dcraftphone.testSession=" + System.getProperty("craftphone.testSession"));
        if (Boolean.getBoolean("craftphone.noWebcam")) cmd.add("-Dcraftphone.noWebcam=true");
        if (Boolean.getBoolean("craftphone.skipVideo")) cmd.add("-Dcraftphone.skipVideo=true");
        // Simple Voice Chat (when loaded): same client config as A (mic muted, volume 0, onboarding done), see build.gradle.
        Path svcConfig = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("config/voicechat/voicechat-client.properties");
        if (Files.exists(svcConfig)) {
            Files.createDirectories(runDir.resolve("config/voicechat"));
            Files.copy(svcConfig, runDir.resolve("config/voicechat/voicechat-client.properties"), StandardCopyOption.REPLACE_EXISTING);
        }
        Path argFile = sync.resolve("b-classpath.args");
        Files.writeString(argFile, "-cp \"" + System.getProperty("java.class.path").replace('\\', '/') + "\"");
        cmd.add("@" + argFile.toAbsolutePath());
        String[] main = System.getProperty("sun.java.command").split(" ");
        for (String m : main) cmd.add(m);
        cmd.add("--username");
        cmd.add("PhoneB");
        return new ProcessBuilder(cmd).directory(runDir.toFile()).redirectErrorStream(true)
                .redirectOutput(sync.resolve("client-b.log").toFile()).start();
    }
}
