//? file <1.21.4
package dev.craftphone.gametest.compat;

/** Fabric's interface of this name; its in-game test tool only exists from 1.21.4 on. */
public interface FabricClientGameTest {
    void runTest(ClientGameTestContext ctx);
}
