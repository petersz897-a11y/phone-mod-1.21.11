//? file <1.21.4
package dev.craftphone.gametest.compat;

import dev.craftphone.gametest.CraftPhoneClientGameTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;

/**
 * Runs the in-game tests on versions Fabric's own tool doesn't exist for. The test has its own thread and takes turns with the
 * game: before each game tick the game stands still until the test waits for the next one.
 */
public final class GameTestTool implements ClientModInitializer {
    private static final Runnable NEXT_TICK = () -> { };
    private static final SynchronousQueue<Runnable> TASKS = new SynchronousQueue<>();
    private static final Semaphore TICKED = new Semaphore(0);
    private static boolean started;
    private static volatile boolean finished;
    private static volatile Throwable failure;

    public static boolean enabled() { return System.getProperty("fabric.client.gametest") != null; }

    /** The options Fabric's tool sets; the game reads them right after this. */
    @Override public void onInitializeClient() {
        Path options = FabricLoader.getInstance().getGameDir().resolve("options.txt");
        if (!enabled() || Files.exists(options)) return;
        try {
            Files.writeString(options, "version:" + SharedConstants.getGameVersion().getSaveVersion().getId() + "\n"
                    + "onboardAccessibility:false\ntutorialStep:none\nskipMultiplayerWarning:true\njoinedFirstServer:true\npauseOnLostFocus:false\n"
                    + "renderClouds:\"false\"\nrenderDistance:5\nsoundCategory_music:0.0\ninactivityFpsLimit:\"minimized\"\n");
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    /** Render thread, before a tick. */
    public static void beforeTick(MinecraftClient c) {
        if (failure != null) throw new RuntimeException("The in-game test failed", failure);
        if (finished || !started && c.getOverlay() != null) return;
        if (!started) {
            started = true;
            Thread t = new Thread(GameTestTool::run, "Test thread");
            t.setDaemon(true);
            t.start();
        }
        TICKED.release();
        try {
            for (Runnable task = TASKS.take(); task != NEXT_TICK; task = TASKS.take()) task.run();
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static void run() {
        TICKED.acquireUninterruptibly();
        try {
            new CraftPhoneClientGameTest().runTest(new ClientGameTestContext());
            runOnClient(() -> MinecraftClient.getInstance().scheduleStop());
        } catch (Throwable t) {
            failure = t;
        }
        finished = true;
        put(NEXT_TICK);
    }

    static void waitTick() {
        put(NEXT_TICK);
        TICKED.acquireUninterruptibly();
    }

    static void runOnClient(Runnable task) {
        Semaphore done = new Semaphore(0);
        put(() -> { try { task.run(); } finally { done.release(); } });
        done.acquireUninterruptibly();
    }

    /** Selects a hotbar slot; players have a method for it from 1.21.2 on. */
    //? if <1.21.2
    //- public static void select(net.minecraft.entity.player.PlayerEntity player, int slot) { player.getInventory().selectedSlot = slot; }
    //? end

    private static void put(Runnable task) {
        try { TASKS.put(task); } catch (InterruptedException e) { throw new IllegalStateException(e); }
    }
}
