package dev.craftphone.browser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
class WinSecurityTest {
    @TempDir Path dir;

    private static String run(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), out);
        return out;
    }

    /** The access list including the integrity label, without the path in front (independent of the Windows language). */
    private static String acl(Path f) throws Exception { return run("icacls", f.toString()).replace(f.toString(), ""); }

    @Test void labellingReachesOwnFilesButNeverFollowsAPlantedJunction() throws Exception {
        Path downloads = Files.createDirectories(dir.resolve("downloads")), victim = Files.createDirectories(dir.resolve("victim/sub")); // a subfolder: that is what icacls /T unlocked
        Path own = Files.writeString(downloads.resolve("own.txt"), "x"), secret = Files.writeString(victim.resolve("secret.txt"), "x");
        Path link = downloads.resolve("link");
        run("cmd", "/c", "mklink", "/J", link.toString(), victim.getParent().toString());
        try {
            String ownBefore = acl(own), secretBefore = acl(secret), victimBefore = acl(victim);
            WinSecurity.labelLow(downloads);
            assertNotEquals(ownBefore, acl(own), "files in the folder itself get the label");
            assertEquals(secretBefore, acl(secret), "a file behind the junction must keep its protection");
            assertEquals(victimBefore, acl(victim));
        } finally { run("cmd", "/c", "rmdir", link.toString()); }
    }
}
