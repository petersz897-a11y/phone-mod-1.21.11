package dev.craftphone.gametest;

import dev.craftphone.net.BackendClient;
import dev.craftphone.net.LocalServer;
import dev.craftphone.os.PhoneClock;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.record.RecordingRegions;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalTime;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.imageio.ImageIO;

/** Icons, the 12-hour clock and, with -PserverDir, an account server that nobody started. */
final class LookCheck {
    private static final int SERVER_TICKS = 1200;

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    LookCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) { this.ctx = ctx; this.check = check; this.log = log; }

    void run() {
        ctx.setScreen(PhoneScreen::new);
        ctx.runOnClient(c -> { PhoneOS.get().unlock(""); PhoneOS.get().goHome(); });
        ctx.waitTicks(20);
        ctx.takeScreenshot("craftphone-95-icons");
        shade();
        clock();
        if (ctx.computeOnClient(c -> LocalServer.installed())) server();
        else log.accept("SKIP the server that starts by itself (needs -PserverDir=<folder with craftphone-backend.jar>)");
        ctx.setScreen(() -> null);
    }

    /** Without notifications the lower half of the shade is empty, so anything bright there is the home screen below. */
    private void shade() {
        ctx.runOnClient(c -> PhoneOS.get().notifications().clear());
        clickStatusBar();
        BufferedImage window;
        try { window = ImageIO.read(ctx.takeScreenshot("craftphone-95-shade").toFile()); } catch (IOException e) { throw new UncheckedIOException(e); }
        int h = window.getHeight(), bright = 0;
        for (int[] rows : new int[][]{{118, 140}, {223, 233}, {317, 330}, {520, 800}}) // above, between and below the switches and the text; thousandths of the height
            for (int y = h * rows[0] / 1000; y < h * rows[1] / 1000; y++)
                for (int x = window.getWidth() / 2 - h * 18 / 100; x < window.getWidth() / 2 + h * 18 / 100; x++)
                    if ((window.getRGB(x, y) >> 8 & 0xFF) > 0x70) bright++;
        check.accept(bright == 0, "nothing of the home screen shows through the notification shade (" + bright + " bright pixels)");
        clickStatusBar();
    }

    private void clickStatusBar() {
        double[] at = ctx.computeOnClient(c -> {
            Rect r = RecordingRegions.phone2d();
            double k = c.getWindow().getScaleFactor();
            return new double[]{(r.cx() + 20) * k, (r.y() + 4) * k};
        });
        ctx.getInput().setCursorPos(at[0], at[1]);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(20);
    }

    private void clock() {
        LocalTime evening = LocalTime.of(21, 5);
        check.accept("21:05".equals(ctx.computeOnClient(c -> PhoneClock.time(evening))), "24-hour clock by default");
        click12h();
        check.accept("9:05 PM".equals(ctx.computeOnClient(c -> PhoneClock.time(evening))), "the switch in Settings, Appearance gives a 12-hour clock");
        ctx.takeScreenshot("craftphone-96-12h-setting");
        ctx.runOnClient(c -> PhoneOS.get().open("clock"));
        ctx.waitTicks(10);
        ctx.takeScreenshot("craftphone-96-12h-clock-app");
        ctx.runOnClient(c -> PhoneOS.get().goHome());
        ctx.waitTicks(10);
        ctx.takeScreenshot("craftphone-96-12h-home");
        ctx.runOnClient(c -> PhoneOS.get().lock());
        ctx.waitTicks(10);
        ctx.takeScreenshot("craftphone-96-12h-lock");
        ctx.runOnClient(c -> PhoneOS.get().unlock(""));
        click12h();
        check.accept("21:05".equals(ctx.computeOnClient(c -> PhoneClock.time(evening))), "and back to 24 hours");
    }

    private void click12h() {
        ctx.runOnClient(c -> PhoneOS.get().open("settings", "appearance"));
        ctx.waitTicks(10);
        double[] phone = ctx.computeOnClient(c -> new double[]{c.getWindow().getScaledWidth() / 2.0, c.getWindow().getScaledHeight() / 2.0, c.getWindow().getScaleFactor()});
        ctx.getInput().setCursorPos(phone[0] * phone[2], phone[1] * phone[2]);
        for (int i = 0; i < 12; i++) ctx.getInput().scroll(-1); // it is the last one
        ctx.waitTicks(10);
        Rect r = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen("12-hour clock"));
        check.accept(r != null, "the 12-hour clock switch is on the page");
        ctx.getInput().setCursorPos((r.cx() + 0.5) * phone[2], (r.cy() + 0.5) * phone[2]);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(10);
    }

    private void server() {
        ctx.runOnClient(c -> {
            PhoneOS.get().settings().backendUrl = "http://localhost:18088";
            PhoneOS.get().open("profile");
            PhoneOS.get().backend().register("look_" + System.currentTimeMillis() % 1_000_000, "Look", "look-pass-123", "");
        });
        ctx.waitTicks(10);
        check.accept(ctx.computeOnClient(c -> LocalServer.starting()), "nothing answers at localhost: the phone starts the server");
        ctx.takeScreenshot("craftphone-97-server-starting");
        int waited = 0;
        while (waited++ < SERVER_TICKS && !ctx.computeOnClient(c -> PhoneOS.get().backend().state() == BackendClient.State.ONLINE)) ctx.waitTicks(1);
        check.accept(waited < SERVER_TICKS, "a new account is online on it after " + waited / 20 + " s, without starting anything by hand");
        ctx.waitTicks(10);
        ctx.takeScreenshot("craftphone-97-server-online");
        ctx.runOnClient(c -> PhoneOS.get().backend().logout());
    }
}
