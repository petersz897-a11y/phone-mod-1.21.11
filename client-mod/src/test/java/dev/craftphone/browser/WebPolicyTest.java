package dev.craftphone.browser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class WebPolicyTest {
    @Test void phonePageIsMobileWidthWithTheRectsAspect() {
        assertArrayEquals(new int[]{360, 720}, WebPolicy.viewSize(150, 300, false, 3));
        assertArrayEquals(new int[]{360, 720}, WebPolicy.viewSize(150, 300, false, 1)); // independent of GUI scale
    }

    @Test void fullScreenUsesWindowPixelsButFitsTheSharedFrame() {
        assertArrayEquals(new int[]{1200, 600}, WebPolicy.viewSize(600, 300, true, 2));
        int[] big = WebPolicy.viewSize(1500, 1000, true, 2); // 3000x2000 wanted
        assertTrue(big[0] <= WebPolicy.MAX_W && big[1] <= WebPolicy.MAX_H);
        assertEquals(1.5, big[0] / (double) big[1], 0.01);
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

    @Test void googleSignInIsSentToTheSystemBrowser() {
        assertTrue(WebPolicy.refusesEmbedded("https://accounts.google.com/v3/signin"));
        assertFalse(WebPolicy.refusesEmbedded("https://www.google.com/search?q=x"));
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
