package dev.craftphone.browser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class WebPolicyTest {
    @Test void phonePageIsMobileWidthWithTheRectsAspect() {
        assertArrayEquals(new int[]{384, 768}, WebPolicy.viewSize(150, 300, false, 3, 1, WebPolicy.MAX_W, WebPolicy.MAX_H));
        assertArrayEquals(new int[]{384, 768}, WebPolicy.viewSize(150, 300, false, 1, 1, WebPolicy.MAX_W, WebPolicy.MAX_H)); // independent of GUI scale
    }

    @Test void fullScreenUsesWindowPixelsButFitsTheSharedFrame() {
        assertArrayEquals(new int[]{1200, 600}, WebPolicy.viewSize(600, 300, true, 2, 1, WebPolicy.MAX_W, WebPolicy.MAX_H));
        int[] big = WebPolicy.viewSize(1500, 1000, true, 2, 1, WebPolicy.MAX_W, WebPolicy.MAX_H); // 3000x2000 wanted
        assertTrue(big[0] <= WebPolicy.MAX_W && big[1] <= WebPolicy.MAX_H);
        assertEquals(1.5, big[0] / (double) big[1], 0.01);
    }

    @Test void pagePictureMatchesTheScreenPixelForPixel() {
        for (int scale = 4; scale <= 8; scale++) { // the phone: 144 units wide
            double d = WebPolicy.density(scale);
            int[] v = WebPolicy.viewSize(144, 260, false, scale, d, WebPolicy.MAX_PICTURE_W, WebPolicy.MAX_PICTURE_H);
            assertEquals(144 * scale, v[0] * d, 1e-9, "scale " + scale);
            assertArrayEquals(new int[]{144 * scale, 260 * scale}, WebPolicy.shownPart(144 * scale, (int) Math.ceil(v[1] * d), 144, 260, false, scale));
        }
        double d = WebPolicy.density(7); // a 4K window in full screen
        int[] v = WebPolicy.viewSize(1280, 720, true, 3, d, WebPolicy.MAX_PICTURE_W, WebPolicy.MAX_PICTURE_H);
        assertTrue(v[0] * d >= 3840 && v[1] * d >= 2160, "never less than the window");
        assertArrayEquals(new int[]{3840, 2160}, WebPolicy.shownPart((int) Math.ceil(v[0] * d), (int) Math.ceil(v[1] * d), 1280, 720, true, 3));
    }

    @Test void picturesAreCopiedInSmallPartsButInTime() {
        int big = 1954 * 924;
        assertEquals(3, WebPolicy.pictureParts(big, 1), "a fast game: a few frames");
        assertEquals(1, WebPolicy.pictureParts(big, 8), "at 120 a second there is only time for one");
        assertEquals(1, WebPolicy.pictureParts(400 * 800, 1), "a small picture at once");
        assertTrue(WebPolicy.pictureGapNanos(5) < 1e9 / 60, "sixty pictures a second");
        assertTrue(WebPolicy.pictureGapNanos(25) > 1e9 / 35, "half as many when the game is slow itself");
    }

    @Test void onlyEncryptedSitesCanGetTheMicrophone() {
        assertEquals("https://discord.com", WebPolicy.origin("https://discord.com/channels/@me"));
        assertEquals("https://a.example:8443", WebPolicy.origin("https://a.example:8443/x"));
        assertNull(WebPolicy.origin("http://discord.com/"));
        assertNull(WebPolicy.origin("nonsense"));
    }

    @Test void anOpenTabOfTheSameSiteIsFoundAgain() {
        assertTrue(WebPolicy.sameSite("https://m.youtube.com/watch?v=1", "https://www.youtube.com/"));
        assertFalse(WebPolicy.sameSite("https://notyoutube.com/", "https://youtube.com/"));
        assertFalse(WebPolicy.sameSite("", "https://youtube.com/"));
    }

    @Test void sitesThatOnlyPointToTheirAppAreShownInTheirComputerVersion() {
        assertTrue(WebPolicy.wantsDesktop("https://discord.com/app", false));
        assertTrue(WebPolicy.wantsDesktop("https://www.tiktok.com/foryou", true));
        assertFalse(WebPolicy.wantsDesktop("https://www.tiktok.com", false), "too wide for the downloaded browser");
        assertFalse(WebPolicy.wantsDesktop("https://m.youtube.com", true));
    }

    @Test void screenPointsMapOntoThePage() {
        // a 360x720 page drawn into a 150x300 rect at (10, 20)
        assertArrayEquals(new int[]{0, 0}, WebPolicy.toPage(10, 20, 10, 20, 150, 300, 360, 720));
        assertArrayEquals(new int[]{180, 360}, WebPolicy.toPage(85, 170, 10, 20, 150, 300, 360, 720));
        assertArrayEquals(new int[]{359, 719}, WebPolicy.toPage(500, 900, 10, 20, 150, 300, 360, 720)); // clamped
    }

    @Test void onlyWebAddressesLoad() {
        assertTrue(WebPolicy.loadable("https://example.com/a?b"));
        assertTrue(WebPolicy.loadable("http://127.0.0.1:18107/"));
        for (String bad : new String[]{"file:///C:/Windows/win.ini", "javascript:alert(1)", "chrome://settings", "about:blank", "ftp://x.org", "nonsense"})
            assertFalse(WebPolicy.loadable(bad), bad);
    }

    @Test void googleSignInGetsAnHonestNotice() {
        assertTrue(WebPolicy.mayRefuseSignIn("https://accounts.google.com/v3/signin"));
        assertFalse(WebPolicy.mayRefuseSignIn("https://www.google.com/search?q=x"));
    }

    @Test void downloadNamesCannotEscapeOrHide() {
        assertEquals("passwd", WebPolicy.safeFileName("../../etc/passwd"));
        assertEquals("evil.bat", WebPolicy.safeFileName("C:\\Windows\\evil.bat"));
        assertEquals("a_b_.txt", WebPolicy.safeFileName("a<b>.txt"));
        assertEquals("bashrc", WebPolicy.safeFileName(".bashrc"));
        assertEquals("_CON.txt", WebPolicy.safeFileName("CON.txt"));
        assertEquals("download", WebPolicy.safeFileName(""));
        assertEquals("download", WebPolicy.safeFileName(null));
        assertEquals("evil.exe", WebPolicy.safeFileName("evil.exe. . ."));
        assertEquals("notes.txt", WebPolicy.safeFileName("notes.txt   "));
        assertEquals("_con .txt", WebPolicy.safeFileName("con .txt"));
        assertEquals("_COM\u00b9.log", WebPolicy.safeFileName("COM\u00b9.log"));
        assertEquals("_nul", WebPolicy.safeFileName("nul..."));
        assertEquals("console.txt", WebPolicy.safeFileName("console.txt"));
        String longName = WebPolicy.safeFileName("x".repeat(300) + ".zip");
        assertTrue(longName.length() <= 120 && longName.endsWith(".zip"));
    }

    @Test void downloadsStayInTheDownloadsFolderAndNeverReachMods(@TempDir Path game) {
        Path downloads = game.resolve("craftphone/downloads"), mods = game.resolve("mods");
        assertTrue(WebPolicy.downloadTargetAllowed(downloads.resolve("a.zip"), downloads, mods));
        assertFalse(WebPolicy.downloadTargetAllowed(mods.resolve("evil.jar"), downloads, mods));
        assertFalse(WebPolicy.downloadTargetAllowed(downloads.resolve("../../mods/evil.jar"), downloads, mods));
        assertFalse(WebPolicy.downloadTargetAllowed(downloads.resolve("sub/a.zip"), downloads, mods));
        assertFalse(WebPolicy.downloadTargetAllowed(mods.resolve("a.jar"), mods, mods)); // a downloads folder inside mods is refused too
    }

    @Test void downloadsNeverOverwrite(@TempDir Path dir) throws Exception {
        assertEquals(dir.resolve("a.zip"), WebPolicy.uniqueIn(dir, "a.zip"));
        Files.writeString(dir.resolve("a.zip"), "x");
        Files.writeString(dir.resolve("a (1).zip"), "x");
        assertEquals(dir.resolve("a (2).zip"), WebPolicy.uniqueIn(dir, "a.zip"));
    }
}
