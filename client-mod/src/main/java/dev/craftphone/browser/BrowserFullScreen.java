package dev.craftphone.browser;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/** The visible tab on the window, at one picture pixel per window pixel; a video fills it completely. Esc returns to the phone. */
public final class BrowserFullScreen extends Screen {
    private final Screen parent;
    private final BrowserEngine engine = BrowserEngine.get();
    private final PageView page = new PageView(true);
    private final Ui ui = new Ui(true);
    private static final long HINT_MILLIS = 3000;
    private final boolean video;
    private final long openedAt = System.currentTimeMillis();
    private Rect pageRect;

    /** @param video the page itself asked for full screen: no bar above it */
    public BrowserFullScreen(Screen parent, boolean video) {
        super(Text.literal("Browser"));
        this.parent = parent;
        this.video = video;
    }

    @Override public boolean shouldPause() { return false; }

    /** Whether keys go to the page (push-to-talk ignores them then). */
    public boolean typing() { return page.hasFocus(); }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, width, height, 0xE0000000);
        ui.begin(ctx, PhoneOS.get().theme(), mouseX, mouseY, new Rect(0, 0, width, height));
        WebTab t = engine.visible();
        if (video) {
            pageRect = new Rect(0, 0, width, height);
            page.draw(ctx, null, pageRect);
            page.hover(mouseX, mouseY);
            if (System.currentTimeMillis() - openedAt < HINT_MILLIS) {
                String hint = "Press Esc to leave full screen";
                ctx.fill(width / 2 - textRenderer.getWidth(hint) / 2 - 6, 8, width / 2 + textRenderer.getWidth(hint) / 2 + 6, 24, 0xB0000000);
                ui.centered(hint, width / 2, 12, 0xFFFFFFFF);
            }
            ui.end();
            return;
        }
        ui.button(new Rect(4, 3, 44, 14), "Exit full", this::close);
        ui.button(new Rect(52, 3, 16, 14), "<", () -> { if (t != null) engine.back(t); });
        ui.button(new Rect(70, 3, 16, 14), ">", () -> { if (t != null) engine.forward(t); });
        ui.button(new Rect(88, 3, 16, 14), "R", () -> { if (t != null) engine.reload(t); });
        if (t != null) ui.text(ui.trim(t.label(), width - 120), 110, 6, 0xFFFFFFFF);
        pageRect = new Rect(4, 20, width - 8, height - 24);
        if (!page.draw(ctx, null, pageRect)) ui.centered(engine.ready() ? "Loading..." : "Starting browser...", width / 2, height / 2, 0xFFFFFFFF);
        page.hover(mouseX, mouseY);
        ui.end();
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (pageRect != null && pageRect.contains(click.x(), click.y())) { page.press(click.x(), click.y(), click.button(), doubled); return true; }
        page.blur();
        ui.click(click.x(), click.y());
        return true;
    }

    @Override public boolean mouseDragged(Click click, double dx, double dy) { page.drag(click.x(), click.y()); return true; }
    @Override public boolean mouseReleased(Click click) { page.release(click.x(), click.y()); return true; }
    @Override public boolean mouseScrolled(double x, double y, double h, double v) { page.scroll(x, y, v); return true; }

    @Override public boolean keyPressed(KeyInput input) {
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) { close(); return true; }
        if (page.hasFocus()) return page.keyPressed(input, null, null);
        return super.keyPressed(input);
    }

    @Override public boolean charTyped(CharInput input) { return page.hasFocus() && page.charTyped(input); }
    //? if >=26.3
    //- @Override public void added() { super.added(); net.minecraft.client.Minecraft.getInstance().onTextInputFocusChange(this, true); } // else no letters arrive
    //- @Override public void removed() { super.removed(); net.minecraft.client.Minecraft.getInstance().onTextInputFocusChange(this, false); }
    //? end

    @Override public void close() {
        page.blur();
        if (engine.visible() != null) engine.leaveFullScreen(engine.visible());
        if (client != null) client.setScreen(parent);
    }
}
