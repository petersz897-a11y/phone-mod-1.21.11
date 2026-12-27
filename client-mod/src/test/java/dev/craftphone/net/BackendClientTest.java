package dev.craftphone.net;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import dev.craftphone.os.PhoneOS;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** The real client against a small real HTTP server. */
class BackendClientTest {
    private HttpServer server;
    private BackendClient client;
    private final AtomicInteger refreshes = new AtomicInteger();
    private volatile String valid = "access-1", answer = "{\"ok\":true}";
    private volatile int status = 200;

    @BeforeEach void start(@TempDir(cleanup = org.junit.jupiter.api.io.CleanupMode.NEVER) Path dir) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        server.createContext("/", x -> {
            String path = x.getRequestURI().getPath();
            int code = status;
            String body = answer;
            if (path.endsWith("/auth/refresh")) {
                try { Thread.sleep(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                int n = refreshes.incrementAndGet();
                valid = "access-new-" + n;
                code = 200;
                body = "{\"accessToken\":\"" + valid + "\",\"refreshToken\":\"refresh-" + n + "\",\"expiresIn\":900}";
            } else if (!("Bearer " + valid).equals(x.getRequestHeaders().getFirst("Authorization"))) {
                code = 401;
                body = "{\"error\":{\"code\":\"unauthorized\",\"message\":\"expired\"}}";
            }
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(code, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        server.start();
        PhoneOS.initForTest(dir);
        PhoneOS.get().settings().backendUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = new BackendClient(PhoneOS.get(), new TokenVault(new FakeStore(), () -> "t"));
        JsonObject t = new JsonObject();
        t.addProperty("accessToken", "access-1");
        t.addProperty("refreshToken", "refresh-0");
        client.acceptTokens(t);
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void manyExpiredRequestsRenewTheSessionOnce() throws Exception {
        valid = "something else"; // the access token has run out
        List<CompletableFuture<?>> all = new ArrayList<>();
        for (int i = 0; i < 12; i++) all.add(client.get("/api/v1/friends"));
        for (CompletableFuture<?> f : all) f.get(10, TimeUnit.SECONDS);
        assertEquals(1, refreshes.get(), "a second use of the same refresh token would sign the player out");
        assertTrue(client.signedIn());
    }

    @Test void aProxyErrorPageIsATemporaryProblem() {
        status = 502;
        answer = "<html>Bad gateway</html>";
        ApiException e = (ApiException) assertThrows(ExecutionException.class, () -> client.get("/api/v1/friends").get(10, TimeUnit.SECONDS)).getCause();
        assertTrue(e.temporary());
        assertEquals("The CraftPhone server is not available right now", e.getMessage());
        status = 200;
        e = (ApiException) assertThrows(ExecutionException.class, () -> client.get("/api/v1/friends").get(10, TimeUnit.SECONDS)).getCause();
        assertEquals("There is no CraftPhone server at this address", e.getMessage());
    }
}
