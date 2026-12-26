package dev.craftphone.gametest;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.voice.AudioEngine;
import dev.craftphone.voice.PushToTalk;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screen.multiplayer.DirectConnectScreen;
import net.minecraft.client.gui.screen.option.OptionsScreen;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Push-to-talk during a live call (test tone instead of the microphone): the key held with the phone open and closed
 * starts and stops transmission, packets reach the friend, typing suppresses it, toggle mode, the other-screens option,
 * and the microphone state shown to the player.
 */
final class PushToTalkCheck {
    private static final int KEY = GLFW.GLFW_KEY_V;
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private final BlockingQueue<ByteBuffer> heard;

    PushToTalkCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log, BlockingQueue<ByteBuffer> heard) {
        this.ctx = ctx; this.check = check; this.log = log; this.heard = heard;
    }

    private boolean transmitting() { return ctx.computeOnClient(c -> { AudioEngine e = PhoneOS.get().calls().engine(); return e != null && e.transmitting(); }); }
    private PushToTalk.MicState mic() { return ctx.computeOnClient(c -> PushToTalk.micState(PhoneOS.get().calls())); }
    private long sent() { return ctx.computeOnClient(c -> PhoneOS.get().calls().engine().packetsSent()); }

    /** Packets the friend receives in the next {@code ms} milliseconds. */
    private int friendHears(long ms) throws InterruptedException {
        heard.clear();
        Thread.sleep(ms);
        return heard.size();
    }

    private void bind(int code) {
        ctx.runOnClient(c -> {
            KeyBinding k = PushToTalk.key();
            k.setBoundKey(code == GLFW.GLFW_KEY_UNKNOWN ? InputUtil.UNKNOWN_KEY : InputUtil.Type.KEYSYM.createFromCode(code));
            KeyBinding.updateKeysByCode();
        });
    }

    void run() throws InterruptedException {
        bind(KEY);
        ctx.runOnClient(c -> {
            var s = PhoneOS.get().settings();
            s.pushToTalk = true; s.pushToTalkMode = "hold"; s.pushToTalkInOtherScreens = true;
            PhoneOS.get().calls().settingsChanged();
            PhoneDisplay.live().blur();
        });
        if (!ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen)) ctx.setScreen(PhoneScreen::new);
        ctx.waitTicks(5);
        check.accept(!transmitting() && mic() == PushToTalk.MicState.IDLE, "push-to-talk on, key up: not transmitting (mic idle)");
        Thread.sleep(1200);
        check.accept(friendHears(400) == 0, "friend hears nothing while the key is up");

        // Phone open: hold, then release.
        ctx.getInput().holdKey(KEY);
        ctx.waitTicks(4);
        long before = sent();
        check.accept(transmitting() && mic() == PushToTalk.MicState.TALKING, "phone open: holding V transmits (mic talking)");
        int got = friendHears(1500);
        check.accept(got >= 30 && sent() > before, "phone open: friend received " + got + " packets in 1.5 s");
        ctx.takeScreenshot("craftphone-50-ptt-talking-phone-open");
        ctx.getInput().releaseKey(KEY);
        ctx.waitTicks(2);
        Thread.sleep(60); // late ticks run back to back; the audio thread looks at the key every 20 ms
        check.accept(!transmitting(), "phone open: releasing V stops at once (within 2 ticks)");
        Thread.sleep(1200); // packets already in flight, also on the bad network of e2ee-test.sh
        check.accept(friendHears(400) == 0, "phone open: nothing sent after release");

        // Phone closed.
        ctx.setScreen(() -> null);
        ctx.waitTicks(3);
        ctx.getInput().holdKey(KEY);
        ctx.waitTicks(4);
        check.accept(transmitting(), "phone closed: holding V transmits");
        got = friendHears(1500);
        check.accept(got >= 30, "phone closed: friend received " + got + " packets in 1.5 s");
        ctx.takeScreenshot("craftphone-51-ptt-hud-talking");
        ctx.getInput().releaseKey(KEY);
        ctx.waitTicks(2);
        Thread.sleep(60); // as above
        check.accept(!transmitting(), "phone closed: release stops at once");

        // Typing suppresses it: a phone text field, and a vanilla text field.
        ctx.setScreen(PhoneScreen::new);
        ctx.runOnClient(c -> PhoneOS.get().open("search"));
        ctx.waitTicks(5);
        check.accept(ctx.computeOnClient(c -> PhoneDisplay.live().typing()), "phone search field has focus");
        ctx.getInput().holdKey(KEY);
        ctx.waitTicks(4);
        check.accept(!transmitting() && !ctx.computeOnClient(c -> PushToTalk.talking()), "typing in a phone text field: V does not transmit");
        ctx.getInput().releaseKey(KEY);
        ctx.runOnClient(c -> { PhoneDisplay.live().blur(); PhoneOS.get().closeApp("search"); });
        ctx.setScreen(() -> new DirectConnectScreen(null, ok -> {}, new ServerInfo("x", "", ServerInfo.ServerType.OTHER)));
        ctx.waitTicks(3);
        ctx.getInput().holdKey(KEY);
        ctx.waitTicks(4);
        check.accept(!transmitting(), "a focused vanilla text field (Direct Connect): V does not transmit");
        ctx.getInput().releaseKey(KEY);

        // Other screens: allowed by default, blocked when the option is off.
        ctx.setScreen(() -> new OptionsScreen(null, net.minecraft.client.MinecraftClient.getInstance().options));
        ctx.waitTicks(3);
        ctx.getInput().holdKey(KEY);
        ctx.waitTicks(4);
        check.accept(transmitting(), "another menu (Options) open: V transmits by default");
        ctx.getInput().releaseKey(KEY);
        ctx.runOnClient(c -> PhoneOS.get().settings().pushToTalkInOtherScreens = false);
        ctx.waitTicks(2);
        ctx.getInput().holdKey(KEY);
        ctx.waitTicks(4);
        check.accept(!transmitting(), "with 'Also in other menus' off, the Options screen blocks it");
        ctx.getInput().releaseKey(KEY);
        ctx.runOnClient(c -> PhoneOS.get().settings().pushToTalkInOtherScreens = true);
        ctx.setScreen(() -> null);
        ctx.waitTicks(2);

        // Toggle mode.
        ctx.runOnClient(c -> PhoneOS.get().settings().pushToTalkMode = "toggle");
        ctx.getInput().pressKey(KEY);
        ctx.waitTicks(4);
        check.accept(transmitting(), "toggle mode: a press starts talking and it stays on");
        ctx.getInput().pressKey(KEY);
        ctx.waitTicks(3);
        check.accept(!transmitting(), "toggle mode: a second press stops");
        ctx.runOnClient(c -> PhoneOS.get().settings().pushToTalkMode = "hold");

        // Muted beats push-to-talk.
        ctx.runOnClient(c -> PhoneOS.get().calls().toggleMute());
        ctx.getInput().holdKey(KEY);
        ctx.waitTicks(4);
        check.accept(!transmitting() && mic() == PushToTalk.MicState.MUTED, "muted: holding V sends nothing (mic muted)");
        ctx.getInput().releaseKey(KEY);
        ctx.runOnClient(c -> PhoneOS.get().calls().toggleMute());

        ctx.runOnClient(c -> { PhoneOS.get().settings().pushToTalk = false; PhoneOS.get().calls().settingsChanged(); });
        bind(GLFW.GLFW_KEY_UNKNOWN);
        ctx.waitTicks(4);
        check.accept(transmitting(), "push-to-talk off again: open mic transmits");
        log.accept("push-to-talk checks done");
    }
}
