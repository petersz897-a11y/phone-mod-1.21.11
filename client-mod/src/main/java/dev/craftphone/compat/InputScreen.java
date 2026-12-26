//? file <1.21.9
package dev.craftphone.compat;

import net.minecraft.text.Text;
import net.minecraft.util.Util;

/** A screen that gets its input the way newer versions pass it, for versions that pass plain numbers. */
public abstract class InputScreen extends net.minecraft.client.gui.screen.Screen {
    private static final long DOUBLE_CLICK_MS = 250; // as in Minecraft 1.21.9
    private long lastClick;
    private int lastButton = -1;
    private char highSurrogate;

    protected InputScreen(Text title) { super(title); }

    //? if <1.20
    //- public void render(DrawContext ctx, int mouseX, int mouseY, float delta) { super.render(ctx.getMatrices(), mouseX, mouseY, delta); }
    //- public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) { renderBackground(ctx.getMatrices()); }
    //? elif <1.20.2
    //- public void renderBackground(net.minecraft.client.gui.DrawContext ctx, int mouseX, int mouseY, float delta) { renderBackground(ctx); }
    //? end
    //? if <1.19.3
    //- /** A key held down repeats, as in newer versions. */
    //- @Override protected void init() { client.keyboard.setRepeatEvents(true); }
    //- @Override public void removed() { client.keyboard.setRepeatEvents(false); }
    //- @Override public final void render(net.minecraft.client.util.math.MatrixStack m, int mouseX, int mouseY, float delta) { DrawContext ctx = DrawContext.of(m); renderBackground(ctx, mouseX, mouseY, delta); render(ctx, mouseX, mouseY, delta); }
    //? elif <1.20
    //- @Override public final void render(net.minecraft.client.util.math.MatrixStack m, int mouseX, int mouseY, float delta) { render(DrawContext.of(m), mouseX, mouseY, delta); }
    //? end

    public boolean mouseClicked(Click click, boolean doubled) { return super.mouseClicked(click.x(), click.y(), click.button()); }
    public boolean mouseDragged(Click click, double dx, double dy) { return super.mouseDragged(click.x(), click.y(), click.button(), dx, dy); }
    public boolean mouseReleased(Click click) { return super.mouseReleased(click.x(), click.y(), click.button()); }
    public boolean keyPressed(KeyInput input) { return super.keyPressed(input.key(), input.scancode(), input.modifiers()); }
    public boolean charTyped(CharInput input) { return false; }

    @Override public final boolean mouseClicked(double x, double y, int button) {
        long now = Util.getMeasuringTimeMs();
        boolean doubled = button == lastButton && now - lastClick < DOUBLE_CLICK_MS;
        lastButton = button;
        lastClick = now;
        return mouseClicked(new Click(x, y, button), doubled);
    }

    @Override public final boolean mouseDragged(double x, double y, int button, double dx, double dy) { return mouseDragged(new Click(x, y, button), dx, dy); }
    @Override public final boolean mouseReleased(double x, double y, int button) { return mouseReleased(new Click(x, y, button)); }
    @Override public final boolean keyPressed(int key, int scancode, int modifiers) { return keyPressed(new KeyInput(key, scancode, modifiers)); }

    /** Characters outside the basic plane (most emoji) arrive in two halves. */
    @Override public final boolean charTyped(char c, int modifiers) {
        if (Character.isHighSurrogate(c)) { highSurrogate = c; return true; }
        int codepoint = Character.isLowSurrogate(c) && highSurrogate != 0 ? Character.toCodePoint(highSurrogate, c) : c;
        highSurrogate = 0;
        return charTyped(new CharInput(codepoint, modifiers));
    }
}
