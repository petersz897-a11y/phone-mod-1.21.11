package dev.craftphone.render;

import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PhoneMeshTest {
    private static final int S = PhoneMesh.STRIDE;

    @Test void everyModelIsCheapAndMadeOfQuads() {
        for (PhoneCosmetics.Model model : PhoneCosmetics.MODELS) {
            PhoneMesh mesh = PhoneMesh.of(model);
            assertTrue(mesh.vertexCount() < 6000, model.id() + ": " + mesh.vertexCount() + " vertices");
            assertTrue(mesh.vertexCount() > 1000, model.id() + " is a real mesh, not a box");
            for (PhoneMesh.Mat mat : PhoneMesh.Mat.values()) {
                assertEquals(0, mesh.vertices(mat).length % (4 * S), model.id() + " " + mat + " whole quads");
                assertEquals(mesh.vertices(mat).length / S, mesh.colours(mat).length);
            }
            assertSame(mesh, PhoneMesh.of(model), "built once and cached");
        }
    }

    /** Winding agrees with the normals everywhere: nothing is culled from the outside or lit black. */
    @Test void windingMatchesNormals() {
        for (PhoneCosmetics.Model model : PhoneCosmetics.MODELS) {
            PhoneMesh mesh = PhoneMesh.of(model);
            for (PhoneMesh.Mat mat : PhoneMesh.Mat.values()) windingMatchesNormals(mesh.vertices(mat), model.id() + " " + mat);
            for (PhoneCosmetics.Case c : PhoneCosmetics.CASES) for (boolean slim : new boolean[]{true, false}) windingMatchesNormals(PhoneCaseMesh.of(c, model, slim).vertices, model.id() + " " + c.id());
        }
    }

    private static void windingMatchesNormals(float[] v, String what) {
        for (int q = 0; q < v.length; q += 4 * S) {
            double[] face = faceNormal(v, q);
            for (int k = 0; k < 4; k++) {
                int i = q + k * S;
                double nx = v[i + 5], ny = v[i + 6], nz = v[i + 7];
                assertEquals(1, Math.sqrt(nx * nx + ny * ny + nz * nz), 1e-4, "unit normal");
                if (face != null) assertTrue(face[0] * nx + face[1] * ny + face[2] * nz > 0.05,
                        what + " quad " + q / (4 * S) + " faces against its normal: " + java.util.Arrays.toString(java.util.Arrays.copyOfRange(v, q, q + 4 * S)));
            }
        }
    }

    /** Ears may stand out of the case, but never over the screen, the camera or the buttons. */
    @Test void whatStandsOutOfACaseIsInNobodysWay() {
        for (PhoneCosmetics.Model model : PhoneCosmetics.MODELS) for (PhoneCosmetics.Case c : PhoneCosmetics.CASES) {
            PhoneCaseMesh parts = PhoneCaseMesh.of(c, model, false);
            PhoneMesh phone = PhoneMesh.of(model);
            float[] v = parts.vertices;
            String what = model.id() + " " + c.id();
            assertTrue(v.length / S < 6000, what + ": " + v.length / S + " vertices");
            assertEquals(v.length / S, parts.colours.length);
            float w = model.width(), h = model.height(), front = model.depth() / 2, camera = w * (model.rugged() ? 0.57f : 0.49f);
            for (int i = 0; i < v.length; i += S) {
                float x = v[i], y = v[i + 1], z = v[i + 2];
                if (Math.abs(x) < phone.displayHalfW && Math.abs(y) < phone.displayHalfH) assertTrue(z < front, what + " covers the screen");
                if (x > w / 2 - camera && x < w * 0.43f && y > h / 2 - camera && y < h / 2 - 0.07f * w) assertTrue(z > -front, what + " covers the camera");
                if (Math.abs(x) > w / 2) assertTrue(y > h * 0.29f, what + " covers a button at " + y / h);
            }
            assertEquals(c.skin() || java.util.Set.of("dog", "frog", "cat", "panda", "bunny", "axolotl", "bee", "shark").contains(c.id()), v.length > 0, what);
        }
    }

    @Test void everyCaseWithItsOwnColoursHasAPicture() {
        assertEquals(13, PhoneCosmetics.CASES.stream().filter(c -> c.picture() || c.skin()).count());
        for (PhoneCosmetics.Case c : PhoneCosmetics.CASES) if (c.picture()) assertNotNull(getClass().getResource("/assets/craftphone/textures/gui/cases/" + c.id() + ".png"), c.id());
        assertNotNull(getClass().getResource("/assets/craftphone/textures/gui/cases/previews.png"));
    }

    /** From the front and from behind: what is skipped faces away, what faces the eye stays, and it is worth it. */
    @Test void onlyFacesTurnedAwayAreSkipped() {
        for (PhoneCosmetics.Model model : PhoneCosmetics.MODELS) for (float z : new float[]{1, -1}) {
            PhoneMesh mesh = PhoneMesh.of(model);
            int hidden = 0, all = 0;
            for (PhoneMesh.Mat mat : PhoneMesh.Mat.values()) {
                float[] v = mesh.vertices(mat);
                for (int q = 0; q < v.length; q += 4 * S, all++) {
                    boolean skipped = PhoneMesh.facesAway(v, q, 0.1f, 0.2f, z);
                    if (skipped) hidden++;
                    boolean inView = false; // either half of a slightly bent quad
                    for (int half = 1; half < 3; half++) {
                        float[] t = new float[4 * S];
                        for (int k = 0; k < 4; k++) System.arraycopy(v, q + (k == 0 ? 0 : k == 1 ? half : half + 1) * S, t, k * S, S);
                        double[] n = faceNormal(t, 0);
                        inView |= n != null && n[0] * (0.1 - v[q]) + n[1] * (0.2 - v[q + 1]) + n[2] * (z - v[q + 2]) > 1e-3;
                    }
                    if (inView) assertFalse(skipped, model.id() + " " + mat + " quad " + q / (4 * S) + " is in view");
                }
            }
            assertTrue(hidden > all / 4, model.id() + " from " + z + ": " + hidden + " of " + all + " skipped");
        }
    }

    @Test void displayHasTheInterfaceAspectAndEvenBezels() {
        for (PhoneCosmetics.Model model : PhoneCosmetics.MODELS) {
            PhoneMesh mesh = PhoneMesh.of(model);
            assertEquals((double) LiveScreenPolicy.W / LiveScreenPolicy.H, mesh.displayHalfW / mesh.displayHalfH, 1e-4, model.id());
            float side = model.width() / 2 - mesh.displayHalfW, top = model.height() / 2 - mesh.displayHalfH;
            assertTrue(side >= model.bezel() - 1e-5 && side > 0.005, model.id() + " side bezel " + side);
            assertTrue(Math.abs(top - side) < 0.004, model.id() + " bezels even: side " + side + " top " + top);
            assertTrue(mesh.screenZ > model.depth() / 2, "screen in front of the body");
            // The front glass is the highest part of the body: the screen quad must sit just above it.
            float glassTop = -Float.MAX_VALUE;
            float[] v = mesh.vertices(PhoneMesh.Mat.PLAIN);
            for (int i = 0; i < v.length; i += S) if (Math.abs(v[i]) < mesh.displayHalfW && Math.abs(v[i + 1]) < mesh.displayHalfH * 0.5f) glassTop = Math.max(glassTop, v[i + 2]);
            assertTrue(mesh.screenZ - glassTop > 0.0004 && mesh.screenZ - glassTop < 0.002, model.id() + " screen over glass: " + (mesh.screenZ - glassTop));
        }
    }

    @Test void theRoundDisplayStaysOnTheFlatGlass() {
        for (PhoneCosmetics.Model model : PhoneCosmetics.MODELS) {
            PhoneMesh mesh = PhoneMesh.of(model);
            float[][] rows = mesh.displayRows();
            assertEquals(mesh.displayHalfH, rows[rows.length - 1][0], 1e-6);
            float ef = model.depth() * 0.24f, glass = model.radius() - ef - Math.min(0.0012f, model.depth() * 0.07f);
            for (int i = 0; i < rows.length; i++) {
                assertTrue(i == 0 || rows[i][0] > rows[i - 1][0], "from bottom to top");
                double dx = rows[i][1] - (model.width() / 2 - model.radius()), dy = Math.abs(rows[i][0]) - (model.height() / 2 - model.radius());
                assertTrue(dx <= 0 || dy <= 0 || Math.hypot(dx, dy) < glass, model.id() + " row " + i + " reaches over the rim");
            }
        }
    }

    @Test void ruggedCornersBulgeAndCameraStandsOut() {
        PhoneCosmetics.Model rugged = PhoneCosmetics.model("rugged"), classic = PhoneCosmetics.model("classic");
        assertTrue(maxAbs(PhoneMesh.of(rugged).vertices(PhoneMesh.Mat.FRAME), 0) > rugged.width() / 2 + 0.004, "rugged bumper corners stick out");
        float[] lens = PhoneMesh.of(classic).vertices(PhoneMesh.Mat.LENS);
        assertTrue(lens.length > 0, "lens glass");
        for (int i = 0; i < lens.length; i += S) assertTrue(lens[i + 2] < -classic.depth() / 2, "lenses sit on the back module");
    }

    @Test void theWallpaperIsOpaqueAndItsGlowHasNoEdge() {
        int n = PhoneTextures.SIZE;
        int[] px = PhoneTextures.wallpaperPixels(0xFF203050, 0xFF10131A, 0xFF5B8CFF, 2.1);
        for (int i = 0; i < px.length; i++) {
            assertEquals(0xFF, px[i] >>> 24, "opaque");
            if (i % n > 0) for (int shift = 0; shift < 24; shift += 8)
                assertTrue(Math.abs((px[i] >> shift & 0xFF) - (px[i - 1] >> shift & 0xFF)) <= 3, "no edge at " + i % n + ", " + i / n);
        }
        assertTrue((px[n / 6 * n + 2] & 0xFF) > (px[n / 6 * n + n - 3] & 0xFF) + 20, "the accent colour glows at the upper left");
    }

    @Test void texturesTileAndMipmapsAverage() {
        for (String p : new String[]{"plain", "carbon", "leather", "grid", "stripes", "sparkle", "white"}) {
            int[] px = PhoneTextures.casePixels(p);
            assertEquals(PhoneTextures.SIZE * PhoneTextures.SIZE, px.length);
            for (int c : px) assertEquals(0xFF, c >>> 24, "opaque");
        }
        assertEquals(0xFF7F7F7F, PhoneTextures.half(new int[]{0xFF000000, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF000000}, 2)[0]);
        int[] lens = PhoneTextures.lensPixels();
        assertEquals(0xFF09090B, lens[0], "lens corners are the dark barrel");
    }

    private static double maxAbs(float[] v, int axis) {
        double m = 0;
        for (int i = 0; i < v.length; i += S) m = Math.max(m, Math.abs(v[i + axis]));
        return m;
    }

    /** Normal of the quad's first non-degenerate triangle (counter-clockwise), or null if it has no area. */
    private static double[] faceNormal(float[] v, int q) {
        int[][] tris = {{0, 1, 2}, {0, 2, 3}};
        for (int[] t : tris) {
            int a = q + t[0] * S, b = q + t[1] * S, c = q + t[2] * S;
            double ux = v[b] - v[a], uy = v[b + 1] - v[a + 1], uz = v[b + 2] - v[a + 2];
            double wx = v[c] - v[a], wy = v[c + 1] - v[a + 1], wz = v[c + 2] - v[a + 2];
            double nx = uy * wz - uz * wy, ny = uz * wx - ux * wz, nz = ux * wy - uy * wx, l = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (l > 1e-12) return new double[]{nx / l, ny / l, nz / l};
        }
        return null;
    }

    @Test
    void everyAppHasAnIconWithRoundCorners() {
        for (AppInfo app : AppRegistry.all()) {
            int[] px = PhoneTextures.iconPixels(app.id());
            assertNotNull(px, app.id());
            assertEquals(256 * 256, px.length, app.id());
            assertEquals(0, px[0] >>> 24, app.id());
            assertEquals(255, px[128 * 256 + 128] >>> 24, app.id());
        }
        assertNull(PhoneTextures.iconPixels("no-such-app"));
    }
}
