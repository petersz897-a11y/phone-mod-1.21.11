package dev.craftphone.gametest;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.hold.Walking;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.option.Perspective;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import org.lwjgl.glfw.GLFW;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.function.BiConsumer;

/** First person: one hand holds the phone, and the other one is only there with an item in it or to hold the phone on its side. */
final class HandsCheck {
    private static final int SLOT = 4;
    private static final double SEEN = 0.002; // part of the picture's half that a hand changes at least
    private static final int DIFFERENT = 24; // red, green and blue together; brown skin on dark grass differs by about 40

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;

    HandsCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check) { this.ctx = ctx; this.check = check; }

    /** An app that always wants the phone on its side, as a full screen video does. */
    private static final class Wide extends PhoneApp {
        @Override public void render(Ui ui, Rect area) {}
        @Override public boolean sideways() { return true; }
    }

    void run() {
        int[] size = ctx.computeOnClient(c -> new int[]{c.getWindow().getWidth(), c.getWindow().getHeight()});
        ctx.runOnClient(c -> {
            PhoneOS os = PhoneOS.get();
            os.settings().liveScreen = true;
            c.options.setPerspective(Perspective.FIRST_PERSON);
            c.player.getInventory().setSelectedSlot(SLOT);
            c.player.setPitch(0);
            if (os.locked()) os.unlock(null);
            os.goHome();
        });
        for (int[] to : new int[][]{{854, 480}, {1920, 1080}}) {
            ctx.getInput().resizeWindow(to[0], to[1]);
            hands(to[1] + "p", false);
        }
        ctx.getInput().resizeWindow(size[0], size[1]);
        ctx.runOnClient(c -> PhoneOS.get().settings().phoneInMainHand = true);
        hands("main hand", true);
        ctx.runOnClient(c -> PhoneOS.get().settings().phoneInMainHand = false);
        ctx.waitTicks(10);
    }

    private void hands(String at, boolean right) {
        ctx.setScreen(() -> null);
        if (ctx.computeOnClient(c -> HeldPhoneController.get().hold().state()) == PhoneHold.State.STORED) ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        hold(null);
        expect(at + ", in the hand", !right, right);
        if (!right) {
            hold(Items.TORCH);
            expect(at + ", a torch beside it", true, true);
        }
        hold(null);
        ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
        ctx.waitTicks(30);
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), at + ": the phone is open");
        expect(at + ", open", !right, right);
        turn(true);
        expect(at + ", on its side", true, true);
        moving(true);
        corner(at + ", on its side", right);
        expect(at + ", on its side while moving", !right, right);
        moving(false);
        expect(at + ", on its side again", true, true);
        turn(false);
        expect(at + ", upright again", !right, right);
        moving(true);
        corner(at + ", upright", right);
        expect(at + ", upright while moving", !right, right);
        moving(false);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitTicks(30);
    }

    /** The mouse turns the view, or the pointer is back. */
    private void moving(boolean on) {
        ctx.runOnClient(c -> {
            ((PhoneScreen) c.currentScreen).lookAround(on);
            if (on) Walking.look(30, 0);
        });
        ctx.waitTicks(30);
    }

    private void corner(String what, boolean right) {
        Rect b = ctx.computeOnClient(c -> LiveScreen.toWindow(new Rect(0, 0, LiveScreen.W, LiveScreen.H)));
        int[] gui = ctx.computeOnClient(c -> new int[]{c.getWindow().getScaledWidth(), c.getWindow().getScaledHeight()});
        check.accept((right ? b.x() > gui[0] * 0.5f : b.right() < gui[0] * 0.5f) && b.y() > gui[1] * 0.25f && b.x() > 0 && b.right() < gui[0] && b.bottom() <= gui[1],
                what + " while moving: its whole screen is in the lower " + (right ? "right" : "left") + " corner " + b + " of " + gui[0] + "x" + gui[1]);
    }

    private void hold(Item item) {
        ctx.runOnClient(c -> c.player.getInventory().setStack(SLOT, item == null ? ItemStack.EMPTY : new ItemStack(item))); // seen by this player only
        ctx.waitTicks(30);
    }

    @SuppressWarnings("unchecked")
    private void turn(boolean sideways) {
        ctx.runOnClient(c -> {
            PhoneOS os = PhoneOS.get();
            if (sideways) {
                try {
                    var running = PhoneOS.class.getDeclaredField("running");
                    running.setAccessible(true);
                    ((Map<String, PhoneApp>) running.get(os)).put("calculator", new Wide());
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
                os.open("calculator");
            } else os.closeApp("calculator");
            os.touch();
            LiveScreen.markDirty();
        });
        ctx.waitTicks(3);
        ctx.takeScreenshot("craftphone-60-hands-turning-" + sideways);
        ctx.waitTicks(27);
        check.accept(ctx.computeOnClient(c -> PhoneDisplay.live().sideways()) == sideways, sideways ? "the phone lies on its side" : "the phone is upright");
    }

    private void expect(String what, boolean left, boolean right) {
        BufferedImage with = picture("craftphone-60-hands-" + what.replaceAll("[^a-z0-9]+", "-"));
        boolean torch = ctx.computeOnClient(c -> !c.player.getMainHandStack().isEmpty());
        if (torch) hold(null);
        ctx.runOnClient(c -> c.player.setInvisible(true)); // nobody's hands
        ctx.waitTicks(3);
        BufferedImage without = picture("craftphone-61-nobody");
        ctx.runOnClient(c -> c.player.setInvisible(false));
        ctx.waitTicks(3);
        double l = changed(with, without, 0), r = changed(with, without, with.getWidth() / 2);
        check.accept(l > SEEN == left && r > SEEN == right, String.format("%s: %s (left %.2f%%, right %.2f%%)", what,
                left && right ? "something in both hands" : "one hand, on the " + (left ? "left" : "right"), 100 * l, 100 * r));
    }

    private BufferedImage picture(String name) {
        try {
            return ImageIO.read(ctx.takeScreenshot(name).toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Part of the lower half of the picture, from x on and half as wide, that is different; without the hotbar and what is written above it. */
    private static double changed(BufferedImage a, BufferedImage b, int from) {
        int w = a.getWidth(), h = a.getHeight(), n = 0;
        for (int y = h / 2; y < h; y++) for (int x = from; x < from + w / 2; x++) {
            if (y > 0.7 * h && Math.abs(x - w / 2) < 0.22 * w) continue;
            int p = a.getRGB(x, y), q = b.getRGB(x, y);
            if (Math.abs((p >> 16 & 255) - (q >> 16 & 255)) + Math.abs((p >> 8 & 255) - (q >> 8 & 255)) + Math.abs((p & 255) - (q & 255)) > DIFFERENT) n++;
        }
        return n / (w / 2.0 * h / 2);
    }
}
