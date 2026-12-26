//? file <1.21.4
package dev.craftphone.gametest.compat;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.TitleScreen;

/** Fabric's interface of this name. */
public final class TestSingleplayerContext implements AutoCloseable {
    private final ClientGameTestContext ctx;

    TestSingleplayerContext(ClientGameTestContext ctx) { this.ctx = ctx; }
    public TestClientWorldContext getClientWorld() { return new TestClientWorldContext(ctx); }
    public TestServerContext getServer() { return new TestServerContext(MinecraftClient.getInstance().getServer()); }

    @Override public void close() {
        ctx.runOnClient(c -> {
            if (c.world != null) c.world.disconnect();
            c.disconnect();
            c.setScreen(new TitleScreen());
        });
        ctx.waitTick();
    }
}
