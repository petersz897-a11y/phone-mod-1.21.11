package dev.craftphone.gametest;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.render.PhoneLayer;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.option.Perspective;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * How smoothly the phone opens and closes, measured on every frame the game really draws: where the phone's top edge
 * is, and when. Catches stops in the middle, jumps and hitches.
 */
final class PhoneMotionCheck {
    /** When (without the waiting for the test tool), the top edge, how far left and right edge are apart from the middle, and all the waiting so far. */
    private record Sample(long nanos, float top, float side, long waited) {
        float to(Sample o) { return Math.max(Math.abs(top - o.top), Math.abs(side - o.side)); }
    }

    private static final List<Sample> SAMPLES = new ArrayList<>();
    /** A single hitch can come from the PC; in most rounds means it is ours. */
    private static final double TYPICAL_GAP_MS = 20, FIRST_GAP_MS = 30;
    private static final double TAKE_OUT_GAP_MS = 12, TAKE_OUT_LEAP = 0.015;
    private static volatile boolean recording;
    private static boolean registered;
    private static final long LATE_NANOS = 8_000_000;
    private static volatile long lastPicture, waited; // nanoseconds
    private double longestMs; // of all pictures since the key was pressed
    private float biggestLeap; // the most its speed changed from one picture to the next, in windows per picture

