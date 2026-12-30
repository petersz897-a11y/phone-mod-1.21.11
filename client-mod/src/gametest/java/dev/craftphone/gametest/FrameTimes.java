package dev.craftphone.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.util.Identifier;

import java.util.Locale;

/** How long the game takes for every picture it draws, with its speed not limited. */
final class FrameTimes {
    private FrameTimes() {}

    record Result(double median, double slow, double longest) {
        @Override public String toString() {
            return String.format(Locale.ROOT, "%.0f fps (picture %.2f ms, slowest hundredth %.2f ms, longest %.1f ms)", 1000 / median, median, slow, longest);
        }
    }

    private static final long[] AT = new long[200_000];
    private static int count = -1; // -1: not measuring
    private static boolean registered;

    static Result measure(ClientGameTestContext ctx, int ticks) { return measure(ctx, ticks, () -> {}); }

    /** @param act what is done at the start, and for {@code ticks} afterwards */
    static Result measure(ClientGameTestContext ctx, int ticks, Runnable act) {
        int cap = ctx.computeOnClient(c -> c.options.getMaxFps().getValue());
        boolean vsync = ctx.computeOnClient(c -> c.options.getEnableVsync().getValue());
        ctx.runOnClient(c -> {
            if (!registered) HudElementRegistry.addLast(Identifier.of("craftphone-gametest", "frame_times"), (d, t) -> { if (count >= 0 && count < AT.length) AT[count++] = System.nanoTime(); });
            registered = true;
            c.options.getMaxFps().setValue(260); // unlimited
            c.options.getEnableVsync().setValue(false);
        });
        ctx.waitTicks(10);
        ctx.runOnClient(c -> count = 0);
        act.run();
        ctx.waitTicks(ticks);
        return ctx.computeOnClient(c -> {
            double[] ms = new double[Math.max(1, count - 1)];
            for (int i = 1; i < count; i++) ms[i - 1] = (AT[i] - AT[i - 1]) / 1e6;
            count = -1;
            c.options.getMaxFps().setValue(cap);
            c.options.getEnableVsync().setValue(vsync);
            java.util.Arrays.sort(ms);
            return new Result(ms[ms.length / 2], ms[ms.length * 99 / 100], ms[ms.length - 1]);
        });
    }
}
