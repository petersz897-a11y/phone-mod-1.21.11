package dev.craftphone.net;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The CraftPhone server on this computer, for a phone whose account server is localhost: started when the phone needs it
 * and nothing answers there. It is the jar in the folder "phoneOS-server" of the user's home, only this computer can
 * reach it, and it closes itself when the game has gone.
 */
public final class LocalServer {
    private LocalServer() {}

    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final int SERVER_JAVA = 21, START_SECONDS = 60;
    private static CompletableFuture<Boolean> start;

    private static Path folder() {
        String set = System.getProperty("craftphone.serverDir"); // tests must not start the player's own server
        return set != null ? Path.of(set) : Path.of(System.getProperty("user.home"), "phoneOS-server");
    }

    private static Path jar() { return folder().resolve("craftphone-backend.jar"); }

    public static boolean installed() { return Files.isRegularFile(jar()); }
    public static synchronized boolean starting() { return start != null && !start.isDone(); }

    /** Completes with whether a server answers at this address now. Never blocks. */
    static synchronized CompletableFuture<Boolean> start(String address) {
        if (starting()) return start;
        if (!installed() || URI.create(address).getPort() < 0) return CompletableFuture.completedFuture(false);
        int port = URI.create(address).getPort();
        return start = CompletableFuture.supplyAsync(() -> run(port), task -> {
            Thread t = new Thread(task, "CraftPhone-Server");
            t.setDaemon(true);
            t.start();
        });
    }

    private static boolean run(int port) {
        List<String> javas = new ArrayList<>(List.of("java"));
        if (Runtime.version().feature() >= SERVER_JAVA) javas.add(0, Path.of(System.getProperty("java.home"), "bin", "java").toString()); // the game's own
        for (String java : javas) {
            LOG.info("[CraftPhone] Starting the server on this computer, port {}", port);
            try {
                Process p = new ProcessBuilder(java, "-Xmx512m", "-jar", jar().toString(), "--server.address=127.0.0.1", "--server.port=" + port, "--craftphone.stop-with-parent")
                        .directory(folder().toFile()).redirectErrorStream(true).redirectOutput(folder().resolve("server.log").toFile()).start();
                if (answers(p, port)) return true;
            } catch (IOException e) {
                LOG.warn("[CraftPhone] The server did not start with {}: {}", java, e.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        LOG.warn("[CraftPhone] The server on this computer did not start; see {}", folder().resolve("server.log"));
        return false;
    }

    private static boolean answers(Process p, int port) throws InterruptedException {
        for (long end = System.nanoTime() + START_SECONDS * 1_000_000_000L; System.nanoTime() < end; Thread.sleep(200)) {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 500);
                return true; // ours, or that of another game that was faster
            } catch (IOException notYet) {
                if (!p.isAlive()) return false;
            }
        }
        p.destroy();
        return false;
    }
}
