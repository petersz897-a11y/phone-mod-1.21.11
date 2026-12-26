//? file <1.21.4
package dev.craftphone.gametest.compat;

import net.minecraft.world.chunk.ChunkStatus;

/** Fabric's interface of this name, as far as the tests use it. */
public final class TestClientWorldContext {
    private static final int NEAR = 3; // chunks each way
    private final ClientGameTestContext ctx;

    TestClientWorldContext(ClientGameTestContext ctx) { this.ctx = ctx; }

    public void waitForChunksRender() {
        ctx.waitFor("the land to arrive", c -> {
            for (int x = -NEAR; x <= NEAR; x++) for (int z = -NEAR; z <= NEAR; z++)
                if (c.world.getChunkManager().getChunk(c.player.getChunkPos().x + x, c.player.getChunkPos().z + z, ChunkStatus.FULL, false) == null) return false;
            return true;
        }, 1200);
        ctx.waitTicks(2);
        ctx.waitFor("the land to be drawn", c -> c.worldRenderer.isTerrainRenderComplete(), 1200);
    }
}
