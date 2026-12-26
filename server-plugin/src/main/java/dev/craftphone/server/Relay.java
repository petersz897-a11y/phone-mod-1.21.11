package dev.craftphone.server;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.craftphone.net.ApiException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** The connection to the relay: signed-in requests, and one socket for live events. Only this server connects, never the relay. */
final class Relay {
    private static final Duration CONNECT = Duration.ofSeconds(5), ANSWER = Duration.ofSeconds(15);
    private final Settings settings;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT).build();
    private String refreshToken;
    private volatile String accessToken;
    private volatile Socket socket;

    Relay(Settings settings) { this.settings = settings; }

    /** Signs in with the shared secret and returns this server's account. */
    synchronized JsonObject signIn() {
        JsonObject b = new JsonObject();
        b.addProperty("username", settings.name());
        b.addProperty("password", settings.secret());
        accessToken = null;
        return accept(request("POST", "/api/v1/auth/login", b, null));
    }

    private JsonObject accept(JsonElement tokens) {
        JsonObject t = tokens.getAsJsonObject();
        refreshToken = t.get("refreshToken").getAsString();
        accessToken = t.get("accessToken").getAsString();
        return t.getAsJsonObject("user");
    }

    /** A signed-in request. Access tokens last minutes, so an expired one is replaced once. */
    JsonElement call(String method, String path, JsonObject body) {
        String token = accessToken;
        try { return request(method, path, body, token); }
        catch (ApiException e) {
            if (e.status != 401) throw e;
            renew(token);
            return request(method, path, body, accessToken);
        }
    }

    private synchronized void renew(String expired) {
        if (accessToken != null && !accessToken.equals(expired)) return; // another thread already did
        JsonObject b = new JsonObject();
        b.addProperty("refreshToken", refreshToken);
        try { accept(request("POST", "/api/v1/auth/refresh", b, null)); }
        catch (ApiException e) {
            if (e.status == 401) disconnect(); // the session is gone: connecting again signs in with the secret
            throw e;
        }
    }

    private JsonElement request(String method, String path, JsonObject body, String token) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(settings.url() + path)).timeout(ANSWER).header("Accept", "application/json").header("User-Agent", "CraftPhone server plugin");
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (body != null) b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
        else b.method(method, HttpRequest.BodyPublishers.noBody());
        HttpResponse<String> r;
        try { r = http.send(b.build(), HttpResponse.BodyHandlers.ofString()); }
        catch (IOException e) { throw new ApiException(0, "network", "The relay can't be reached"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new ApiException(0, "network", "Interrupted"); }
        JsonElement json;
        try { json = r.body().isBlank() ? JsonNull.INSTANCE : JsonParser.parseString(r.body()); }
        catch (JsonParseException e) { throw new ApiException(r.statusCode() < 400 ? 502 : r.statusCode(), "not_a_relay", "The address answered, but not with a CraftPhone relay"); }
        if (r.statusCode() < 400) return json;
        JsonObject error = json.isJsonObject() && json.getAsJsonObject().has("error") ? json.getAsJsonObject().getAsJsonObject("error") : null;
        if (error == null) throw new ApiException(r.statusCode(), "http_" + r.statusCode(), "The relay answered with error " + r.statusCode());
        throw new ApiException(r.statusCode(), error.get("code").getAsString(), error.get("message").getAsString());
    }

    // ---- live events ----

    /** Opens the socket and returns once the relay accepted it. {@code closed} runs once when it ends later. */
    void listen(Consumer<JsonObject> events, Runnable closed) throws Exception {
        Socket s = new Socket(events, closed);
        s.ws = http.newWebSocketBuilder().connectTimeout(CONNECT).buildAsync(URI.create(settings.url().replaceFirst("^http", "ws") + "/ws"), s).get(10, TimeUnit.SECONDS);
        JsonObject auth = new JsonObject();
        auth.addProperty("type", "auth");
        auth.addProperty("token", accessToken);
        s.ws.sendText(auth.toString(), true);
        try { s.ready.get(10, TimeUnit.SECONDS); }
        catch (Exception e) { s.ws.abort(); throw e; }
        socket = s;
    }

    /** Keeps the connection open, and ends it when the relay has been silent for too long: a dead line gives no other sign. */
    void ping() {
        Socket s = socket;
        if (s == null) return;
        if (System.nanoTime() - s.heard > TimeUnit.SECONDS.toNanos(90)) disconnect();
        else s.ws.sendText("{\"type\":\"ping\"}", true);
    }

    void disconnect() {
        Socket s = socket;
        socket = null;
        if (s != null) { s.ws.abort(); s.end(); }
    }

    private static final class Socket implements WebSocket.Listener {
        private final Consumer<JsonObject> events;
        private final Runnable closed;
        private final CompletableFuture<Void> ready = new CompletableFuture<>();
        private final StringBuilder text = new StringBuilder();
        private boolean ended;
        private volatile long heard = System.nanoTime();
        private WebSocket ws;

        private Socket(Consumer<JsonObject> events, Runnable closed) { this.events = events; this.closed = closed; }

        @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
            heard = System.nanoTime();
            text.append(data);
            if (last) {
                String whole = text.toString();
                text.setLength(0);
                try {
                    JsonObject e = JsonParser.parseString(whole).getAsJsonObject();
                    if (e.get("type").getAsString().equals("ready")) ready.complete(null);
                    else events.accept(e);
                } catch (JsonParseException | IllegalStateException | NullPointerException ignored) { } // not an event; everything important is fetched as well
            }
            w.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket w, int status, String reason) { end(); return null; }
        @Override public void onError(WebSocket w, Throwable error) { end(); }

        private synchronized void end() {
            if (ended) return;
            ended = true;
            if (!ready.completeExceptionally(new ApiException(0, "network", "The relay closed the connection"))) closed.run();
        }
    }
}
