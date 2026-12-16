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
    static boolean click(ClientGameTestContext ctx, String label) {
        ctx.waitTicks(2);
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
            PhoneOS.get().backend().register(user, display, "two-client-password");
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
        cmd.add("-Dcraftphone.role=B");
        cmd.add("-Dcraftphone.sync=" + sync.toAbsolutePath());
        cmd.add("-Dcraftphone.testBackend=" + backend);
        cmd.add("-Dcraftphone.bname=" + bName);
        cmd.add("-Dcraftphone.companion.disabled=true"); // B's own world runs without the server companion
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
