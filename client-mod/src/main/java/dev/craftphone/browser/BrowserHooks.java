package dev.craftphone.browser;

import dev.craftphone.render.LiveScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/** Engine housekeeping: events and idle release every tick, full shutdown on world exit and game exit. */
public final class BrowserHooks {
    private static boolean inWorld;

    private BrowserHooks() {}

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(c -> {
            // Leaving a world frees Chromium entirely; open tabs come back (reloaded) the next time the browser is shown.
            // Watched here rather than through the disconnect event, which in game tests also fired while joining.
            boolean now = c.world != null;
            if (inWorld && !now) {
                org.slf4j.LoggerFactory.getLogger("CraftPhone").info("[CraftPhone] Left the world: freeing the browser");
                BrowserEngine.get().stop();
            }
            inWorld = now;
            BrowserEngine.get().tick();
            if (PageView.frameWaiting()) LiveScreen.markDirty(); // new page pixels: refresh the held phone's screen
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> BrowserEngine.get().stop());
    }
}
