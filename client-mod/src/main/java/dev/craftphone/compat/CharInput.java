//? file <1.21.9
package dev.craftphone.compat;

/** Minecraft's own class of this name, for versions that pass a typed character on its own. */
public record CharInput(int codepoint, int modifiers) {
    public String asString() { return Character.toString(codepoint); }
    /** Like Minecraft: no control characters and no section sign (it starts a colour code). */
    public boolean isValidChar() { return codepoint != 0xA7 && codepoint >= ' ' && codepoint != 0x7F; }
}
