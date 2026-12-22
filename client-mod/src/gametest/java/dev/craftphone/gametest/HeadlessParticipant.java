package dev.craftphone.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.video.CameraMode;
import dev.craftphone.video.VideoCall;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/**
 * A third call participant without a Minecraft client: a real CraftPhone account talking to the backend over the
 * same HTTP and WebSocket API, running the mod's own {@link VideoCall} (real WebRTC) with the synthetic pattern.
 */
final class HeadlessParticipant implements AutoCloseable {
    private final HttpClient http = HttpClient.newHttpClient();
    private final String base;
    final long id;
    private final String token;
    private WebSocket ws;
    private volatile VideoCall video;
    private volatile long callId = -1;
    volatile JsonObject lastCall;

    HeadlessParticipant(String base, String username, String display) throws Exception {
        this.base = base.replaceAll("/+$", "");
        JsonObject b = new JsonObject();
        b.addProperty("username", username);
        b.addProperty("displayName", display);
        b.addProperty("password", "headless-participant-pw");
        JsonObject r = call("POST", "/api/v1/auth/register", b).getAsJsonObject();
        token = r.get("accessToken").getAsString();
        id = r.getAsJsonObject("user").get("id").getAsLong();
        StringBuilder buf = new StringBuilder();
        ws = http.newWebSocketBuilder().buildAsync(URI.create(this.base.replaceFirst("^http", "ws") + "/ws"), new WebSocket.Listener() {
            @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                buf.append(data);
                if (last) { onEvent(JsonParser.parseString(buf.toString()).getAsJsonObject()); buf.setLength(0); }
                w.request(1);
                return null;
            }
        }).get(5, TimeUnit.SECONDS);
        ws.sendText("{\"type\":\"auth\",\"token\":\"" + token + "\"}", true).get();
    }

    JsonElement call(String method, String path, JsonObject body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body.toString()));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() >= 400) throw new IllegalStateException(method + " " + path + " -> " + r.statusCode() + " " + r.body());
        return r.body().isBlank() ? new JsonObject() : JsonParser.parseString(r.body());
    }

    private synchronized void onEvent(JsonObject ev) {
        String type = ev.get("type").getAsString();
        JsonObject d = ev.has("data") && ev.get("data").isJsonObject() ? ev.getAsJsonObject("data") : null;
        if (d == null) return;
        if ((type.equals("call.updated") || type.equals("call.incoming")) && d.get("id").getAsLong() == callId) { lastCall = d; sync(); }
        if (type.equals("call.incoming")) lastCall = d;
        if (type.equals("rtc.signal") && video != null && d.get("callId").getAsLong() == callId)
            video.onSignal(d.get("from").getAsLong(), d.get("kind").getAsString(), d.getAsJsonObject("payload"));
    }

    /** Joins the call with video (synthetic pattern at {@code mode}). */
    synchronized void joinVideo(long callId, CameraMode mode) throws Exception {
        this.callId = callId;
        JsonObject ice = call("GET", "/api/v1/calls/ice", null).getAsJsonObject();
        video = new VideoCall(new VideoCall.Config(callId, id, ice, null, mode, "HD@30", true, "auto", () -> 0), (to, kind, payload) -> {
            JsonObject b = new JsonObject();
            b.addProperty("to", to);
            b.addProperty("kind", kind);
            b.add("payload", payload);
            try { call("POST", "/api/v1/calls/" + callId + "/signal", b); } catch (Exception e) { /* the other side left */ }
        });
        lastCall = call("POST", "/api/v1/calls/" + callId + "/join", null).getAsJsonObject();
        sync();
    }

    private void sync() {
        if (video == null || lastCall == null) return;
        Set<Long> others = new LinkedHashSet<>();
        for (JsonElement p : lastCall.getAsJsonArray("participants")) {
            long uid = p.getAsJsonObject().getAsJsonObject("user").get("id").getAsLong();
            if (uid != id) others.add(uid);
        }
        video.syncParticipants(others);
    }

    VideoCall video() { return video; }

    synchronized void leave() throws Exception {
        if (callId >= 0) try { call("POST", "/api/v1/calls/" + callId + "/leave", null); } catch (Exception ignored) { }
        if (video != null) video.close();
        video = null;
        callId = -1;
    }

    @Override public void close() throws Exception {
        leave();
        if (ws != null) ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
    }
}
