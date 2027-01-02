package dev.craftphone.render;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.SkinFaces;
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
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * The 3D phone: the cached {@link PhoneMesh} of the chosen model (case pattern tinted with the body colour, metal
 * frame, glass front, camera module) with a glowing screen: the live texture or {@link ScreenPainter}. Drawn centred at
 * the origin with the screen facing +Z and Y up.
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
        float raise = h.raise(), open = h.opened();
        boolean raised = LiveScreen.raised(); // open = the phone held up in front of the camera, showing the live screen
        if (raise <= 0.001f) return; // in the pocket
        if (raised) open *= 1 - h.aside(); // the player moves: down at the place in the hand, and just as usable
        float f = arm == Arm.RIGHT ? 1 : -1;
        float viewPx = PhoneLayer.windowH;
        float[] frame = LiveScreenPolicy.raisedFrame(HUD_UNITS * PhoneLayer.windowScale, viewPx);
        PhoneCosmetics.Model model = PhoneCosmetics.model(s.phoneModel);
        float slim = model.width() / model.height(), turn = raised ? h.turn() : 0, turning = 4 * turn * (1 - turn);
        float[] wide = LiveScreenPolicy.sidewaysFrame(HUD_UNITS * PhoneLayer.windowScale, PhoneLayer.windowW, viewPx, slim);
        float[] corner = LiveScreenPolicy.cornerFrame(HUD_UNITS * PhoneLayer.windowScale, PhoneLayer.windowW, viewPx, slim);
        float inHand = VIEW * HELD_Z; // the view's height there
        float restX = lerp(turn, restX(), (PhoneLayer.windowW / viewPx / 2 - corner[2]) * inHand), restY = lerp(turn, HELD_Y, (corner[1] - 0.5f) * inHand);
        PhonePet pet = PhonePet.of(PhoneCosmetics.phoneCase(s.phoneCase), model, false);
        // What hangs at its left needs room there when the phone is at the window's left edge.
        if (pet != null && f < 0) restX -= Math.max(0, pet.beside * HELD_HEIGHT / 0.40f - EDGE) * (1 - turn);
        if (drawArm) {
            // Vanilla's empty-hand pose puts the fist at the screen edge; shift it in under the phone, or to the edge of the raised one.
            float grip = lerp(turn, frame[0] * slim, wide[0]) / 2 * VIEW * FIST_Z - FIST_X;
            float ax = lerp(open, f * (restX - 0.40f) + s.heldX, f * grip), ay = lerp(open, 0.17f + s.heldY, GRIP_Y), az = s.heldZ * (1 - open);
            m.push();
            m.translate(ax, ay, az);
            armDrawer.draw(m, q, light, 1 - raise + (raised ? 0 : open), raised ? swing * (1 - open) : swing, arm);
            m.pop();
            float both = turn * (1 - h.aside());
            if (both > 0.01f) { // on its side it takes both hands, but one will do while the player moves
                m.push();
                m.translate(-ax, ay, az);
                armDrawer.draw(m, q, light, 1 - both, 0, arm.getOpposite());
                m.pop();
            }
        }
        m.push();
        LiveScreen.moving(turn > 0 && turn < 1 ? turn : open > 0.002f ? open : Math.max(0, 2 * raise - 1));
        float openY = raised ? (lerp(turn, frame[1], wide[1]) - 0.5f) * VIEW * RAISED_Z : -0.12f;
        float x = lerp(open, f * restX + s.heldX, 0), y = lerp(open, restY + s.heldY, openY) - (1 - raise) * 0.75f, z = lerp(open, -HELD_Z + s.heldZ, -RAISED_Z);
        float rest = 1 - open, pocket = 1 - raise, midway = 4 * open * rest; // the wrist turns on the way, as a hand's does
        float toss = 4 * raise * pocket, flip = flip(raise);
        heldAt = x + f * (0.10f * pocket - INWARDS * toss * rest);
        m.translate(heldAt, y + TOSS * toss * rest, z + TOWARDS * toss * rest);
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(f * (lerp(turn, -9, -4) * rest - 16 * pocket + 180 * flip)));
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees((-5 + s.heldTilt) * rest - 38 * pocket - 7 * midway));
        m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(f * (-2.5f * rest - 14 * pocket)));
        if (turn != 0) { // onto its left side; both hands tip it a little on the way
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-9 * turning));
            m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-6 * turning));
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(90 * turn));
        }
        float handScale = lerp(turn, HELD_HEIGHT / 0.40f, corner[0] * inHand / model.height()) * Math.max(0.5f, Math.min(1.5f, s.heldScale));
        float scale = raised ? lerp(open, handScale, lerp(turn, frame[0], wide[0]) * VIEW * RAISED_Z / model.height()) : handScale * (1 + 0.25f * open);
        m.scale(scale, scale, scale);
        if (inspectYaw != 0) m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(inspectYaw));
        PhoneLayer.draw(m, q, light, raise, open, turn, arm == Arm.LEFT, tickDelta);
        m.pop();
    }

    /**
     * Out of the pocket the phone swings up a little too far and settles (TOSS, TOWARDS, INWARDS: up, to the eye and away
     * from the window's edge), showing its back first; on the way it flips over. 1 with the back to the player, 0 with the screen.
     */
    private static float flip(float raise) {
        float t = Math.min(1, raise / 0.92f);
        return 1 - t * t * (3 - 2 * t);
    }

    /**
     * How far the hand without the phone is out of view, 0..1. An empty one has nothing to do beside the phone; one with an item
     * stays, until the phone lies on its side in front of the player and takes both hands.
     */
    public static float otherHandAway(boolean empty) {
        PhoneHold h = HeldPhoneController.get().hold();
        return Math.max(empty ? h.raise() : 0, LiveScreen.raised() ? h.turn() * (1 - h.aside()) : 0);
    }

    /** Vanilla's fist in its resting pose, and how much higher it holds the raised phone. */
    private static final float FIST_X = 0.53f, FIST_Z = 0.85f, GRIP_Y = 0.17f;

    /** Between the phone in the hand and the window's edge. */
    private static final float EDGE = 0.03f;

    private static final float TOSS = 0.27f, TOWARDS = 0.06f, INWARDS = 0.16f;

    /** Turns the held phone around its vertical axis, for close-up inspection of the back and sides (game tests). 0 in play. */
    public static float inspectYaw;

    /** View height per unit of distance: 2 tan(35 degrees), as the hand is drawn with a fixed 70 degree field of view. */
    private static final float VIEW = 1.4f;
    /** In the hand, 0.6 in front of the eye (view height 0.84): the classic phone fills 62% of the view's height, near the bottom. */
    private static final float HELD_Z = 0.6f, HELD_HEIGHT = 0.52f, HELD_Y = -0.135f;
    /** Raised in front of the camera; HUD_UNITS: hotbar, experience and hearts in GUI units. */
    private static final float RAISED_Z = 0.45f;
    static final float HUD_UNITS = 50;

    /**
     * The local player's phone. Its screen shows the live texture (the real interface) when available: everything in
     * first person, and in third person only what the privacy setting allows. Otherwise the simple painter: screen off,
     * always-on clock, waking up, the privacy-safe preview, or the live screen turned off.
     */
    public static void drawOwnPhone(MatrixStack m, OrderedRenderCommandQueue q, int light, boolean firstPerson, float tickDelta) {
        Settings s = PhoneOS.get().settings();
        PhoneCosmetics.Model model = PhoneCosmetics.model(s.phoneModel);
        ScreenPainter.Snapshot snap = HeldPhoneController.get().snapshot();
        LiveScreenPolicy.Content content = LiveScreen.content(firstPerson);
        boolean awake = snap != null && snap.mode() != ScreenPainter.Mode.OFF && snap.mode() != ScreenPainter.Mode.ALWAYS_ON;
        boolean texture = awake && content != null && LiveScreen.holds(content);
        if (snap != null && content == LiveScreenPolicy.Content.OFF) snap = ScreenPainter.withMode(snap, ScreenPainter.Mode.OFF);
        else if (snap != null && content == LiveScreenPolicy.Content.PREVIEW) snap = ScreenPainter.privacySafe(snap);
        draw(m, q, light, model, PhoneCosmetics.colour(s.phoneColour).argb(), PhoneCosmetics.phoneCase(s.phoneCase), texture ? null : snap,
                firstPerson ? eye(m) : null);
        PhoneMesh mesh = PhoneMesh.of(model);
        float hw = mesh.displayHalfW, hh = mesh.displayHalfH, z = mesh.screenZ; // the display has the UI's aspect: no stretching
        if (texture) {
            int g = Math.round(255 * Math.max(0, Math.min(1, HeldPhoneController.get().wake(tickDelta) * snap.brightness())));
            int c = 0xFF000000 | g << 16 | g << 8 | g;
            // Text layer: unlit (the screen glows), writes depth and is not in the translucent pass, so it never hides behind the bezel.
            q.submitCustom(m, RenderLayers.text(LiveScreen.TEXTURE), (e, vc) -> {
                float[][] rows = mesh.displayRows();
                for (int i = 1; i < rows.length; i++) {
                    float y0 = rows[i - 1][0], w0 = rows[i - 1][1], y1 = rows[i][0], w1 = rows[i][1];
                    vc.vertex(e, -w0, y0, z).color(c).texture(0.5f - w0 / hw / 2, 0.5f + y0 / hh / 2).light(FULL_BRIGHT);
                    vc.vertex(e, w0, y0, z).color(c).texture(0.5f + w0 / hw / 2, 0.5f + y0 / hh / 2).light(FULL_BRIGHT);
                    vc.vertex(e, w1, y1, z).color(c).texture(0.5f + w1 / hw / 2, 0.5f + y1 / hh / 2).light(FULL_BRIGHT);
                    vc.vertex(e, -w1, y1, z).color(c).texture(0.5f - w1 / hw / 2, 0.5f + y1 / hh / 2).light(FULL_BRIGHT);
                }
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
        draw(m, q, light, PhoneCosmetics.MODELS.get(0), PhoneCosmetics.COLOURS.get(0).argb(), PhoneCosmetics.CASES.get(0), logo, null);
    }

    /** Makes the model and its pictures now, instead of when the phone is first seen. */
    static void prepare() {
        Settings s = PhoneOS.get().settings();
        PhoneCosmetics.Model model = PhoneCosmetics.model(s.phoneModel);
        PhoneCosmetics.Case c = PhoneCosmetics.phoneCase(s.phoneCase);
        PhoneMesh.of(model);
        PhonePet.of(c, model, false);
        if (c.picture()) { PhoneTextures.casePicture(c.id()); if (!c.skin()) PhoneTextures.petPicture(c.id()); } else PhoneTextures.get(c.pattern());
        PhoneTextures.get("white");
        dev.craftphone.ui.Gfx.prepareWallpaper(PhoneOS.get().theme(), LiveScreen.W, LiveScreen.H);
        PhoneTextures.metal();
        PhoneTextures.lens();
    }

    /** Where the camera is, in phone space. In first person the pose and the model view are all there is between them. */
    private static Vector3f eye(MatrixStack m) {
        return new Matrix4f().mul(RenderSystem.getModelViewMatrix()).mul(new Matrix4f(m.peek().getPositionMatrix())).invert().transformPosition(new Vector3f());
    }

    /** eye: from where the phone is seen, in phone space, to leave out what faces away; null when that is not known. */
    private static void draw(MatrixStack m, OrderedRenderCommandQueue q, int light, PhoneCosmetics.Model model, int bodyColour,
                            PhoneCosmetics.Case phoneCase, ScreenPainter.Snapshot snap, Vector3f eye) {
        PhoneMesh mesh = PhoneMesh.of(model);
        int frame = model.rugged() ? ScreenPainterColors.mix(bodyColour, 0xFF1E2024, 0.65f) : ScreenPainterColors.mix(bodyColour, 0xFFE9EBEF, 0.55f);
        // Opaque layers only: translucent ones may be drawn before the solid parts and vanish behind them.
        if (phoneCase.picture()) { // one picture over the whole back, and the case's colour round the sides
            Identifier picture = PhoneTextures.casePicture(phoneCase.id()); // null for the moment it is being read
            submit(m, q, mesh.vertices(PhoneMesh.Mat.CASE), mesh.colours(PhoneMesh.Mat.CASE), RenderLayers.entitySolid(picture == null ? PhoneTextures.get("white") : picture),
                    picture == null ? phoneCase.edge() : -1, model.width() / model.height(), light, eye);
            submit(m, q, mesh, PhoneMesh.Mat.FRAME, PhoneTextures.get("white"), phoneCase.edge(), light, eye);
        } else {
            submit(m, q, mesh, PhoneMesh.Mat.CASE, PhoneTextures.get(phoneCase.pattern()), bodyColour, light, eye);
            submit(m, q, mesh, PhoneMesh.Mat.FRAME, PhoneTextures.metal(), frame, light, eye);
        }
        if (phoneCase.picture()) pet(m, q, model, phoneCase, light);
        else submit(m, q, mesh, PhoneMesh.Mat.LOGO, PhoneTextures.metal(), frame, light, eye);
        submit(m, q, mesh, PhoneMesh.Mat.PLAIN, PhoneTextures.get("white"), -1, light, eye);
        submit(m, q, mesh, PhoneMesh.Mat.LENS, PhoneTextures.lens(), -1, light, eye);
        float maskLift = 0;
        if (snap != null) maskLift = screen(m, q, mesh, snap, mesh.screenZ) - mesh.screenZ;
        // The punch-hole, and the corners of a painted screen, sit over the screen (lifted over the painter's stacked layers).
        m.push();
        m.translate(0, 0, maskLift);
        submit(m, q, mesh, PhoneMesh.Mat.MASK, PhoneTextures.get("white"), -1, light, eye);
        if (snap != null) submit(m, q, mesh, PhoneMesh.Mat.CORNERS, PhoneTextures.get("white"), -1, light, eye);
        m.pop();
    }

    // ---- what hangs on the case ----
    private static final double SWING_SECONDS = 1.15, SWING_DAMPING = 0.16, LONGEST_STEP = 0.05;
    private static final float FROM_MOVING = 70, FROM_TURNING = 0.22f, SWAY = 3.2f; // degrees a second it starts to swing with, per block or degree a second the phone gets faster
    private static final long START = System.nanoTime();
    private static float heldAt; // how far to the right of the view's middle
    private static double swung, swinging, swungAt, lastX, lastYaw, lastSpeed, lastTurning;

    /** How large what hangs on the phone is: the phone lies on its side without it, there it would hang over the hotbar. */
    static float petSize() {
        float t = LiveScreen.raised() ? Math.min(1, 2 * HeldPhoneController.get().hold().turn()) : 0;
        return 1 - t * t * (3 - 2 * t);
    }

    /** It swings when the phone or the player moves, as something on a chain does. x: of the phone in the view */
    private static void swing(double now, double x) {
        double time = Math.min(LONGEST_STEP, now - swungAt), yaw = MinecraftClient.getInstance().player == null ? 0 : MinecraftClient.getInstance().player.getYaw();
        boolean goesOn = now - swungAt < 0.5;
        if (goesOn && time <= 0) return;
        if (goesOn) {
            double speed = (x - lastX) / time, turning = (yaw - lastYaw) / time, w = 2 * Math.PI / SWING_SECONDS;
            swinging -= Math.max(-200, Math.min(200, FROM_MOVING * (speed - lastSpeed) + FROM_TURNING * (turning - lastTurning)));
            lastSpeed = speed;
            lastTurning = turning;
            for (int i = 0; i < 4; i++) {
                swinging -= (w * w * swung + 2 * SWING_DAMPING * w * swinging) * time / 4;
                swung += swinging * time / 4;
            }
            if (Math.abs(swung) > PhonePet.WIDEST - SWAY) { swung = Math.copySign(PhonePet.WIDEST - SWAY, swung); swinging *= -0.3; }
        } else swung = swinging = lastSpeed = lastTurning = 0;
        swungAt = now;
        lastX = x;
        lastYaw = yaw;
    }

    private static void pet(MatrixStack m, OrderedRenderCommandQueue q, PhoneCosmetics.Model model, PhoneCosmetics.Case c, int light) {
        float size = petSize();
        SkinFaces.Skin skin = c.skin() ? SkinFaces.own() : null;
        Identifier texture = skin == null ? PhoneTextures.petPicture(c.id()) : skin.texture(); // null for the moment it is being read
        if (size <= 0 || texture == null) return;
        PhonePet pet = PhonePet.of(c, model, skin != null && skin.slim());
        double now = (System.nanoTime() - START) / 1e9;
        if (PhoneOS.get().settings().reducedMotion) pet.pose(0, 0, 0);
        else {
            swing(now, heldAt);
            pet.pose(now, (float) (swung + SWAY * Math.sin(2 * Math.PI * now / 2.9)), SWAY * (float) Math.sin(2 * Math.PI * now / 3.7));
        }
        m.push();
        float x = -model.width() / 2;
        m.translate(x, pet.armY, 0); // it goes into the phone's corner
        m.scale(size, size, size);
        m.translate(-x, -pet.armY, 0);
        submit(m, q, pet.plain, pet.plainColours, RenderLayers.entitySolid(PhoneTextures.get("white")), -1, 1, light, null);
        submit(m, q, pet.vertices, pet.colours, skin == null ? RenderLayers.entitySolid(texture) : RenderLayers.entityCutout(texture), -1, 1, light, null);
        m.pop();
    }

    private static void submit(MatrixStack m, OrderedRenderCommandQueue q, PhoneMesh mesh, PhoneMesh.Mat mat, Identifier texture, int tint, int light, Vector3f eye) {
        submit(m, q, mesh.vertices(mat), mesh.colours(mat), RenderLayers.entitySolid(texture), tint, 1, light, eye);
    }

    /** @param tall how much of the texture's height a phone's width is; 1 where it isn't one picture over the whole back */
    private static void submit(MatrixStack m, OrderedRenderCommandQueue q, float[] v, int[] colours, net.minecraft.client.render.RenderLayer layer, int tint, float tall, int light, Vector3f eye) {
        if (v.length == 0) return;
        float shift = 0.5f - 0.5f * tall;
        q.submitCustom(m, layer, (e, vc) -> {
            //? if >=1.21
            for (int i = 0, k = 0; k < colours.length; i += PhoneMesh.STRIDE, k++) {
                if (eye != null && (k & 3) == 0 && PhoneMesh.facesAway(v, i, eye.x, eye.y, eye.z)) { i += 3 * PhoneMesh.STRIDE; k += 3; continue; }
                vc.vertex(e, v[i], v[i + 1], v[i + 2]).color(tint == -1 ? colours[k] : multiply(colours[k], tint)).texture(v[i + 3], v[i + 4] * tall + shift)
                        .overlay(OverlayTexture.DEFAULT_UV).light(light).normal(e, v[i + 5], v[i + 6], v[i + 7]);
            }
            //? else
            //- // One value at a time, thousands of points a frame are slow in these versions; this is the call Minecraft's own models use.
            //- org.joml.Matrix4f p = new org.joml.Matrix4f(e.getPositionMatrix());
            //- float unit = 1 / (float) Math.cbrt(Math.abs(p.determinant3x3())); // the phone is only ever scaled evenly
            //- org.joml.Vector3f at = new org.joml.Vector3f(), n = new org.joml.Vector3f();
            //- for (int i = 0, k = 0; k < colours.length; i += PhoneMesh.STRIDE, k++) {
            //-     if (eye != null && (k & 3) == 0 && PhoneMesh.facesAway(v, i, eye.x, eye.y, eye.z)) { i += 3 * PhoneMesh.STRIDE; k += 3; continue; }
            //-     int c = tint == -1 ? colours[k] : multiply(colours[k], tint);
            //-     p.transformPosition(v[i], v[i + 1], v[i + 2], at);
            //-     p.transformDirection(v[i + 5], v[i + 6], v[i + 7], n).mul(unit);
            //-     vc.vertex(at.x, at.y, at.z, (c >> 16 & 255) / 255f, (c >> 8 & 255) / 255f, (c & 255) / 255f, (c >>> 24) / 255f,
            //-             v[i + 3], v[i + 4] * tall + shift, OverlayTexture.DEFAULT_UV, light, n.x, n.y, n.z);
            //- }
            //? end
        });
    }

    static int multiply(int a, int b) {
        int r = ((a >> 16) & 255) * ((b >> 16) & 255) / 255, g = ((a >> 8) & 255) * ((b >> 8) & 255) / 255, bl = (a & 255) * (b & 255) / 255;
        return 0xFF000000 | r << 16 | g << 8 | bl;
    }

    // ---- live screen ----
    private record Op(boolean text, float x, float y, float w, float h, int top, int bottom, String s, float scale, float z) {}

    /** Paints the simple screen; returns the z of its topmost layer. */
    private static float screen(MatrixStack m, OrderedRenderCommandQueue q, PhoneMesh mesh, ScreenPainter.Snapshot snap, float zBase) {
        float u = Math.min(mesh.displayHalfW * 2 / ScreenPainter.W, mesh.displayHalfH * 2 / ScreenPainter.H);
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
        return z[0];
    }

    // ---- geometry ----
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

    /** How far to the side the phone is held: near the window's edge, clear of the hotbar, in any window shape. Also for tests. */
    public static float restX() {
        var win = MinecraftClient.getInstance().getWindow();
        float aspect = (float) win.getFramebufferWidth() / win.getFramebufferHeight();
        return Math.max(0.27f, Math.min(0.58f, VIEW * HELD_Z / 2 * aspect - HELD_HEIGHT * 0.25f - 0.05f));
    }

    private static float lerp(float t, float a, float b) { return a + (b - a) * t; }
}
