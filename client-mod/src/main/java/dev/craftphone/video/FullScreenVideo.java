package dev.craftphone.video;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/** The video call filling most of the game window, with the world still visible around it. Esc minimises (the call continues while you play). */
public final class FullScreenVideo extends Screen {
    private final Ui ui = new Ui();

    public FullScreenVideo() { super(Text.literal("Video call")); }

    @Override public boolean shouldPause() { return false; }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        if (!VideoCalls.get().showsVideo()) { close(); return; }
        Rect all = new Rect(0, 0, width, height).inset(Math.max(10, height / 14)); // the game stays visible around the call
        ui.begin(ctx, PhoneOS.get().theme(), mouseX, mouseY, all);
        VideoCallView.render(ui, all, true);
        dev.craftphone.record.CallConsent.render(ui, new Rect(all.cx() - 90, all.y(), 180, 60));
        ui.end();
    }

    @Override public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) { }

    @Override public boolean mouseClicked(Click click, boolean doubled) { return ui.click(click.x(), click.y()); }
}
