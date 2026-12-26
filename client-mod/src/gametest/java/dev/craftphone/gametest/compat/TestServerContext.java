//? file <1.21.4
package dev.craftphone.gametest.compat;

import net.minecraft.server.MinecraftServer;
import org.apache.commons.lang3.function.FailableConsumer;
import org.apache.commons.lang3.function.FailableFunction;

/** Fabric's interface of this name. */
public class TestServerContext {
    private final MinecraftServer server;

    TestServerContext(MinecraftServer server) { this.server = server; }

    public <E extends Throwable> void runOnServer(FailableConsumer<MinecraftServer, E> action) throws E {
        computeOnServer(s -> { action.accept(s); return null; });
    }

    @SuppressWarnings("unchecked")
    public <T, E extends Throwable> T computeOnServer(FailableFunction<MinecraftServer, T, E> function) throws E {
        Object[] result = new Object[1];
        Throwable[] failure = new Throwable[1];
        server.submit(() -> {
            try { result[0] = function.apply(server); } catch (Throwable t) { failure[0] = t; }
        }).join();
        if (failure[0] != null) throw (E) failure[0];
        return (T) result[0];
    }
}
