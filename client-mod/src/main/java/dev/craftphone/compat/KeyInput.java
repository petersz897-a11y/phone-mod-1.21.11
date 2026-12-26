//? file <1.21.9
package dev.craftphone.compat;

import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

/** Minecraft's own class of this name, with what the phone uses of it, for versions that pass a key as three numbers. */
public record KeyInput(int key, int scancode, int modifiers) {
    public boolean hasShift() { return (modifiers & GLFW.GLFW_MOD_SHIFT) != 0; }
    /** Command on a Mac, like Minecraft does. */
    public boolean hasCtrl() { return (modifiers & (MinecraftClient.IS_SYSTEM_MAC ? GLFW.GLFW_MOD_SUPER : GLFW.GLFW_MOD_CONTROL)) != 0; }
    public boolean isSelectAll() { return shortcut(GLFW.GLFW_KEY_A); }
    public boolean isCopy() { return shortcut(GLFW.GLFW_KEY_C); }
    public boolean isPaste() { return shortcut(GLFW.GLFW_KEY_V); }
    public boolean isCut() { return shortcut(GLFW.GLFW_KEY_X); }
    private boolean shortcut(int letter) { return key == letter && hasCtrl() && !hasShift() && (modifiers & GLFW.GLFW_MOD_ALT) == 0; }
}
