package dev.craftphone.app;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import net.minecraft.client.input.KeyInput;

/**
 * An application. Instances are created lazily when first opened and dropped when closed from the
 * app switcher, so idle apps cost nothing. All callbacks run on the render thread.
 */
public abstract class PhoneApp {
    public enum Category { COMMUNICATION, PRODUCTIVITY, ENTERTAINMENT, MINECRAFT, SYSTEM }

    protected final PhoneOS os = PhoneOS.get();

    /** Called when the app comes to the foreground (launched or resumed). */
    public void onOpen() {}

    /** Called when the app is closed from the switcher or the phone forgets it. Release resources here. */
    public void onClose() {}

    public abstract void render(Ui ui, Rect area);

    /** Whether the app wants the whole screen with the phone on its side, as for a video; {@link #render} then gets a wide area. */
    public boolean sideways() { return false; }

    /** Whether a right click on the app lets the mouse turn the player's view, as for a camera or a video; the next one brings the pointer back. */
    public boolean looksAround() { return false; }

    /** A left click while the mouse turns the view. Return false to bring the pointer back. */
    public boolean clickedLookingAround() { return false; }

    /** Handles the Back action inside the app. Return false to let the OS go home. */
    public boolean back() { return false; }

    public boolean keyPressed(KeyInput input) { return false; }

    /** A typed character when no text field has focus (e.g. calculator digits). */
    public boolean charTyped(char c) { return false; }

    public boolean mouseScrolled(double mouseX, double mouseY, double amount) { return false; }

    /** Optional target from a notification or search result, e.g. a note id or conversation id. */
    public void openTarget(String target) {}
}
