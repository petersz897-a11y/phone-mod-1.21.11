package dev.craftphone.browser;

import dev.craftphone.render.LiveScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

/** Engine housekeeping: events and idle release every tick, full shutdown on world exit and game exit. */
public final class BrowserHooks {
    private BrowserHooks() {}

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(c -> {
            BrowserEngine.get().tick();
            if (PageView.frameWaiting()) LiveScreen.markDirty(); // new page pixels: refresh the held phone's screen
        });
        // Leaving a world frees Chromium entirely; open tabs come back (reloaded) the next time the browser is shown.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> BrowserEngine.get().stop()));
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> BrowserEngine.get().stop());
    }
}
