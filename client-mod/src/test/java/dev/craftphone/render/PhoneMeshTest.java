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
            for (PhoneCosmetics.Case c : PhoneCosmetics.CASES) for (boolean slim : new boolean[]{true, false}) {
                PhonePet pet = PhonePet.of(c, model, slim);
                if (pet == null) continue;
                pet.pose(1.3, 20, -10);
                windingMatchesNormals(pet.vertices, model.id() + " " + c.id());
                windingMatchesNormals(pet.plain, model.id() + " the chain of " + c.id());
            }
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

    /** The animal hangs beside the phone: never in front of the screen, over the camera or the buttons, whatever it is doing. */
    @Test void whatHangsOnACaseIsInNobodysWay() {
        for (PhoneCosmetics.Model model : PhoneCosmetics.MODELS) for (PhoneCosmetics.Case c : PhoneCosmetics.CASES) {
            PhonePet pet = PhonePet.of(c, model, false);
            assertEquals(c.picture(), pet != null, c.id());
            if (pet == null) continue;
            PhoneMesh phone = PhoneMesh.of(model);
            String what = model.id() + " " + c.id();
            assertTrue(pet.vertices.length / S < 1500, what + ": " + pet.vertices.length / S + " vertices");
            assertEquals(pet.vertices.length / S, pet.colours.length);
            assertEquals(pet.plain.length / S, pet.plainColours.length);
            for (double t = 0; t < 12; t += 0.17) {
                pet.pose(t, 0, 0);
                float[] v = pet.vertices;
                for (int i = 0; i < v.length; i += S) {
                    float x = v[i], y = v[i + 1];
                    assertTrue(x < -phone.displayHalfW || v[i + 2] < 0, what + " covers the screen at " + t);
                    assertTrue(x < 0, what + " covers the camera");
                    assertTrue(-x - model.width() / 2 < pet.left && y > pet.bottom() && y < pet.top() && Math.abs(v[i + 2]) < pet.deep, what + " is out of its place at " + t + ": " + x + " " + y + " " + v[i + 2]);
                }
            }
        }
    }

    @Test void whatHangsOnACaseMovesAndHoldsStillWithReducedMotion() {
        for (PhoneCosmetics.Case c : PhoneCosmetics.CASES) {
            PhonePet pet = PhonePet.of(c, PhoneCosmetics.MODELS.get(0), false);
            if (pet == null) continue;
            pet.pose(0, 0, 0);
            float[] before = pet.vertices.clone();
            pet.pose(0, 0, 0);
            assertArrayEquals(before, pet.vertices, c.id());
            pet.pose(0.4, 0, 0);
            assertFalse(java.util.Arrays.equals(before, pet.vertices), c.id() + " moves");
        }
    }

    @Test void everyCaseWithItsOwnColoursHasAPicture() {
        assertEquals(13, PhoneCosmetics.CASES.stream().filter(PhoneCosmetics.Case::picture).count());
        for (PhoneCosmetics.Case c : PhoneCosmetics.CASES) if (c.picture()) assertNotNull(getClass().getResource("/assets/craftphone/textures/gui/cases/" + c.id() + ".png"), c.id());
        for (PhoneCosmetics.Case c : PhoneCosmetics.CASES) if (c.picture() && !c.skin()) assertNotNull(getClass().getResource("/assets/craftphone/textures/gui/cases/pet_" + c.id() + ".png"), c.id());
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

    @Test void everyWallpaperIsOpaqueCalmAtTheTopAndAlwaysTheSame() {
        int n = 256;
        for (PhoneCosmetics.Wallpaper w : PhoneCosmetics.WALLPAPERS) {
            int top = w.top() == 0 ? 0xFF18203A : w.top(), bottom = w.bottom() == 0 ? 0xFF0A0D18 : w.bottom(), glow = w.glow() == 0 ? 0xFF5B8CFF : w.glow();
            int[] px = Wallpapers.paint(n, w.scene(), top, bottom, glow, 2.1);
            for (int c : px) assertEquals(0xFF, c >>> 24, w.id() + " is opaque");
            assertArrayEquals(px, Wallpapers.paint(n, w.scene(), top, bottom, glow, 2.1), w.id());
            if (w.id().equals("aurora") || w.id().equals("nether")) continue; // light and rocks up there
            int clear = 0;
            for (int i = 0; i < n * n / 8; i++) if (Math.abs((px[i] >> 8 & 0xFF) - (top >> 8 & 0xFF)) < 24) clear++;
            assertTrue(clear > n * n / 8 * 0.97, w.id() + ": the time is readable on its sky");
        }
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
