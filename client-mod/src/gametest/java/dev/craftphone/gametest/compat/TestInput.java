//? file <1.21.4
package dev.craftphone.gametest.compat;

import dev.craftphone.gametest.compat.mixin.KeyboardAccessor;
import dev.craftphone.gametest.compat.mixin.MouseAccessor;
import dev.craftphone.gametest.compat.mixin.WindowAccessor;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

/** Fabric's interface of this name, as far as the tests use it: goes in where the operating system's input would. */
public final class TestInput {
    private static final Set<InputUtil.Key> DOWN = ConcurrentHashMap.newKeySet();
    private final ClientGameTestContext ctx;

    TestInput(ClientGameTestContext ctx) { this.ctx = ctx; }
    public static boolean isKeyDown(int key) { return DOWN.contains(InputUtil.Type.KEYSYM.createFromCode(key)); }

    public void holdKey(InputUtil.Key key) { if (DOWN.add(key)) ctx.runOnClient(c -> send(c, key, GLFW.GLFW_PRESS)); }
    public void releaseKey(InputUtil.Key key) { if (DOWN.remove(key)) ctx.runOnClient(c -> send(c, key, GLFW.GLFW_RELEASE)); }
    public void pressKey(InputUtil.Key key) { holdKey(key); releaseKey(key); ctx.waitTick(); }

    public void holdKey(KeyBinding key) { holdKey(KeyBindingHelper.getBoundKeyOf(key)); }
    public void releaseKey(KeyBinding key) { releaseKey(KeyBindingHelper.getBoundKeyOf(key)); }
    public void pressKey(KeyBinding key) { pressKey(KeyBindingHelper.getBoundKeyOf(key)); }
    public void holdKey(int key) { holdKey(InputUtil.Type.KEYSYM.createFromCode(key)); }
    public void releaseKey(int key) { releaseKey(InputUtil.Type.KEYSYM.createFromCode(key)); }
    public void pressKey(int key) { pressKey(InputUtil.Type.KEYSYM.createFromCode(key)); }
    public void holdMouse(int button) { holdKey(InputUtil.Type.MOUSE.createFromCode(button)); }
    public void releaseMouse(int button) { releaseKey(InputUtil.Type.MOUSE.createFromCode(button)); }
    public void pressMouse(int button) { pressKey(InputUtil.Type.MOUSE.createFromCode(button)); }

    public void holdControl() { holdKey(GLFW.GLFW_KEY_LEFT_CONTROL); }
    public void releaseControl() { releaseKey(GLFW.GLFW_KEY_LEFT_CONTROL); }
    public void holdShift() { holdKey(GLFW.GLFW_KEY_LEFT_SHIFT); }
    public void releaseShift() { releaseKey(GLFW.GLFW_KEY_LEFT_SHIFT); }
    public void holdKeyFor(int key, int ticks) { holdKey(key); ctx.waitTicks(ticks); releaseKey(key); }

    private static void send(MinecraftClient c, InputUtil.Key key, int action) {
        long window = c.getWindow().getHandle();
        if (key.getCategory() == InputUtil.Type.MOUSE) ((MouseAccessor) c.mouse).craftphone$button(window, key.getCode(), action, 0);
        else c.keyboard.onKey(window, key.getCode(), 0, action, 0);
    }

    public void typeChar(int codePoint) { ctx.runOnClient(c -> ((KeyboardAccessor) c.keyboard).craftphone$char(c.getWindow().getHandle(), codePoint, 0)); }
    public void typeChars(String text) { text.codePoints().forEach(this::typeChar); }
    public void scroll(double amount) { ctx.runOnClient(c -> ((MouseAccessor) c.mouse).craftphone$scroll(c.getWindow().getHandle(), 0, amount)); }
    public void setCursorPos(double x, double y) { ctx.runOnClient(c -> ((MouseAccessor) c.mouse).craftphone$move(c.getWindow().getHandle(), x, y)); }
    public void moveCursor(double dx, double dy) { ctx.runOnClient(c -> ((MouseAccessor) c.mouse).craftphone$move(c.getWindow().getHandle(), c.mouse.getX() + dx, c.mouse.getY() + dy)); }

    /** The size the game believes in; the real window keeps its own, so this can be larger than the monitor. */
    public void resizeWindow(int width, int height) {
        ctx.runOnClient(c -> {
            WindowAccessor w = (WindowAccessor) (Object) c.getWindow();
            w.craftphone$width(width);
            w.craftphone$height(height);
            w.craftphone$framebufferWidth(width);
            w.craftphone$framebufferHeight(height);
            c.onResolutionChanged();
        });
    }
}
