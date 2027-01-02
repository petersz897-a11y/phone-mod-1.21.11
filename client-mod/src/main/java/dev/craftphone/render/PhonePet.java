package dev.craftphone.render;

import dev.craftphone.hold.PhoneCosmetics;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The animal of a phone case: a little blocky figure on a chain, from an arm at the phone's upper left corner (seen from the front). Its
 * boxes and movements come from cases/pets.txt (made by icons/pets.py, which explains the format). {@link #pose} moves it; its vertices
 * are in the phone's own space and vertex format (see {@link PhoneMesh}). It hangs beside the phone: in nobody's way. Pure maths, unit-tested.
 */
public final class PhonePet {
    private record Key(String phoneCase, PhoneCosmetics.Model model, boolean slim) {}
    private record Move(String axis, String kind, float far, float seconds, float phase, float every) {}
    private record Part(int on, float[] pivot, List<Move> moves, int from, int to) {}

    private static final Map<Key, PhonePet> CACHE = new ConcurrentHashMap<>();
    private static final List<String> LINES = lines();

    private static final int S = PhoneMesh.STRIDE, WHITE = 0xFFFFFFFF, TEXTURE = 64;
    /** In blocks: a figure of its own size, the chain, the arm, and how far below the phone's top the arm is. */
    private static final float TALL = 0.1f, SHORTEST = 14, CHAIN = 0.028f, ARM = 0.008f, DOWN = 0.03f, GAP = 0.004f;
    private static final int LINKS = 4, LINK_LIGHT = 0xFFD3D7DE, LINK_DARK = 0xFF9AA0AB;
    private static final float FACING = 13, LOOKS = 9, LOOKS_SECONDS = 5.3f; // turned towards the phone, so that its side is seen as well
    private static final double MEASURED_SECONDS = 9, MEASURED_STEP = 0.19;
    private static final float INSET = 0.06f; // of a pixel: smooth filtering would mix in the neighbour in the texture

    private final float[] model; // in the figure's pixels
    private final List<Part> parts = new ArrayList<>();
    private final float pixel, hook;
    private float armX;
    /** The height its arm is at. */
    final float armY;
    private float[] fixed = {}; // the arm, and the links of the chain in the space that swings
    private final Matrix4f[] at;

    /** The figure, in its own texture; and the arm with the chain, in plain colours. */
    final float[] vertices;
    float[] plain = {};
    final int[] colours, plainColours;
    /** How far it reaches beyond the phone's left side at rest, and at most; and in front of and behind its middle. */
    public final float beside, left, deep;
    /** The most degrees it swings. */
    static final float WIDEST = 26;

    /** Null for a case nothing hangs on. @param slim the skin's arms are three pixels wide instead of four */
    public static PhonePet of(PhoneCosmetics.Case c, PhoneCosmetics.Model model, boolean slim) {
        return c.picture() ? CACHE.computeIfAbsent(new Key(c.id(), model, slim && c.skin()), k -> new PhonePet(c, model, slim)) : null;
    }

    private static List<String> lines() {
        try (InputStream in = PhonePet.class.getResourceAsStream("/assets/craftphone/textures/gui/cases/pets.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private PhonePet(PhoneCosmetics.Case c, PhoneCosmetics.Model phone, boolean slim) {
        PhoneMesh.FloatList v = new PhoneMesh.FloatList();
        float size = 0, hangs = 0, far = 0;
        boolean mine = false;
        for (String line : LINES) {
            String[] w = line.split(" ");
            if (w[0].equals("figure")) {
                mine = w[1].equals(c.id());
                if (mine) { size = number(w[2]); hangs = number(w[3]); }
            } else if (!mine) continue;
            else if (w[0].equals("part")) parts.add(new Part((int) number(w[1]), new float[]{number(w[2]), number(w[3]), number(w[4])}, new ArrayList<>(), v.n, v.n));
            else if (w[0].equals("move")) last().moves.add(new Move(w[1], w[2], number(w[3]), number(w[4]), number(w[5]), number(w[6])));
            else if (w[10].equals("all") || w[10].equals(slim ? "slim" : "wide")) {
                float[] b = new float[9];
                for (int i = 0; i < 9; i++) b[i] = number(w[i + 1]);
                box(v, b);
                Part p = last();
                parts.set(parts.size() - 1, new Part(p.on, p.pivot, p.moves, p.from, v.n));
                float reach = Math.max(Math.abs(b[2]), Math.abs(b[2] + b[5]));
                far = Math.max(far, (float) Math.hypot(reach, Math.max(Math.abs(b[4]), Math.abs(b[4] + b[7]))));
            }
        }
        model = v.toArray();
        vertices = model.clone();
        colours = new int[model.length / S];
        java.util.Arrays.fill(colours, WHITE);
        at = new Matrix4f[parts.size()];
        pixel = TALL / Math.max(SHORTEST, size);
        hook = hangs;
        armY = phone.height() / 2 - DOWN;
        float half = towardsPhone(phone.depth()), reach = half + GAP, hw = phone.width() / 2;
        armX = -hw - reach;
        beside = reach + half;
        left = reach + (far + 2) * pixel + (CHAIN + TALL) * (float) Math.sin(Math.toRadians(WIDEST)) / 2;
        deep = (far + 2) * pixel;

        PhoneMesh.FloatList f = new PhoneMesh.FloatList();
        plainColours = new int[24 * (1 + LINKS)];
        cuboid(f, armX - ARM / 2, armY - ARM / 2, -ARM / 2, reach + ARM / 2 + 0.003f, ARM, ARM);
        for (int i = 0; i < 24; i++) plainColours[i] = c.edge();
        float link = CHAIN / LINKS;
        for (int i = 0; i < LINKS; i++) { // flat links, every other one turned a quarter
            float wide = i % 2 == 0 ? 0.0052f : 0.0018f, thick = i % 2 == 0 ? 0.0018f : 0.0052f;
            cuboid(f, -wide / 2, -(i + 1) * link - 0.001f, -thick / 2, wide, link + 0.001f, thick);
            java.util.Arrays.fill(plainColours, 24 * (i + 1), 24 * (i + 2), i % 2 == 0 ? LINK_LIGHT : LINK_DARK);
        }
        fixed = f.toArray();
        plain = fixed.clone();
        pose(0, 0, 0);
    }

    /** The highest and the lowest it gets. */
    float top() { return armY + 0.03f; }

    float bottom() { return armY - CHAIN - 1.6f * TALL; }

    private static float number(String s) { return Float.parseFloat(s); }

    private Part last() { return parts.get(parts.size() - 1); }

    /** How far it reaches towards the phone in all it does; what is behind the phone may be there. */
    private float towardsPhone(float back) {
        float most = 0;
        for (double t = 0; t < MEASURED_SECONDS; t += MEASURED_STEP) {
            pose(t, 0, 0);
            for (int i = 0; i < vertices.length; i += S) if (vertices[i + 2] > -back) most = Math.max(most, vertices[i]);
        }
        return most;
    }

    /** u v x y z w h d puff: six faces, unfolded as Minecraft's boxes are; a flat one has two. */
    private static void box(PhoneMesh.FloatList out, float[] b) {
        float u = b[0], v = b[1], w = b[5], h = b[6], d = b[7], p = b[8], x0 = b[2] - p, y0 = b[3] - p, z0 = b[4] - p, x1 = b[2] + w + p, y1 = b[3] + h + p, z1 = b[4] + d + p;
        if (w * h > 0) {
            face(out, u + d, v + d, w, h, 0, 0, 1, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1);
            face(out, u + 2 * d + w, v + d, w, h, 0, 0, -1, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0);
        }
        if (d * h > 0) {
            face(out, u, v + d, d, h, -1, 0, 0, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
            face(out, u + d + w, v + d, d, h, 1, 0, 0, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1);
        }
        if (w * d > 0) {
            face(out, u + d, v, w, d, 0, 1, 0, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0);
            face(out, u + d + w, v, w, d, 0, -1, 0, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
        }
    }

    private static void cuboid(PhoneMesh.FloatList out, float x, float y, float z, float w, float h, float d) { box(out, new float[]{0, 0, x, y, z, w, h, d, 0}); }

    /** Four corners from the lower left one on, seen from outside. */
    private static void face(PhoneMesh.FloatList out, float u, float v, float w, float h, float nx, float ny, float nz, float... c) {
        float[] us = {u + INSET, u + w - INSET, u + w - INSET, u + INSET}, vs = {v + h - INSET, v + h - INSET, v + INSET, v + INSET};
        for (int i = 0; i < 4; i++) for (float f : new float[]{c[i * 3], c[i * 3 + 1], c[i * 3 + 2], us[i] / TEXTURE, vs[i] / TEXTURE, nx, ny, nz}) out.add(f);
    }

    /**
     * Moves everything to where it is at a moment.
     * @param seconds the time of its own movements; 0 for reduced motion
     * @param sideways degrees it swings on its chain to the right, and forwards
     */
    void pose(double seconds, float sideways, float forwards) {
        Matrix4f swinging = new Matrix4f().translation(armX, armY - ARM / 2, 0).rotateZ(rad(sideways)).rotateX(rad(forwards));
        move(fixed, plain, 0, Math.min(fixed.length, 24 * S), new Matrix4f());
        move(fixed, plain, 24 * S, fixed.length, swinging);
        Matrix4f root = new Matrix4f(swinging).translate(0, -CHAIN, 0).rotateY(rad(FACING + LOOKS * (float) Math.sin(2 * Math.PI * seconds / LOOKS_SECONDS))).scale(pixel).translate(0, -hook, 0);
        for (int i = 0; i < parts.size(); i++) {
            Part p = parts.get(i);
            Matrix4f m = at[i] = new Matrix4f(p.on < 0 ? root : at[p.on]).translate(p.pivot[0], p.pivot[1], p.pivot[2]);
            for (Move k : p.moves) {
                float by = amount(k, seconds);
                switch (k.axis) {
                    case "rx" -> m.rotateX(rad(by));
                    case "ry" -> m.rotateY(rad(by));
                    case "rz" -> m.rotateZ(rad(by));
                    case "x" -> m.translate(by, 0, 0);
                    case "y" -> m.translate(0, by, 0);
                    default -> m.translate(0, 0, by);
                }
            }
            move(model, vertices, p.from, p.to, m.translate(-p.pivot[0], -p.pivot[1], -p.pivot[2]));
        }
    }

    private static float rad(float degrees) { return (float) Math.toRadians(degrees); }

    /** swing: to and fro; fall: again and again one way; pose: there and back now and then; wag: to and fro now and then. */
    private static float amount(Move m, double t) {
        if (m.kind.equals("swing")) return m.far * (float) Math.sin(2 * Math.PI * (t / m.seconds + m.phase));
        if (m.kind.equals("fall")) return m.far * (float) part(t / m.seconds + m.phase);
        double now = part(t / m.every + m.phase) * m.every, hold = m.kind.equals("pose") ? m.seconds : 0.4 * m.every;
        double k = Math.max(0, Math.min(1, Math.min(now, hold - now) / hold * 3.2));
        k *= k * (3 - 2 * k);
        return (float) (m.far * k * (m.kind.equals("pose") ? 1 : Math.sin(2 * Math.PI * t / m.seconds)));
    }

    private static double part(double t) { return t - Math.floor(t); }

    private static void move(float[] from, float[] to, int start, int end, Matrix4f m) {
        Vector3f p = new Vector3f();
        for (int i = start; i < end; i += S) {
            m.transformPosition(from[i], from[i + 1], from[i + 2], p);
            to[i] = p.x; to[i + 1] = p.y; to[i + 2] = p.z;
            to[i + 3] = from[i + 3]; to[i + 4] = from[i + 4];
            m.transformDirection(from[i + 5], from[i + 6], from[i + 7], p).normalize();
            to[i + 5] = p.x; to[i + 6] = p.y; to[i + 7] = p.z;
        }
    }
}
