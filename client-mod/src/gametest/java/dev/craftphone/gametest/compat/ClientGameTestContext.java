//? file <1.21.4
package dev.craftphone.gametest.compat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.util.ScreenshotRecorder;
import org.apache.commons.lang3.function.FailableConsumer;
import org.apache.commons.lang3.function.FailableFunction;

/** Fabric's interface of this name, as far as the tests use it. For the test thread; the game stands still between the waits. */
public final class ClientGameTestContext {
    private final TestInput input = new TestInput(this);
    private int screenshots;

    public TestInput getInput() { return input; }
    public TestWorldBuilder worldBuilder() { return new TestWorldBuilder(this); }
    public void waitTick() { GameTestTool.waitTick(); }
    public void waitTicks(int ticks) { for (int i = 0; i < ticks; i++) waitTick(); }
    public void setScreen(Supplier<Screen> screen) { runOnClient(c -> c.setScreen(screen.get())); }

    public <E extends Throwable> void runOnClient(FailableConsumer<MinecraftClient, E> action) throws E {
        computeOnClient(c -> { action.accept(c); return null; });
    }

    @SuppressWarnings("unchecked")
    public <T, E extends Throwable> T computeOnClient(FailableFunction<MinecraftClient, T, E> function) throws E {
        Object[] result = new Object[1];
        Throwable[] failure = new Throwable[1];
        GameTestTool.runOnClient(() -> {
            try { result[0] = function.apply(MinecraftClient.getInstance()); } catch (Throwable t) { failure[0] = t; }
        });
        if (failure[0] != null) throw (E) failure[0];
        return (T) result[0];
    }

    /** Draws the game as it is now and saves that picture. */
    public Path takeScreenshot(String name) {
        Path file = MinecraftClient.getInstance().runDirectory.toPath().resolve("screenshots").resolve(String.format("%04d_%s.png", screenshots++, name));
        runOnClient(c -> {
            c.getFramebuffer().beginWrite(true);
            //? if <1.19.4
            //- com.mojang.blaze3d.systems.RenderSystem.getModelViewStack().push(); // as the game does around a frame, which leaves it changed
            //? end
            c.gameRenderer.render(RenderTickCounter.ONE, true);
            //? if <1.19.4
            //- com.mojang.blaze3d.systems.RenderSystem.getModelViewStack().pop();
            //- com.mojang.blaze3d.systems.RenderSystem.applyModelViewMatrix();
            //? end
            try (NativeImage image = ScreenshotRecorder.takeScreenshot(c.getFramebuffer())) {
                Files.createDirectories(file.getParent());
                image.writeTo(file);
            } catch (IOException e) { throw new UncheckedIOException(e); }
        });
        return file;
    }

    void waitFor(String what, FailableFunction<MinecraftClient, Boolean, RuntimeException> condition, int ticks) {
        for (int i = 0; i < ticks; i++) {
            if (computeOnClient(condition)) return;
            waitTick();
        }
        throw new AssertionError("Waited too long: " + what);
    }
}
