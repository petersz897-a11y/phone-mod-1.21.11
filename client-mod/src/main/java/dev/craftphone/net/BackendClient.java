package dev.craftphone.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.e2ee.E2ee;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.ConnectException;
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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Talks to the CraftPhone backend: REST over HTTP(S) and one WebSocket for live events. Everything is
 * asynchronous; results are delivered on the Minecraft client thread, so apps can touch state directly.
 * The refresh token is kept only in the operating system's secret store ({@link TokenVault}); account.json holds the
 * public profile. An older account.json that still has a token is migrated once that token has been accepted by
 * the server. The password is never stored.
 */
public final class BackendClient {
    public enum State { SIGNED_OUT, CONNECTING, ONLINE, OFFLINE }

    public static final class Account {
        public String refreshToken; // legacy only: read for migration, always written as null
        public JsonObject user;
    }

    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final int BEAT_S = 20, SILENT_S = 50;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final PhoneOS os;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "CraftPhone-Net");
        t.setDaemon(true);
        return t;
    });
    private final CopyOnWriteArrayList<Consumer<JsonObject>> listeners = new CopyOnWriteArrayList<>();
    private JsonStore<Account> account;
    private TokenVault vault;
    private volatile String refreshToken; // in memory; persisted only through the vault
    private volatile String accessToken;
    private volatile State state = State.SIGNED_OUT;
    private volatile String lastError;
    private volatile WebSocket socket;
    private volatile int connection; // counts up with every connection, so that events of an older one are ignored
    private volatile long heard;     // System.nanoTime() of the last sign of life from the server
    private CompletableFuture<?> sends = CompletableFuture.completedFuture(null); // one text at a time, or the socket refuses it
    private CompletableFuture<Void> refreshing; // shared, because a refresh token works only once
    private java.util.concurrent.ScheduledFuture<?> reconnect;
    private final Outbox outbox = new Outbox(new Outbox.Link() {
        @Override public void send(Outbox.Item i, java.util.function.BiConsumer<JsonObject, Throwable> done) {
            encrypted(x -> x.send(i.conversation, i.clientId, i.text, i.replyTo)).whenComplete((r, e) -> done.accept(r, e == null ? null : unwrap(e)));
        }
        @Override public void save(String json) { keep("outbox", json); }
        @Override public void later(Runnable r) { scheduler.schedule(() -> onClient(r), 30, TimeUnit.SECONDS); }
    });
    private volatile int reconnectAttempt;
    private volatile boolean wantSocket;
    private volatile E2ee e2ee; // of the signed-in account
    private long e2eeUser;

    public BackendClient(PhoneOS os) { this(os, null); }

    BackendClient(PhoneOS os, TokenVault vault) {
        this.os = os;
        this.vault = vault;
        scheduler.scheduleWithFixedDelay(this::heartbeat, BEAT_S, BEAT_S, TimeUnit.SECONDS);
    }

    /** Texts that still have to be sent. */
    public Outbox outbox() { return outbox; }

    private TokenVault vault() {
        // One saved session per game folder and server, like account.json was.
        if (vault == null) vault = new TokenVault(SystemCredentialStore.get(),
                () -> "CraftPhone/" + base() + "/" + Integer.toHexString(os.dir().toAbsolutePath().normalize().toString().hashCode()));
        return vault;
    }

    private synchronized JsonStore<Account> account() {
        if (account == null) {
            account = os.store("account", Account.class, Account::new);
            String legacy = account.get().refreshToken;
            refreshToken = legacy != null ? legacy : vault().load(); // a legacy token stays in the file until the server accepts it
        }
        return account;
    }

    /** Whether the session will survive a restart (the token is in the OS secret store). */
    public boolean sessionSaved() { return signedIn() && vault().secure(); }
    /** Why it will not, when it will not. */
    public String sessionProblem() { return vault().problem(); }

    public State state() { return state; }
    public String lastError() { return lastError; }
    public boolean signedIn() { account(); return refreshToken != null; }
    public JsonObject me() { return account().get().user; }
    public long myId() { JsonObject u = me(); return u == null ? -1 : u.get("id").getAsLong(); }

    private String base() {
        String b = os.settings().backendUrl.trim();
        return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    // ---- lifecycle ----

    /** Called once the game has started: resumes a saved session if there is one. */
    public void start() {
        if (!signedIn() || wantSocket) return;
        state = State.CONNECTING;
        openE2ee(me()); // the saved chats and unsent texts are there before the server answers
        refresh().whenComplete((ok, err) -> {
            if (err == null) connectSocket();
            else if (unwrap(err) instanceof ApiException ae && ae.status == 401) clearAccount("Session expired. Sign in again.");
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

    public CompletableFuture<JsonElement> register(String username, String displayName, String password, String inviteCode) {
        JsonObject b = new JsonObject();
        b.addProperty("username", username);
        b.addProperty("displayName", displayName);
        b.addProperty("password", password);
        if (!inviteCode.isBlank()) b.addProperty("inviteCode", inviteCode.strip());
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

    private synchronized CompletableFuture<Void> refresh() {
        if (refreshing != null && !refreshing.isDone()) return refreshing;
        JsonObject b = new JsonObject();
        account();
        String token = refreshToken;
        if (token == null) return CompletableFuture.failedFuture(new ApiException(401, "signed_out", "Not signed in"));
        b.addProperty("refreshToken", token);
        return refreshing = send("POST", "/api/v1/auth/refresh", b, false).thenAccept(res -> {
            synchronized (this) { if (token.equals(refreshToken)) acceptTokens(res.getAsJsonObject()); } // else signed out in the meantime
        });
    }

    /** Before the access token ends, so that long calls and reconnects always have a valid one. */
    private synchronized void refreshIn(long seconds) {
        if (refreshTimer != null) refreshTimer.cancel(false);
        refreshTimer = scheduler.schedule(() -> {
            if (signedIn()) refresh().whenComplete((v, e) -> { if (e != null && unwrap(e) instanceof ApiException a && a.temporary()) refreshIn(30); });
        }, seconds, TimeUnit.SECONDS);
    }

    /** Current access token (kept fresh by a background refresh), for the call audio socket. */
    public String accessToken() { return accessToken; }

    private volatile java.util.concurrent.ScheduledFuture<?> refreshTimer;

    synchronized void acceptTokens(JsonObject res) {
        accessToken = res.get("accessToken").getAsString();
        refreshIn(Math.max(30, (res.has("expiresIn") ? res.get("expiresIn").getAsLong() : 900) - 120));
        Account a = account().get();
        refreshToken = res.get("refreshToken").getAsString();
        vault().save(refreshToken); // write + read back; if no secure store works, the session ends with the game
        a.refreshToken = null; // never in the file; a migrated legacy token is dropped only now, after the server accepted it
        if (res.has("user")) a.user = res.getAsJsonObject("user");
        account().save();
        lastError = null;
        openE2ee(a.user);
    }

    // ---- end-to-end encryption ----

    private synchronized void openE2ee(JsonObject user) {
        if (user == null || e2ee != null && e2eeUser == user.get("id").getAsLong()) return;
        if (e2ee != null) e2ee.close();
        e2eeUser = user.get("id").getAsLong();
        // With the creation time, because a new server database gives the same ids to other accounts.
        String who = e2eeUser + "-" + (user.has("createdAt") ? user.get("createdAt").getAsLong() : 0), server = Integer.toHexString(base().hashCode());
        String game = Integer.toHexString(os.dir().toAbsolutePath().normalize().toString().hashCode());
        e2ee = new E2ee(e2eeUser, os.dir().resolve("e2ee").resolve(server + "-" + who), SystemCredentialStore.get(), "CraftPhone-E2EE/" + base() + "/" + who + "/" + game,
                (method, path, body) -> {
                    try { return request(method, path, body).get(30, TimeUnit.SECONDS); }
                    catch (ExecutionException e) { throw unwrap(e) instanceof RuntimeException r ? r : e; }
                    catch (TimeoutException e) { throw new ApiException(0, "network", "The CraftPhone server did not answer"); }
                }, conv -> onClient(() -> os.calls().keysChanged(conv)));
        onClient(outbox::clear);
        kept("outbox").whenComplete((json, e) -> outbox.restore(json));
    }

    /** Saves something of this account encrypted on this computer. Without a secure store it is only kept while the game runs. */
    public void keep(String name, String json) { encrypted(x -> x.keep(name, json)).exceptionally(e -> { LOG.debug("[CraftPhone] {} was not saved: {}", name, message(e)); return null; }); }
    /** What {@link #keep} saved, or null. */
    public CompletableFuture<String> kept(String name) { return encrypted(x -> x.kept(name)).exceptionally(e -> null); }

    /** Runs something on this account's encryption; completes on the client thread. */
    public <T> CompletableFuture<T> encrypted(Function<E2ee, CompletableFuture<T>> action) {
        E2ee e = e2ee;
        return e == null ? CompletableFuture.failedFuture(new ApiException(401, "signed_out", "Not signed in")) : onClientThread(action.apply(e));
    }

    /** The encryption state of a chat as last seen; never blocks. */
    public E2ee.Info encryption(long conversation) { E2ee e = e2ee; return e == null ? E2ee.UNKNOWN : e.peek(conversation); }
    /** Something the user should be told about this device's keys, or null. */
    public String encryptionNotice() { E2ee e = e2ee; return e == null ? null : e.problem() != null ? e.problem() : e.notice(); }

    /** Fills in the readable text of encrypted messages before anything else sees them. */
    private CompletableFuture<JsonElement> reveal(JsonElement json) { E2ee e = e2ee; return e == null ? CompletableFuture.completedFuture(json) : e.reveal(json); }

    /** Signs out and removes this account's keys, messages and unsent texts from this computer. */
    public CompletableFuture<Void> eraseAndSignOut() { return encrypted(E2ee::erase).thenRun(this::logout); }

    public void logout() {
        os.calls().shutdown();
        if (accessToken != null) send("POST", "/api/v1/auth/logout", null, true);
        clearAccount(null);
    }

    private synchronized void clearAccount(String reason) {
        wantSocket = false;
        connection++;
        if (refreshTimer != null) refreshTimer.cancel(false);
        WebSocket ws = socket;
        if (ws != null) ws.abort();
        socket = null;
        accessToken = null;
        E2ee e = e2ee;
        e2ee = null;
        if (e != null) e.close();
        Account a = account().get();
        refreshToken = null;
        vault().clear();
        a.refreshToken = null;
        a.user = null;
        account().save();
        state = State.SIGNED_OUT;
        lastError = reason;
        onClient(() -> { if (!signedIn()) { outbox.clear(); os.signedOut(); } });
    }

    /** Writes account.json now (tests). */
    void flushAccount() { account().saveNow(); }

    public void updateMe(JsonObject user) {
        account().get().user = user;
        account().save();
    }

    // ---- REST ----

    public CompletableFuture<JsonElement> get(String path) { return call("GET", path, null); }
    public CompletableFuture<JsonElement> post(String path, JsonObject body) { return call("POST", path, body); }
    public CompletableFuture<JsonElement> patch(String path, JsonObject body) { return call("PATCH", path, body); }
    public CompletableFuture<JsonElement> delete(String path, JsonObject body) { return call("DELETE", path, body); }
    public CompletableFuture<JsonElement> delete(String path) { return call("DELETE", path, null); }

    /** Authenticated call, with encrypted messages in the answer made readable. Completes on the client thread. */
    private CompletableFuture<JsonElement> call(String method, String path, JsonObject body) {
        CompletableFuture<JsonElement> r = request(method, path, body);
        return onClientThread(path.startsWith("/api/v1/conversations") || path.startsWith("/api/v1/messages") ? r.thenCompose(this::reveal) : r);
    }

    /** Authenticated call; refreshes the access token once on 401. */
    private CompletableFuture<JsonElement> request(String method, String path, JsonObject body) {
        if (!signedIn()) return CompletableFuture.failedFuture(new ApiException(401, "signed_out", "Not signed in"));
        String used = accessToken;
        CompletableFuture<JsonElement> first = used == null
                ? refresh().thenCompose(v -> send(method, path, body, true))
                : send(method, path, body, true);
        return first.exceptionallyCompose(err -> {
            if (unwrap(err) instanceof ApiException ae && ae.status == 401) {
                return (used != null && !used.equals(accessToken) && accessToken != null ? CompletableFuture.<Void>completedFuture(null) : refresh()).exceptionallyCompose(re -> { // another request may have renewed it already
                    // The session itself is gone (revoked or expired): sign out cleanly instead of failing forever.
                    if (unwrap(re) instanceof ApiException rae && rae.status == 401) {
                        clearAccount("Session expired. Sign in again.");
                        return CompletableFuture.failedFuture(new ApiException(401, "session_expired", "Session expired. Sign in again."));
                    }
                    return CompletableFuture.failedFuture(re);
                }).thenCompose(v -> send(method, path, body, true));
            }
            return CompletableFuture.failedFuture(err);
        });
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
        return exchange(rb.build()).handle((res, err) -> {
            if (err != null) throw new ApiException(0, "network", Settings.onThisComputer(base())
                    ? "No CraftPhone server is running on this computer. Start it and try again." : "Cannot reach the CraftPhone server");
            String text = res.body();
            JsonElement json;
            try { json = text == null || text.isBlank() ? new JsonObject() : JsonParser.parseString(text); }
            catch (com.google.gson.JsonParseException e) { // a web page, from a proxy in front of the server or from something else entirely
                if (res.statusCode() < 400) throw new ApiException(0, "not_craftphone", "There is no CraftPhone server at this address");
                json = new JsonObject();
            }
            if (res.statusCode() >= 502 && res.statusCode() <= 504) throw new ApiException(res.statusCode(), "unavailable", "The CraftPhone server is not available right now");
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

    /** Sends it; when nothing is running at an address on this computer, starts the server there and sends it again. */
    private CompletableFuture<HttpResponse<String>> exchange(HttpRequest r) {
        return http.sendAsync(r, HttpResponse.BodyHandlers.ofString()).exceptionallyCompose(err -> {
            if (!(unwrap(err) instanceof ConnectException) || !Settings.onThisComputer(base())) return CompletableFuture.failedFuture(err);
            return LocalServer.start(base()).thenCompose(up -> up ? http.sendAsync(r, HttpResponse.BodyHandlers.ofString()) : CompletableFuture.failedFuture(err));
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

    /** Adding one twice changes nothing. */
    public void addListener(Consumer<JsonObject> l) { listeners.addIfAbsent(l); }
    public void removeListener(Consumer<JsonObject> l) { listeners.remove(l); }

    /** Sends a client event over the socket if connected (typing indicators). Dropped silently when offline by design. */
    public void sendEvent(JsonObject event) {
        WebSocket ws = socket;
        if (ws != null && state == State.ONLINE) sendText(ws, event);
    }

    private synchronized void sendText(WebSocket ws, JsonObject o) {
        sends = sends.handle((r, e) -> null).thenCompose(x -> ws.sendText(o.toString(), true));
    }

    /** A lost network says nothing: without a sign of life for a while the connection counts as gone. */
    private void heartbeat() {
        WebSocket ws = socket;
        if (ws == null) return;
        if (System.nanoTime() - heard > SILENT_S * 1_000_000_000L) { int n = connection; ws.abort(); lost(n, "Connection lost"); }
        else ws.sendPing(java.nio.ByteBuffer.allocate(0));
    }

    private synchronized void lost(int which, String why) {
        if (which != connection || !wantSocket) return; // an older connection, or signed out
        connection++;
        socket = null;
        state = State.OFFLINE;
        lastError = why;
        scheduleReconnect();
    }

    private synchronized void connectSocket() {
        if (!signedIn()) return;
        wantSocket = true;
        int mine = ++connection;
        WebSocket old = socket;
        socket = null;
        if (old != null) old.abort();
        String wsUrl = base().replaceFirst("^http", "ws") + "/ws";
        http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5)).buildAsync(URI.create(wsUrl), new Listener(mine))
                .whenComplete((ws, err) -> {
                    if (err != null) { lost(mine, "Live connection failed"); return; }
                    synchronized (this) {
                        if (mine != connection) { ws.abort(); return; }
                        heard = System.nanoTime();
                        socket = ws;
                        sends = CompletableFuture.completedFuture(null);
                    }
                    JsonObject auth = new JsonObject();
                    auth.addProperty("type", "auth");
                    auth.addProperty("token", accessToken);
                    sendText(ws, auth);
                });
    }

    private synchronized void scheduleReconnect() {
        if (!wantSocket) return;
        long delay = backoff();
        if (reconnect != null) reconnect.cancel(false);
        reconnect = scheduler.schedule(() -> {
            if (!wantSocket) return;
            refresh().whenComplete((v, e) -> {
                if (e == null) connectSocket();
                else if (unwrap(e) instanceof ApiException ae && ae.status == 401) clearAccount("Session expired. Sign in again.");
                else scheduleReconnect();
            });
        }, delay, TimeUnit.MILLISECONDS);
    }

    private final class Listener implements WebSocket.Listener {
        private final int mine;
        private final StringBuilder buf = new StringBuilder();

        Listener(int mine) { this.mine = mine; }

        @Override public CompletionStage<?> onPing(WebSocket ws, java.nio.ByteBuffer m) { heard = System.nanoTime(); ws.request(1); return null; } // answered by the JDK
        @Override public CompletionStage<?> onPong(WebSocket ws, java.nio.ByteBuffer m) { heard = System.nanoTime(); ws.request(1); return null; }

        @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            heard = System.nanoTime();
            buf.append(data);
            if (last && mine != connection) buf.setLength(0); // replaced in the meantime
            else if (last) {
                String text = buf.toString();
                buf.setLength(0);
                try {
                    JsonObject ev = JsonParser.parseString(text).getAsJsonObject();
                    String type = ev.get("type").getAsString();
                    if (type.equals("ready")) { state = State.ONLINE; reconnectAttempt = 0; lastError = null; }
                    receive(type, ev);
                } catch (Exception e) {
                    LOG.warn("[CraftPhone] Bad event from server: {}", e.toString());
                }
            }
            ws.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
            lost(mine, "Connection lost");
            return null;
        }

        @Override public void onError(WebSocket ws, Throwable error) {
            lost(mine, "Connection lost");
        }
    }

    private void receive(String type, JsonObject ev) {
        E2ee e = e2ee;
        if (type.startsWith("message.")) { reveal(ev.get("data")).whenComplete((r, x) -> {
            JsonObject m = ev.getAsJsonObject("data");
            if (type.equals("message.new") && m.getAsJsonObject("sender").get("id").getAsLong() != myId() && !m.has("unreadable")) confirm(m.get("conversationId").getAsLong(), m.get("seq").getAsLong());
            onClient(() -> dispatch(ev));
        }); return; }
        if (type.equals("ready")) { confirmMissed(); onClient(outbox::flush); }
        if (e != null && type.equals("ready")) e.start().whenComplete((r, x) -> { if (x != null) LOG.warn("[CraftPhone] End-to-end encryption is not available: {}", message(x)); });
        if (e != null && type.equals("e2ee.changed")) e.changed(ev.getAsJsonObject("data").get("conversationId").getAsLong())
                .whenComplete((r, x) -> { if (x != null) LOG.info("[CraftPhone] Encryption keys were not updated yet: {}", message(x)); }); // tried again before the next message
        onClient(() -> dispatch(ev));
    }

    /** Tells the sender that a message is on this phone. */
    private void confirm(long conversation, long seq) {
        JsonObject b = new JsonObject();
        b.addProperty("seq", seq);
        request("POST", "/api/v1/conversations/" + conversation + "/delivered", b).exceptionally(e -> { LOG.info("[CraftPhone] A receipt was not sent: {}", message(e)); return null; }); // the next one covers it
    }

    private void confirmMissed() {
        request("GET", "/api/v1/conversations", null).thenCompose(this::reveal).thenAccept(r -> {
            for (JsonElement c : r.getAsJsonArray()) {
                long seq = ServerChat.arrived(c.getAsJsonObject(), myId());
                if (seq > 0) confirm(c.getAsJsonObject().get("id").getAsLong(), seq);
            }
        }).exceptionally(e -> { LOG.info("[CraftPhone] Missed messages were not confirmed: {}", message(e)); return null; });
    }

    private void dispatch(JsonObject ev) {
        EventNotifier.handle(os, this, ev);
        os.calls().onEvent(ev);
        for (Consumer<JsonObject> l : listeners) {
            try { l.accept(ev); } catch (Exception e) { LOG.warn("[CraftPhone] Listener failed", e); }
        }
    }
}
