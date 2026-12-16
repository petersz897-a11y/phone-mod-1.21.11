package dev.craftphone.render;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.Arm;
import net.minecraft.util.math.RotationAxis;

import java.util.ArrayList;
import java.util.List;

/**
 * The 3D phone: a box body (case pattern tinted with the body colour, black front bezel, camera bump) with a glowing
 * live screen drawn by {@link ScreenPainter}. Drawn centred at the origin with the screen facing +Z and Y up.
 * Rendering only reads state; nothing here changes the OS or the hold state.
 */
public final class HeldPhoneRenderer {
    private HeldPhoneRenderer() {}

    public static final int FULL_BRIGHT = LightmapTextureManager.MAX_LIGHT_COORDINATE;

    /** Hand/arm drawing supplied by the held item renderer (vanilla's empty-hand pose). */
    public interface ArmDrawer { void draw(MatrixStack m, OrderedRenderCommandQueue q, int light, float equipProgress, float swing, Arm arm); }

    // ---- first person ----
    public static void firstPerson(MatrixStack m, OrderedRenderCommandQueue q, int light, Arm arm, float tickDelta, float swing,
                                   boolean drawArm, ArmDrawer armDrawer) {
        PhoneHold h = HeldPhoneController.get().hold();
        Settings s = PhoneOS.get().settings();
        float p = smooth(h.progress(tickDelta));
        float raise = switch (h.state()) {
            case STORED -> 0;
            case TAKING_OUT -> p;
            case PUTTING_AWAY -> 1 - p;
            default -> 1;
        };
        float open = switch (h.state()) {
            case OPENING -> p;
            case OPEN -> 1;
            case CLOSING -> 1 - p;
            default -> 0;
        };
        boolean raised = LiveScreen.raised(); // open = the phone held up in front of the camera, showing the live screen
        if ((h.state() == PhoneHold.State.OPEN && !raised) || raise <= 0.001f) return; // the flat 2D phone took over / in the pocket
        float f = arm == Arm.RIGHT ? 1 : -1;
        if (drawArm && open < 0.6f) {
            m.push();
            // Vanilla's empty-hand pose puts the fist at the screen edge; shift it in under the phone.
            m.translate(f * (-0.25f + s.heldX), 0.17f + s.heldY, s.heldZ);
            armDrawer.draw(m, q, light, 1 - raise + open, swing, arm);
            m.pop();
        }
        m.push();
        // Raised: from near the top of the view down to just above the hotbar (the hand is drawn with a fixed 70 degree field of view).
        float openY = raised ? RAISED_Y : -0.12f, openZ = -0.45f;
        float x = lerp(open, f * 0.27f + s.heldX, 0), y = lerp(open, -0.16f + s.heldY, openY) - (1 - raise) * 0.75f, z = lerp(open, -0.6f + s.heldZ, openZ);
        m.translate(x, y, z);
        float rest = 1 - open;
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(f * -16 * rest));
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees((-10 + s.heldTilt) * rest));
        m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(f * -5 * rest));
        float handScale = 0.85f * Math.max(0.5f, Math.min(1.5f, s.heldScale));
        float scale = raised ? lerp(open, handScale, RAISED_HEIGHT / PhoneCosmetics.model(s.phoneModel).height()) : handScale * (1 + 0.25f * open);
        m.scale(scale, scale, scale);
        drawOwnPhone(m, q, light, true);
        m.pop();
    }

    /** Raised phone at 0.45 in front of the eye (view height there: 0.63): 78% of the view, centre 8% above the middle. */
    private static final float RAISED_HEIGHT = 0.49f, RAISED_Y = 0.05f;

    /**
     * The local player's phone. Its screen shows the live texture (the real interface) when available: everything in
     * first person, and in third person only what the privacy setting allows. Otherwise the simple painter: screen off,
     * always-on clock, waking up, the privacy-safe preview, or the live screen turned off.
     */
    public static void drawOwnPhone(MatrixStack m, OrderedRenderCommandQueue q, int light, boolean firstPerson) {
        Settings s = PhoneOS.get().settings();
        PhoneCosmetics.Model model = PhoneCosmetics.model(s.phoneModel);
        ScreenPainter.Snapshot snap = HeldPhoneController.get().snapshot();
        LiveScreenPolicy.Content content = LiveScreen.content(firstPerson);
        boolean awake = snap != null && snap.mode() != ScreenPainter.Mode.OFF && snap.mode() != ScreenPainter.Mode.ALWAYS_ON;
        boolean texture = awake && content != null && LiveScreen.holds(content);
        if (snap != null && content == LiveScreenPolicy.Content.OFF) snap = ScreenPainter.withMode(snap, ScreenPainter.Mode.OFF);
        else if (snap != null && content == LiveScreenPolicy.Content.PREVIEW) snap = ScreenPainter.privacySafe(snap);
        draw(m, q, light, model, PhoneCosmetics.colour(s.phoneColour).argb(), PhoneCosmetics.phoneCase(s.phoneCase).pattern(), texture ? null : snap);
        float sw = model.width() - 2 * model.bezel(), sh = model.height() - 3 * model.bezel();
        float u = Math.min(sw / LiveScreen.W, sh / LiveScreen.H), hw = LiveScreen.W * u / 2, hh = LiveScreen.H * u / 2, z = model.depth() / 2 + 0.0008f;
        if (texture) {
            int g = Math.round(255 * Math.max(0, Math.min(1, snap.wake() * snap.brightness())));
            int c = 0xFF000000 | g << 16 | g << 8 | g;
            // Text layer: unlit (the screen glows), writes depth and is not in the translucent pass, so it never hides behind the bezel.
            q.submitCustom(m, RenderLayers.text(LiveScreen.TEXTURE), (e, vc) -> {
                vc.vertex(e, -hw, -hh, z).color(c).texture(0, 0).light(FULL_BRIGHT);
                vc.vertex(e, hw, -hh, z).color(c).texture(1, 0).light(FULL_BRIGHT);
                vc.vertex(e, hw, hh, z).color(c).texture(1, 1).light(FULL_BRIGHT);
                vc.vertex(e, -hw, hh, z).color(c).texture(0, 1).light(FULL_BRIGHT);
            });
        }
        if (firstPerson) LiveScreen.recordQuad(m.peek().getPositionMatrix(), -hw, -hh, hw, hh, z);
    }

    /** A generic phone for other players: we don't know their cosmetics or screen, only whether it is on. */
    public static void drawOtherPhone(MatrixStack m, OrderedRenderCommandQueue q, int light, boolean screenOn) {
        Theme t = PhoneOS.get().theme();
        ScreenPainter.Snapshot logo = new ScreenPainter.Snapshot(screenOn ? ScreenPainter.Mode.LOGO : ScreenPainter.Mode.OFF, "", "",
                t.wallpaperTop(), t.wallpaperBottom(), t.accent(), Ui.contrastOn(t.wallpaperTop()), List.of(), List.of(), "", "", 0,
                "", "", false, 0, 1, 1, 0, 0, 1);
        draw(m, q, light, PhoneCosmetics.MODELS.get(0), PhoneCosmetics.COLOURS.get(0).argb(), "plain", logo);
    }

    public static void draw(MatrixStack m, OrderedRenderCommandQueue q, int light, PhoneCosmetics.Model model, int bodyColour,
                            String pattern, ScreenPainter.Snapshot snap) {
        float w = model.width(), h = model.height(), d = model.depth(), x0 = -w / 2, x1 = w / 2, y0 = -h / 2, y1 = h / 2, z0 = -d / 2, z1 = d / 2;
        q.submitCustom(m, RenderLayers.entitySolid(PhoneTextures.get(pattern)), (e, vc) -> {
            box(e, vc, x0, y0, z0, x1, y1, z1, bodyColour, light, false);
            // front: black glass bezel over the body
            quad(e, vc, x0, y0, x1, y1, z1 + 0.0004f, 0xFF0B0C0F, 0xFF0B0C0F, light, 0, 0, 1);
            // camera bump on the back, top-left as seen from behind
            float cs = model.bigCamera() ? w * 0.42f : w * 0.3f, cx1 = x1 - w * 0.08f, cy1 = y1 - w * 0.08f, back = z0 - d * 0.25f;
            box(e, vc, cx1 - cs, cy1 - cs, back, cx1, cy1, z0, darken(bodyColour, 0.6f), light, false);
            float lens = cs * 0.32f;
            quad(e, vc, cx1 - cs * 0.85f, cy1 - cs * 0.85f, cx1 - cs * 0.85f + lens, cy1 - cs * 0.85f + lens, back - 0.0004f, 0xFF050608, 0xFF050608, light, 0, 0, -1, true);
        });
        if (snap != null) screen(m, q, model, snap, z1 + 0.0008f);
    }

    // ---- live screen ----
    private record Op(boolean text, float x, float y, float w, float h, int top, int bottom, String s, float scale, float z) {}

    private static void screen(MatrixStack m, OrderedRenderCommandQueue q, PhoneCosmetics.Model model, ScreenPainter.Snapshot snap, float zBase) {
        float sw = model.width() - 2 * model.bezel(), sh = model.height() - 3 * model.bezel();
        float u = Math.min(sw / ScreenPainter.W, sh / ScreenPainter.H);
        float ox = -ScreenPainter.W * u / 2, oy = ScreenPainter.H * u / 2;
        TextRenderer font = MinecraftClient.getInstance().textRenderer;
        List<Op> ops = new ArrayList<>();
        float[] z = {zBase};
        ScreenPainter.paint(snap, new ScreenPainter.Canvas() {
            public void rect(float x, float y, float w, float h, int c) { ops.add(new Op(false, x, y, w, h, c, c, null, 0, z[0] += 0.00006f)); }
            public void gradient(float x, float y, float w, float h, int t, int b) { ops.add(new Op(false, x, y, w, h, t, b, null, 0, z[0] += 0.00006f)); }
            public void text(float x, float y, String s, int c, float scale) { ops.add(new Op(true, x, y, 0, 0, c, c, s, scale, z[0] += 0.00006f)); }
            public float textWidth(String s) { return font.getWidth(s); }
        });
        // Opaque layer: translucent layers may be drawn before the solid bezel and then hidden by it, so
        // semi-transparent screen elements are pre-blended over the wallpaper colour instead.
        q.submitCustom(m, RenderLayers.entityCutout(PhoneTextures.get("white")), (e, vc) -> {
            for (Op o : ops) {
                if (o.text()) continue;
                int bgTop = ScreenPainterColors.mix(snap.wallTop(), snap.wallBottom(), o.y() / ScreenPainter.H);
                int bgBottom = ScreenPainterColors.mix(snap.wallTop(), snap.wallBottom(), (o.y() + o.h()) / ScreenPainter.H);
                quad(e, vc, ox + o.x() * u, oy - (o.y() + o.h()) * u, ox + (o.x() + o.w()) * u, oy - o.y() * u, o.z(),
                        ScreenPainterColors.opaque(o.bottom(), bgBottom), ScreenPainterColors.opaque(o.top(), bgTop), FULL_BRIGHT, 0, 0, 1);
            }
        });
        for (Op o : ops) {
            if (!o.text() || (o.top() >>> 24) == 0) continue;
            m.push();
            m.translate(ox + o.x() * u, oy - o.y() * u, o.z());
            float k = u * o.scale();
            m.scale(k, -k, k);
            q.submitText(m, 0, 0, Text.literal(o.s()).asOrderedText(), false, TextRenderer.TextLayerType.NORMAL, FULL_BRIGHT, o.top(), 0, 0);
            m.pop();
        }
    }

    // ---- geometry ----
    private static void box(net.minecraft.client.util.math.MatrixStack.Entry e, VertexConsumer vc, float x0, float y0, float z0,
                            float x1, float y1, float z1, int c, int light, boolean skipFront) {
        int side = darken(c, 0.85f);
        if (!skipFront) face(e, vc, c, light, 0, 0, 1, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1);
        face(e, vc, c, light, 0, 0, -1, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0);
        face(e, vc, side, light, 1, 0, 0, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1);
        face(e, vc, side, light, -1, 0, 0, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
        face(e, vc, side, light, 0, 1, 0, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0);
        face(e, vc, side, light, 0, -1, 0, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
    }

    private static void face(net.minecraft.client.util.math.MatrixStack.Entry e, VertexConsumer vc, int c, int light, float nx, float ny, float nz, float... p) {
        float[][] uv = {{0, 1}, {1, 1}, {1, 0}, {0, 0}};
        for (int i = 0; i < 4; i++) {
            vc.vertex(e, p[i * 3], p[i * 3 + 1], p[i * 3 + 2]).color(c).texture(uv[i][0], uv[i][1]).overlay(OverlayTexture.DEFAULT_UV).light(light).normal(e, nx, ny, nz);
        }
    }

    /** Axis-aligned quad on a Z plane, facing +Z (or -Z when flipped); bottom/top colours give vertical gradients. */
    static void quad(net.minecraft.client.util.math.MatrixStack.Entry e, VertexConsumer vc, float x0, float y0, float x1, float y1, float z,
                     int bottom, int top, int light, float nx, float ny, float nz) {
        quad(e, vc, x0, y0, x1, y1, z, bottom, top, light, nx, ny, nz, false);
    }

    static void quad(net.minecraft.client.util.math.MatrixStack.Entry e, VertexConsumer vc, float x0, float y0, float x1, float y1, float z,
                     int bottom, int top, int light, float nx, float ny, float nz, boolean flip) {
        if (!flip) {
            v(e, vc, x0, y0, z, bottom, light, nx, ny, nz);
            v(e, vc, x1, y0, z, bottom, light, nx, ny, nz);
            v(e, vc, x1, y1, z, top, light, nx, ny, nz);
            v(e, vc, x0, y1, z, top, light, nx, ny, nz);
        } else {
            v(e, vc, x1, y0, z, bottom, light, nx, ny, nz);
            v(e, vc, x0, y0, z, bottom, light, nx, ny, nz);
            v(e, vc, x0, y1, z, top, light, nx, ny, nz);
            v(e, vc, x1, y1, z, top, light, nx, ny, nz);
        }
    }

    private static void v(net.minecraft.client.util.math.MatrixStack.Entry e, VertexConsumer vc, float x, float y, float z, int c, int light, float nx, float ny, float nz) {
        vc.vertex(e, x, y, z).color(c).texture(0.5f, 0.5f).overlay(OverlayTexture.DEFAULT_UV).light(light).normal(e, nx, ny, nz);
    }

    /** Colour helpers for flattening translucent screen elements. */
    static final class ScreenPainterColors {
        static int mix(int a, int b, float t) {
            t = Math.max(0, Math.min(1, t));
            int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
            int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
            int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
            return 0xFF000000 | (r << 16) | (g << 8) | bl;
        }

        /** c drawn over bg with c's alpha, as an opaque colour. */
        static int opaque(int c, int bg) {
            int a = c >>> 24;
            return a == 255 ? c : mix(bg, c | 0xFF000000, a / 255f);
        }
    }

    static int darken(int c, float f) {
        int r = (int) (((c >> 16) & 255) * f), g = (int) (((c >> 8) & 255) * f), b = (int) ((c & 255) * f);
        return (c & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    private static float lerp(float t, float a, float b) { return a + (b - a) * t; }

    private static float smooth(float t) { t = Math.max(0, Math.min(1, t)); return t * t * (3 - 2 * t); }
}