    private final List<Double> gaps = new ArrayList<>();
    private double firstMs = -1; // the longest gap of the first round, also before the phone comes into view

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    PhoneMotionCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.check = check; this.log = log;
    }

    private PhoneHold.State state() { return ctx.computeOnClient(c -> HeldPhoneController.get().hold().state()); }

    private void waitFor(BooleanSupplier cond, int maxTicks) {
        for (int i = 0; i < maxTicks && !cond.getAsBoolean(); i++) ctx.waitTick();
    }

    void run() {
        int[] size = ctx.computeOnClient(c -> new int[]{c.getWindow().getWidth(), c.getWindow().getHeight()});
        ctx.runOnClient(c -> {
            if (!registered) HudElementRegistry.addLast(Identifier.of("craftphone-gametest", "motion"), (d, t) -> {
                float[] b = PhoneLayer.bounds();
                long now = System.nanoTime(), held = waited;
                lastPicture = now;
                if (recording) SAMPLES.add(new Sample(now - held, b == null ? Float.NaN : b[1] / c.getWindow().getScaledHeight(), b == null ? 0 : (b[2] - b[0]) / c.getWindow().getScaledHeight(), held));
            });
            if (!registered) watchTestTool(Thread.currentThread());
            registered = true;
            Settings s = PhoneOS.get().settings();
            s.liveScreen = true; s.smoothEdges = true; s.reducedMotion = false; s.animationSpeed = 1;
            c.options.setPerspective(Perspective.FIRST_PERSON);
            if (PhoneOS.get().locked()) PhoneOS.get().unlock(null);
            PhoneOS.get().goHome();
        });
        ctx.setScreen(() -> null);
        ctx.getInput().resizeWindow(1920, 1080);
        int cap = ctx.computeOnClient(c -> c.options.getMaxFps().getValue());
        boolean vsync = ctx.computeOnClient(c -> c.options.getEnableVsync().getValue());
        ctx.runOnClient(c -> { c.options.getMaxFps().setValue(240); c.options.getEnableVsync().setValue(false); });
        if (state() == PhoneHold.State.HELD) ctx.runOnClient(c -> HeldPhoneController.get().toggleHeld()); // left in the hand by an earlier check
        ctx.waitTicks(140); // chunks, and the phone's textures released: the next opening starts cold
        for (int round = 0; round < 3; round++) {
            measure("open from the pocket " + round, () -> ctx.getInput().pressKey(dev.craftphone.CraftPhoneClient.toggleKey()), PhoneHold.State.OPEN);
            measure("close into the pocket " + round, () -> ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE), PhoneHold.State.STORED);
        }
        for (int[] window : new int[][]{{1920, 1080}, {3840, 2160}}) {
            ctx.getInput().resizeWindow(window[0], window[1]);
            ctx.waitTicks(60); // made anew for this size, unseen
            int made = PhoneLayer.timesMade();
            List<Double> starts = new ArrayList<>(), jumps = new ArrayList<>();
            for (int round = 0; round < 4; round++) {
                ctx.waitTicks(round == 0 ? 0 : 60); // long enough in the pocket for everything of the phone to be given back
                String at = " at " + window[1] + "p, round " + round;
                measure("take out" + at, () -> ctx.runOnClient(c -> HeldPhoneController.get().toggleHeld()), PhoneHold.State.HELD);
                starts.add(longestMs);
                jumps.add((double) biggestLeap);
                measure("put away" + at, () -> ctx.runOnClient(c -> HeldPhoneController.get().toggleHeld()), PhoneHold.State.STORED);
            }
            check.accept(PhoneLayer.timesMade() == made, window[1] + "p: its graphics memory is made once, not every time it comes out");
            if (CraftPhoneClientGameTest.NO_GPU) continue;
            check.accept(median(starts) < TAKE_OUT_GAP_MS, String.format("%dp: taking the phone out never stops the game (typical longest picture %.1f ms, the first time %.1f ms)", window[1], median(starts), starts.get(0)));
            check.accept(median(jumps) < TAKE_OUT_LEAP, String.format("%dp: and it comes up without a jump (typical biggest change of speed %.1f%% of the window)", window[1], median(jumps) * 100));
        }
        ctx.getInput().resizeWindow(1920, 1080);
        // Only says something when nothing has used the phone before, as with -PgametestOnly=motion.
        if (!CraftPhoneClientGameTest.NO_GPU) check.accept(firstMs < FIRST_GAP_MS, String.format("the first time doesn't freeze the game (longest gap %.1f ms)", firstMs));
        double typical = median(gaps);
        if (!CraftPhoneClientGameTest.NO_GPU) check.accept(typical < TYPICAL_GAP_MS, String.format("opening and closing without hitches (typical longest gap %.1f ms)", typical));
        ctx.runOnClient(c -> { c.options.getMaxFps().setValue(cap); c.options.getEnableVsync().setValue(vsync); });
        ctx.getInput().resizeWindow(size[0], size[1]);
        ctx.waitTicks(3);
    }

    /**
     * Fabric's test tool lets the game, its world and the test go on only together, at every tick. Now and then that takes it
     * 20 ms, which no player ever waits: a late picture counts without the time the game stood in there.
     */
    private static void watchTestTool(Thread render) {
        Thread watch = new Thread(() -> {
            for (long last = System.nanoTime(); ; ) {
                java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
                long now = System.nanoTime();
                if (recording && now - lastPicture > LATE_NANOS && java.util.Arrays.stream(render.getStackTrace()).anyMatch(e -> e.getClassName().endsWith(".ThreadingImpl") && e.getMethodName().equals("enterPhase")))
                    waited += now - Math.max(last, lastPicture);
                last = now;
            }
        }, "test tool watch");
        watch.setDaemon(true);
        watch.start();
    }

    private static double median(List<Double> of) { return of.stream().sorted().skip((of.size() - 1) / 2).findFirst().orElse(Double.MAX_VALUE); }

    private static long gcMillis() {
        return java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionTime).sum();
    }

    private void measure(String what, Runnable act, PhoneHold.State end) {
        ctx.runOnClient(c -> { SAMPLES.clear(); recording = true; });
        long gc = gcMillis(), before = System.nanoTime();
        act.run();
        waitFor(() -> state() == end, 60);
        ctx.waitTicks(12);
        List<Sample> all = ctx.computeOnClient(c -> { recording = false; return List.copyOf(SAMPLES); });
        gc = gcMillis() - gc;
        StringBuilder slow = new StringBuilder();
        for (int i = 1; i < all.size(); i++) { double g = (all.get(i).nanos() - all.get(i - 1).nanos()) / 1e6; if (g > 8) slow.append(String.format("%.0f ms at %.0f, ", g, (all.get(i - 1).nanos() - before) / 1e6)); }
        log.accept("MOTION slow pictures of " + what + ": " + slow);
        if (!all.isEmpty()) log.accept(String.format("MOTION waited for the test tool during %s: %.0f ms", what, (all.get(all.size() - 1).waited() - all.get(0).waited()) / 1e6));
        check.accept(state() == end, what + ": reached " + end);
        longestMs = 0;
        for (int i = 1; i < all.size(); i++) longestMs = Math.max(longestMs, (all.get(i).nanos() - all.get(i - 1).nanos()) / 1e6);
        if (firstMs < 0) firstMs = longestMs;
        List<Sample> seen = all.stream().filter(s -> !Float.isNaN(s.top()) && s.top() < 1).toList();
        if (seen.size() < 3) { check.accept(false, what + ": only " + seen.size() + " pictures with the phone in view"); return; }
        float way = 0, biggest = 0, lastUp = Float.NaN;
        biggestLeap = 0;
        int moving = 0;
        long worst = 0, worstAt = 0, first = seen.get(0).nanos();
        double longestStillMs = 0;
        int lastMove = 0, firstMove = -1, still = 0; // still: where it was when it last got anywhere
        for (int i = 1; i < seen.size(); i++) {
            if (firstMove < 0 && seen.get(i).to(seen.get(i - 1)) > 0.0004f) firstMove = i;
            if (seen.get(i).to(seen.get(seen.size() - 1)) > 0.01f) lastMove = i; // from here on it only comes to rest
        }
        for (int i = Math.max(1, firstMove); i <= lastMove; i++) {
            float step = seen.get(i).to(seen.get(i - 1));
            way += step;
            float up = seen.get(i - 1).top() - seen.get(i).top(); // not its width: that leaps when a corner comes into the window
            boolean heldUp = seen.get(i).waited() != seen.get(i - 1).waited(); // then it moved on for longer than one picture
            if (!Float.isNaN(lastUp) && !heldUp) biggestLeap = Math.max(biggestLeap, Math.abs(up - lastUp));
            lastUp = heldUp ? Float.NaN : up;
            biggest = Math.max(biggest, Math.abs(up));
            long gap = seen.get(i).nanos() - seen.get(i - 1).nanos();
            if (gap > worst) { worst = gap; worstAt = seen.get(i - 1).nanos(); }
            if (step > 0.0004f) moving++;
            if (i == Math.max(1, firstMove) || seen.get(i).to(seen.get(still)) > 0.001f) still = i;
            longestStillMs = Math.max(longestStillMs, (seen.get(i).nanos() - seen.get(still).nanos()) / 1e6);
        }
        gaps.add(worst / 1e6);
        double ms = (seen.get(lastMove).nanos() - seen.get(Math.max(0, firstMove - 1)).nanos()) / 1e6;
        log.accept(String.format("MOTION %s: %d pictures in %.0f ms (%.0f per second), first after %.0f ms, longest gap %.1f ms (at %.0f ms, memory clean-up %d ms), biggest step %.1f%% of the window, longest standstill %.0f ms, way %.2f",
                what, moving, ms, moving / ms * 1000, (first - before) / 1e6, worst / 1e6, (worstAt - first) / 1e6, gc, biggest * 100, longestStillMs, way));
        check.accept(longestStillMs < 25, String.format("%s: one movement without a stop in the middle (longest standstill %.0f ms)", what, longestStillMs));
        StringBuilder path = new StringBuilder();
        for (int i = 0, n = Math.max(1, lastMove / 40); i <= lastMove; i += n) path.append(String.format("%.0f:%.3f ", (seen.get(i).nanos() - first) / 1e6, seen.get(i).top()));
        log.accept("MOTION path " + path);
    }
}
