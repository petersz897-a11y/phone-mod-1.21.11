//? file <1.21.4
package dev.craftphone.gametest.compat;

/** Fabric's interface of this name; see {@link TestWorldBuilder#createServer}. */
public interface TestServerConnection extends AutoCloseable {
    TestClientWorldContext getClientWorld();
    @Override void close();
}
