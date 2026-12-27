package dev.craftphone.net;

import com.sun.net.httpserver.HttpServer;
import dev.craftphone.os.PhoneOS;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

/** "The account server doesn't work": nothing had started it. The phone now does, and repeats what it was asked. */
class LocalServerTest {
    @TempDir(cleanup = CleanupMode.NEVER) Path dir; // the stand-in server's log is still open for a moment
    private final String before = System.getProperty("craftphone.serverDir");

    /** Stands in for the server's jar: refuses every sign-in, in the server's own words, then ends. */
    public static final class FakeServer {
        public static void main(String[] args) throws Exception {
            int port = 0;
            for (String a : args) if (a.startsWith("--server.port=")) port = Integer.parseInt(a.substring(14));
            HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
            s.createContext("/", x -> {
                byte[] b = "{\"error\":{\"code\":\"bad_login\",\"message\":\"Wrong username or password\"}}".getBytes();
                x.sendResponseHeaders(401, b.length);
                x.getResponseBody().write(b);
                x.close();
                s.stop(0);
            });
            s.start();
        }
    }

    @AfterEach void restore() { if (before == null) System.clearProperty("craftphone.serverDir"); else System.setProperty("craftphone.serverDir", before); }

    private Throwable signIn(Path serverDir) throws Exception {
        System.setProperty("craftphone.serverDir", serverDir.toString());
        int port;
        try (ServerSocket free = new ServerSocket(0)) { port = free.getLocalPort(); }
        PhoneOS.initForTest(dir);
        PhoneOS.get().settings().backendUrl = "http://localhost:" + port;
        return assertThrows(CompletionException.class, () -> PhoneOS.get().backend().login("someone", "not a real password").orTimeout(40, TimeUnit.SECONDS).join()).getCause();
    }

    @Test
    void aServerThatIsNotRunningIsStartedAndAsked() throws Exception {
        Path folder = Files.createDirectories(dir.resolve("server"));
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        m.getMainAttributes().put(Attributes.Name.MAIN_CLASS, FakeServer.class.getName());
        String name = FakeServer.class.getName().replace('.', '/') + ".class";
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(folder.resolve("craftphone-backend.jar")), m); InputStream in = getClass().getResourceAsStream("/" + name)) {
            jar.putNextEntry(new JarEntry(name));
            in.transferTo(jar);
        }
        assertEquals("Wrong username or password", signIn(folder).getMessage());
    }

    @Test
    void withoutOneThePhoneSaysSo() throws Exception {
        assertTrue(signIn(dir.resolve("nothing")).getMessage().startsWith("No CraftPhone server is running on this computer"));
    }
}
