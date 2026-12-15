package dev.craftphone.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Talks to the CraftPhone backend: REST over HTTP(S) and one WebSocket for live events. Everything is
 * asynchronous; results are delivered on the Minecraft client thread, so apps can touch state directly.
 * Only the refresh token and public profile are stored on disk; the password is never stored.
 */
public final class BackendClient {
    public enum State { SIGNED_OUT, CONNECTING, ONLINE, OFFLINE }

    /** Error returned by the server or by the network, in the shape of the API's error envelope. */
    public static final class ApiException extends RuntimeException {
        public final int status;
        public final String code;
        public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    }

    public static final class Account {
        public String refreshToken;
        public JsonObject user;
    }

    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final PhoneOS os;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "CraftPhone-Net");
        t.setDaemon(true);
        return t;
    });
    private final List<Consumer<JsonObject>> listeners = new CopyOnWriteArrayList<>();
    private JsonStore<Account> account;
    private volatile String accessToken;
    private volatile State state = State.SIGNED_OUT;
    private volatile String lastError;
    private volatile WebSocket socket;
    private volatile int reconnectAttempt;
    private volatile boolean wantSocket;

    public BackendClient(PhoneOS os) { this.os = os; }

    private JsonStore<Account> account() {
        if (account == null) account = os.store("account", Account.class, Account::new);
        return account;
    }

    public State state() { return state; }
    public String lastError() { return lastError; }
    public boolean signedIn() { return account().get().refreshToken != null; }
    public JsonObject me() { return account().get().user; }
    public long myId() { JsonObject u = me(); return u == null ? -1 : u.get("id").getAsLong(); }

    private String base() {
        String b = os.settings().backendUrl.trim();
        return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    // ---- lifecycle ----

    /** Called once the game has started: resumes a saved session if there is one. */
    public void start() {
        if (!signedIn()) return;
        state = State.CONNECTING;
        refresh().whenComplete((ok, err) -> {
            if (err == null) connectSocket();
            else if (err.getCause() instanceof ApiException ae && ae.status == 401) clearAccount("Session expired. Sign in again.");
            else { state = State.OFFLINE; lastError = message(err); scheduleRetryStart(); }
        });
    }

    private void scheduleRetryStart() {
        long delay = backoff();
        scheduler.schedule(this::start, delay, TimeUnit.MILLISECONDS);
    }

    private long backoff() {
        int a = Math.min(reconnectAttempt++, 6);
        long base = 1000L << a; // 1s .. 64s
        return base + (long) (Math.random() * 1000);
    }

    public CompletableFuture<JsonElement> register(String username, String displayName, String password) {
        JsonObject b = new JsonObject();
        b.addProperty("username", username);
        b.addProperty("displayName", displayName);
        b.addProperty("password", password);
        return authCall("/api/v1/auth/register", b);
    }

    public CompletableFuture<JsonElement> login(String username, String password) {
        JsonObject b = new JsonObject();
        b.addProperty("username", username);
        b.addProperty("password", password);
        return authCall("/api/v1/auth/login", b);
    }

    private CompletableFuture<JsonElement> authCall(String path, JsonObject body) {
        state = State.CONNECTING;
        CompletableFuture<JsonElement> f = send("POST", path, body, false).thenApply(res -> {
            acceptTokens(res.getAsJsonObject());
            connectSocket();
            return res;
        }).whenComplete((r, e) -> { if (e != null) { state = State.SIGNED_OUT; lastError = message(e); } });
        return onClientThread(f);
    }

    private CompletableFuture<Void> refresh() {
        JsonObject b = new JsonObject();
        b.addProperty("refreshToken", account().get().refreshToken);
        return send("POST", "/api/v1/auth/refresh", b, false).thenAccept(res -> acceptTokens(res.getAsJsonObject()));
    }

    /** Current access token (kept fresh by a background refresh), for the call audio socket. */
    public String accessToken() { return accessToken; }

    private volatile java.util.concurrent.ScheduledFuture<?> refreshTimer;

    private synchronized void acceptTokens(JsonObject res) {
        accessToken = res.get("accessToken").getAsString();
        // Refresh two minutes before expiry so long calls and socket reconnects always have a valid token.
        long expires = res.has("expiresIn") ? res.get("expiresIn").getAsLong() : 900;
        if (refreshTimer != null) refreshTimer.cancel(false);
        refreshTimer = scheduler.schedule(() -> { if (signedIn()) refresh(); }, Math.max(30, expires - 120), TimeUnit.SECONDS);
        Account a = account().get();
        a.refreshToken = res.get("refreshToken").getAsString();
        if (res.has("user")) a.user = res.getAsJsonObject("user");
        account().save();
        lastError = null;
    }

    public void logout() {
        os.calls().shutdown();
        if (accessToken != null) send("POST", "/api/v1/auth/logout", null, true);
        clearAccount(null);
    }

    private void clearAccount(String reason) {
        wantSocket = false;
        WebSocket ws = socket;
        if (ws != null) ws.abort();
        socket = null;
        accessToken = null;
        Account a = account().get();
        a.refreshToken = null;
        a.user = null;
        account().save();
        state = State.SIGNED_OUT;
        lastError = reason;
    }

    public void updateMe(JsonObject user) {
        account().get().user = user;
        account().save();
    }

    // ---- REST ----

    public CompletableFuture<JsonElement> get(String path) { return call("GET", path, null); }
    public CompletableFuture<JsonElement> post(String path, JsonObject body) { return call("POST", path, body); }
    public CompletableFuture<JsonElement> patch(String path, JsonObject body) { return call("PATCH", path, body); }
    public CompletableFuture<JsonElement> delete(String path) { return call("DELETE", path, null); }

    /** Authenticated call; refreshes the access token once on 401. Completes on the client thread. */
    private CompletableFuture<JsonElement> call(String method, String path, JsonObject body) {
        if (!signedIn()) return CompletableFuture.failedFuture(new ApiException(401, "signed_out", "Not signed in"));
        CompletableFuture<JsonElement> first = accessToken == null
                ? refresh().thenCompose(v -> send(method, path, body, true))
                : send(method, path, body, true);
        CompletableFuture<JsonElement> result = first.exceptionallyCompose(err -> {
            if (unwrap(err) instanceof ApiException ae && ae.status == 401) {
                return refresh().thenCompose(v -> send(method, path, body, true));
            }
            return CompletableFuture.failedFuture(err);
        });
        return onClientThread(result);
    }

    private CompletableFuture<JsonElement> send(String method, String path, JsonObject body, boolean auth) {
        HttpRequest.Builder rb;
        try {
            rb = HttpRequest.newBuilder(URI.create(base() + path)).timeout(TIMEOUT).header("Accept", "application/json");
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(new ApiException(0, "bad_url", "Backend address is not a valid URL"));
        }
        if (auth && accessToken != null) rb.header("Authorization", "Bearer " + accessToken);
        if (body != null) rb.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
        else rb.method(method, HttpRequest.BodyPublishers.noBody());
        return http.sendAsync(rb.build(), HttpResponse.BodyHandlers.ofString()).handle((res, err) -> {
            if (err != null) throw new ApiException(0, "network", "Cannot reach the CraftPhone server");
            String text = res.body();
            JsonElement json = text == null || text.isBlank() ? new JsonObject() : JsonParser.parseString(text);
            if (res.statusCode() >= 400) {
                String code = "http_" + res.statusCode(), msg = "Request failed (" + res.statusCode() + ")";
                if (json.isJsonObject() && json.getAsJsonObject().has("error")) {
                    JsonObject e = json.getAsJsonObject().getAsJsonObject("error");
                    code = e.get("code").getAsString();
                    msg = e.get("message").getAsString();
                }
                throw new ApiException(res.statusCode(), code, msg);
            }
            if (state != State.ONLINE && auth && socket != null) state = State.ONLINE;
            return json;
        });
    }

    /** Completes on the Minecraft client thread, for both success and failure. */
    private <T> CompletableFuture<T> onClientThread(CompletableFuture<T> f) {
        CompletableFuture<T> out = new CompletableFuture<>();
        f.whenComplete((r, e) -> onClient(() -> {
            if (e != null) out.completeExceptionally(unwrap(e));
            else out.complete(r);
        }));
        return out;
    }

    private void onClient(Runnable r) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null) mc.execute(r); else r.run();
    }

    public static Throwable unwrap(Throwable t) {
        while ((t instanceof java.util.concurrent.CompletionException || t instanceof java.util.concurrent.ExecutionException) && t.getCause() != null) t = t.getCause();
        return t;
    }

    public static String message(Throwable t) { Throwable u = unwrap(t); return u.getMessage() == null ? u.toString() : u.getMessage(); }

    // ---- live events ----

    public void addListener(Consumer<JsonObject> l) { listeners.add(l); }
    public void removeListener(Consumer<JsonObject> l) { listeners.remove(l); }

    /** Sends a client event over the socket if connected (typing indicators). Dropped silently when offline by design. */
    public void sendEvent(JsonObject event) {
        WebSocket ws = socket;
        if (ws != null && state == State.ONLINE) ws.sendText(event.toString(), true);
    }

    private void connectSocket() {
        wantSocket = true;
        String wsUrl = base().replaceFirst("^http", "ws") + "/ws";
        http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5)).buildAsync(URI.create(wsUrl), new Listener())
                .whenComplete((ws, err) -> {
                    if (err != null) { state = State.OFFLINE; lastError = "Live connection failed"; scheduleReconnect(); return; }
                    socket = ws;
                    JsonObject auth = new JsonObject();
                    auth.addProperty("type", "auth");
                    auth.addProperty("token", accessToken);
                    ws.sendText(auth.toString(), true);
                });
    }

    private void scheduleReconnect() {
        if (!wantSocket) return;
        long delay = backoff();
        scheduler.schedule(() -> {
            if (!wantSocket) return;
            refresh().whenComplete((v, e) -> {
                if (e == null) connectSocket();
                else if (unwrap(e) instanceof ApiException ae && ae.status == 401) clearAccount("Session expired. Sign in again.");
                else scheduleReconnect();
            });
        }, delay, TimeUnit.MILLISECONDS);
    }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder buf = new StringBuilder();

        @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            buf.append(data);
            if (last) {
                String text = buf.toString();
                buf.setLength(0);
                try {
                    JsonObject ev = JsonParser.parseString(text).getAsJsonObject();
                    String type = ev.get("type").getAsString();
                    if (type.equals("ready")) { state = State.ONLINE; reconnectAttempt = 0; lastError = null; }
                    onClient(() -> dispatch(ev));
                } catch (Exception e) {
                    LOG.warn("[CraftPhone] Bad event from server: {}", e.toString());
                }
            }
            ws.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
            socket = null;
            if (wantSocket) { state = State.OFFLINE; scheduleReconnect(); }
            return null;
        }

        @Override public void onError(WebSocket ws, Throwable error) {
            socket = null;
            if (wantSocket) { state = State.OFFLINE; lastError = "Connection lost"; scheduleReconnect(); }
        }
    }

    private void dispatch(JsonObject ev) {
        EventNotifier.handle(os, this, ev);
        os.calls().onEvent(ev);
        for (Consumer<JsonObject> l : listeners) {
            try { l.accept(ev); } catch (Exception e) { LOG.warn("[CraftPhone] Listener failed", e); }
        }
    }
}
