package dev.craftphone.store;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Hands the installed games to the phone's browser, on this computer only. They come with rules that the browser enforces: a game
 * can't load or send anything, open windows, or save files. The address is the same every time if possible, as best scores belong to it.
 */
public final class GameServer {
    private GameServer() {}

    private static final Map<String, String> RULES = Map.of(
            "Content-Security-Policy", "sandbox allow-scripts allow-same-origin; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; frame-ancestors 'none'",
            "X-Content-Type-Options", "nosniff", "Referrer-Policy", "no-referrer", "Cache-Control", "no-store", "Content-Type", "text/html; charset=utf-8");

    private static CompletableFuture<Integer> port;

    /** A game's address; null until the server runs. */
    public static String address(String id) {
        int before = GameStore.data().port;
        if (port == null) port = CompletableFuture.supplyAsync(() -> start(before)); // from a background thread, so that it ends with the game
        if (!port.isDone()) return null;
        if (port.isCompletedExceptionally()) { port = null; return null; }
        if (port.join() != before) { GameStore.data().port = port.join(); GameStore.save(); }
        return "http://127.0.0.1:" + port.join() + "/" + id;
    }

    static int start(int wanted) {
        try {
            HttpServer s;
            try { s = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), wanted), 0); }
            catch (IOException | IllegalArgumentException taken) { s = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0); }
            int port = s.getAddress().getPort();
            s.createContext("/", x -> answer(x, port));
            s.start();
            return port;
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private static void answer(HttpExchange x, int port) throws IOException {
        try (x) {
            String id = x.getRequestURI().getPath().substring(1);
            // The name is checked too: a website could let its own name point to this computer.
            boolean ours = ("127.0.0.1:" + port).equals(x.getRequestHeaders().getFirst("Host")) && x.getRequestMethod().equals("GET");
            if (!ours || !GameStore.validId(id) || !Files.isRegularFile(GameStore.file(id))) { x.sendResponseHeaders(404, -1); return; }
            byte[] page = Files.readAllBytes(GameStore.file(id));
            RULES.forEach(x.getResponseHeaders()::set);
            x.sendResponseHeaders(200, page.length);
            x.getResponseBody().write(page);
        }
    }
}
