package dev.craftphone.gametest;

import dev.craftphone.CraftPhoneClient;
import dev.craftphone.companion.CraftPhoneCommon;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.option.Perspective;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;
import org.lwjgl.glfw.GLFW;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** The phone in the hand, in a real singleplayer world (whose integrated server runs the companion). */
final class PhysicalPhoneCheck {
    private final ClientGameTestContext ctx;
    private final TestSingleplayerContext sp;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    PhysicalPhoneCheck(ClientGameTestContext ctx, TestSingleplayerContext sp, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx;
        this.sp = sp;
        this.check = check;
        this.log = log;
    }

    private PhoneHold.State state() { return ctx.computeOnClient(c -> HeldPhoneController.get().hold().state()); }

    private boolean phoneScreen() { return ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen); }

    private void waitFor(java.util.function.BooleanSupplier cond, int maxTicks) {
        for (int i = 0; i < maxTicks && !cond.getAsBoolean(); i++) ctx.waitTick();
    }

    void run() {
        ctx.runOnClient(c -> { PhoneOS.get().settings().alwaysOnDisplay = false; PhoneOS.get().goHome(); });
        ctx.setScreen(() -> null);
        ctx.waitTicks(5);
        check.accept(state() == PhoneHold.State.STORED, "phone starts in the pocket");

        // Take out with the key, and watch the animation.
        ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        ctx.waitTicks(2);
        check.accept(state() == PhoneHold.State.TAKING_OUT, "H takes the phone out (animating)");
        ctx.takeScreenshot("craftphone-20-taking-out");
        waitFor(() -> state() == PhoneHold.State.HELD, 20);
        check.accept(state() == PhoneHold.State.HELD, "phone is held after the animation");
        ctx.waitTicks(6);
        ctx.takeScreenshot("craftphone-21-first-person-held");
        check.accept(ctx.computeOnClient(c -> HeldPhoneController.get().prompt() != null), "on-screen open prompt shows while held");
        check.accept(ctx.computeOnClient(c -> HeldPhoneController.get().snapshot() != null && HeldPhoneController.get().wake(1) > 0.9f),
                "held phone's screen is on");
        check.accept(ctx.computeOnClient(c -> HeldPhoneController.get().companionPresent()), "singleplayer server runs the companion");

        // Typing in chat must not trigger the phone keys.
        ctx.setScreen(() -> new ChatScreen("", false));
        ctx.waitTicks(2);
        ctx.getInput().typeChars("hgp");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_H);
        ctx.waitTicks(3);
        check.accept(state() == PhoneHold.State.HELD && !phoneScreen(), "typing h/g/p in chat neither opens nor puts away the phone");
        ctx.setScreen(() -> null);
        ctx.waitTicks(2);

        // Right-click opens it.
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        ctx.waitTicks(1);
        check.accept(state() == PhoneHold.State.OPENING, "right-click starts the opening animation");
        ctx.takeScreenshot("craftphone-22-opening");
        waitFor(this::phoneScreen, 15);
        check.accept(phoneScreen() && state() == PhoneHold.State.OPEN, "phone interface opened by right-click");
        String desc = ctx.computeOnClient(c -> HeldPhoneController.get().hold().describe(PhoneOS.get().locked()));
        check.accept(desc.equals("Locked") || desc.equals("Unlocked and active"), "state reported as " + desc);
        ctx.runOnClient(c -> { if (PhoneOS.get().locked()) PhoneOS.get().unlock(null); PhoneOS.get().goHome(); });
        ctx.waitTicks(3);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT); // a second click inside the interface must not stack anything
        ctx.waitTicks(3);
        check.accept(phoneScreen() && state() == PhoneHold.State.OPEN, "no second phone interface or animation");

        // Close: back to the hand, mouse captured again.
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitTicks(1);
        check.accept(state() == PhoneHold.State.CLOSING, "closing animation runs");
        waitFor(() -> state() == PhoneHold.State.HELD, 15);
        check.accept(state() == PhoneHold.State.HELD && ctx.computeOnClient(c -> c.currentScreen == null), "closed back into the hand");
        boolean focused = ctx.computeOnClient(c -> c.isWindowFocused());
        check.accept(ctx.computeOnClient(c -> c.mouse.isCursorLocked()) || !focused, "Minecraft has the mouse again (window focused: " + focused + ")");

        // Interact key and mouse-mode key.
        ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
        waitFor(this::phoneScreen, 15);
        check.accept(phoneScreen(), "G (interact) opens the held phone");
        ctx.getInput().pressKey(HeldPhoneController.get().mouseModeKey());
        waitFor(() -> state() == PhoneHold.State.HELD, 15);
        check.accept(state() == PhoneHold.State.HELD && !phoneScreen(), "Left Alt (mouse mode) returns to gameplay with the phone in hand");

        // Cosmetics: another model, colour and case (also makes the third-person phone easy to see).
        ctx.runOnClient(c -> { var s = PhoneOS.get().settings(); s.phoneModel = "rugged"; s.phoneColour = 7; s.phoneCase = "carbon"; s.heldScale = 1.1f; });
        ctx.waitTicks(3);
        ctx.takeScreenshot("craftphone-25-cosmetics");
        // Third person.
        ctx.runOnClient(c -> c.options.setPerspective(Perspective.THIRD_PERSON_FRONT));
        ctx.waitTicks(4);
        ctx.takeScreenshot("craftphone-23-third-person-front");
        ctx.runOnClient(c -> c.options.setPerspective(Perspective.THIRD_PERSON_BACK));
        ctx.waitTicks(4);
        ctx.takeScreenshot("craftphone-24-third-person-back");
        ctx.runOnClient(c -> c.options.setPerspective(Perspective.FIRST_PERSON));

        ctx.runOnClient(c -> { var s = PhoneOS.get().settings(); s.phoneModel = "classic"; s.phoneColour = 0; s.phoneCase = "none"; s.heldScale = 1f; });

        // Putting away with the key.
        ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> state() == PhoneHold.State.STORED, 20);
        check.accept(state() == PhoneHold.State.STORED, "H puts the phone away");

        // P from the pocket: out, open, and back into the pocket after closing.
        ctx.getInput().pressKey(CraftPhoneClient.toggleKey());
        waitFor(this::phoneScreen, 25);
        check.accept(phoneScreen(), "P opens the phone from the pocket");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        waitFor(() -> state() == PhoneHold.State.STORED, 25);
        check.accept(state() == PhoneHold.State.STORED, "after closing, a phone opened from the pocket goes back in");

        // Pause menu button.
        ctx.setScreen(() -> new GameMenuScreen(true));
        ctx.waitTicks(2);
        boolean pressed = ctx.computeOnClient(c -> {
            for (ClickableWidget w : Screens.getButtons(c.currentScreen)) {
                if (w instanceof ButtonWidget b && b.getMessage().getString().equals("Phone")) { b.onPress(new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0)); return true; }
            }
            return false;
        });
        check.accept(pressed, "pause menu has a Phone button");
        waitFor(this::phoneScreen, 25);
        check.accept(phoneScreen(), "the Phone button opens the phone");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        waitFor(() -> state() == PhoneHold.State.STORED, 25);

        // Switching hotbar slot puts a phone held in the main hand away.
        ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> state() == PhoneHold.State.HELD, 20);
        ctx.runOnClient(c -> c.player.getInventory().setSelectedSlot((c.player.getInventory().getSelectedSlot() + 1) % 9));
        waitFor(() -> state() == PhoneHold.State.STORED, 20);
        check.accept(state() == PhoneHold.State.STORED, "switching hotbar slot puts the phone away");

        // The companion's real item: holding it is holding the phone.
        sp.getServer().runOnServer(s -> {
            ServerPlayerEntity p = s.getPlayerManager().getPlayerList().get(0);
            p.getInventory().setStack(p.getInventory().getSelectedSlot(), new ItemStack(CraftPhoneCommon.PHONE));
        });
        waitFor(() -> state() == PhoneHold.State.HELD, 30);
        check.accept(state() == PhoneHold.State.HELD, "holding the craftphone:phone item takes the phone out");
        ctx.takeScreenshot("craftphone-26-companion-item");
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        waitFor(this::phoneScreen, 15);
        check.accept(phoneScreen(), "right-click with the phone item opens it");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        waitFor(() -> state() == PhoneHold.State.HELD, 15);
        sp.getServer().runOnServer(s -> {
            ServerPlayerEntity p = s.getPlayerManager().getPlayerList().get(0);
            p.getInventory().setStack(p.getInventory().getSelectedSlot(), ItemStack.EMPTY);
        });
        waitFor(() -> state() == PhoneHold.State.STORED, 30);
        check.accept(state() == PhoneHold.State.STORED, "dropping the item puts the phone away");

        // Dimension change with auto put-away on.
        ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> state() == PhoneHold.State.HELD, 20);
        sp.getServer().runOnServer(s -> {
            ServerPlayerEntity p = s.getPlayerManager().getPlayerList().get(0);
            ServerWorld nether = s.getWorld(World.NETHER);
            p.teleport(nether, 0.5, 80, 0.5, java.util.Set.of(), 0, 0, false);
        });
        waitFor(() -> state() == PhoneHold.State.STORED, 200);
        check.accept(state() == PhoneHold.State.STORED, "changing dimension puts the phone away (auto put-away on)");
        sp.getServer().runOnServer(s -> {
            ServerPlayerEntity p = s.getPlayerManager().getPlayerList().get(0);
            p.teleport(s.getOverworld(), 0.5, 100, 0.5, java.util.Set.of(), 0, 0, false);
        });
        ctx.waitTicks(40);

        // Death resets everything at once.
        ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> state() == PhoneHold.State.HELD, 20);
        sp.getServer().runOnServer(s -> {
            ServerPlayerEntity p = s.getPlayerManager().getPlayerList().get(0);
            p.kill(p.getEntityWorld());
        });
        waitFor(() -> ctx.computeOnClient(c -> c.currentScreen instanceof DeathScreen), 60);
        ctx.waitTicks(2);
        check.accept(state() == PhoneHold.State.STORED, "death stores the phone immediately");
        ctx.runOnClient(c -> { c.player.requestRespawn(); c.setScreen(null); });
        ctx.waitTicks(30);
        check.accept(state() == PhoneHold.State.STORED && !phoneScreen(), "after respawn nothing is stuck on screen");
        log.accept("physical phone checks done");
    }
}
