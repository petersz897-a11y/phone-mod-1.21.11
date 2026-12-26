//? file <1.21.4
package dev.craftphone.gametest.compat;

import net.minecraft.server.MinecraftServer;

/** Fabric's interface of this name; see {@link TestWorldBuilder#createServer}. */
public abstract class TestDedicatedServerContext extends TestServerContext implements AutoCloseable {
    TestDedicatedServerContext(MinecraftServer server) { super(server); }
    public abstract TestServerConnection connect();
    @Override public abstract void close();
}
