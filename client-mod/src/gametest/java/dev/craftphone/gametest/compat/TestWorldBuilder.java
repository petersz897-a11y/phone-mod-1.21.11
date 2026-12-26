//? file <1.21.4
package dev.craftphone.gametest.compat;

import java.util.Properties;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.resource.DataConfiguration;
import net.minecraft.world.Difficulty;
import net.minecraft.world.GameMode;
import net.minecraft.world.GameRules;
import net.minecraft.world.gen.GeneratorOptions;
import net.minecraft.world.gen.WorldPresets;
import net.minecraft.world.level.LevelInfo;

/** Fabric's interface of this name: a flat survival world without mobs, weather or passing time. */
public final class TestWorldBuilder {
    private static int worlds;
    private final ClientGameTestContext ctx;

    TestWorldBuilder(ClientGameTestContext ctx) { this.ctx = ctx; }

    public TestSingleplayerContext create() {
        String name = "Test world " + ProcessHandle.current().pid() + " " + ++worlds;
        ctx.runOnClient(c -> {
            GameRules rules = new GameRules(DataConfiguration.SAFE_MODE.enabledFeatures());
            rules.get(GameRules.DO_DAYLIGHT_CYCLE).set(false, null);
            rules.get(GameRules.DO_WEATHER_CYCLE).set(false, null);
            rules.get(GameRules.DO_MOB_SPAWNING).set(false, null);
            //? if >=1.19.3
            c.createIntegratedServerLoader().createAndStart(name, new LevelInfo(name, GameMode.SURVIVAL, false, Difficulty.NORMAL, false, rules, DataConfiguration.SAFE_MODE),
                    new GeneratorOptions(1, false, false), r -> r.getOrThrow(RegistryKeys.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createDimensionsRegistryHolder(), c.currentScreen);
            //? else
            //- var registries = net.minecraft.util.registry.DynamicRegistryManager.createAndLoad().toImmutable();
            //- c.createIntegratedServerLoader().createAndStart(name, new LevelInfo(name, GameMode.SURVIVAL, false, Difficulty.NORMAL, false, rules, DataPackSettings.SAFE_MODE),
            //-         registries, registries.get(net.minecraft.util.registry.Registry.WORLD_PRESET_KEY).get(WorldPresets.FLAT).createGeneratorOptions(1, false, false));
            //? end
        });
        ctx.waitFor("the world to open", c -> c.world != null && c.player != null && c.currentScreen == null, 1200);
        return new TestSingleplayerContext(ctx);
    }

    public TestDedicatedServerContext createServer(Properties properties) {
        throw new UnsupportedOperationException("The checks on a dedicated server need Minecraft 1.21.4 or newer");
    }
}
