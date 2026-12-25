package dev.craftphone.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.e2ee.CallCrypto;
import dev.craftphone.e2ee.E2ee;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.voice.AudioEngine;
import dev.craftphone.voice.MessageParts;
import dev.craftphone.voice.CallManager;
import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * A real call between the Minecraft client and a scripted friend through the real backend: ring, answer with the
 * keyboard, Opus audio in both directions (decoded and measured), mute, hang up. A generated tone replaces the
 * microphone and call volume is 0, so nothing is recorded or audible.
 */
final class LiveCallCheck {
    private final ClientGameTestContext ctx;
    private final String base, friendToken;
    private final long conv, myId;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private final HttpClient http = HttpClient.newHttpClient();
    private final E2ee friendKeys;

    LiveCallCheck(ClientGameTestContext ctx, String base, BiConsumer<Boolean, String> check, Consumer<String> log, String friendToken, long conv, long myId, E2ee friendKeys) {
        this.friendKeys = friendKeys;
        this.ctx = ctx; this.base = base; this.check = check; this.log = log; this.friendToken = friendToken; this.conv = conv; this.myId = myId;
    }

    private JsonObject post(String path, String body) throws Exception {
        HttpRequest r = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + friendToken).POST(body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build();
        String s = http.send(r, HttpResponse.BodyHandlers.ofString()).body();
        return s.isBlank() ? new JsonObject() : JsonParser.parseString(s).getAsJsonObject();
    }

    private boolean waitFor(BooleanSupplier onClient, int maxTicks) {
        for (int i = 0; i < maxTicks; i++) {
            if (ctx.computeOnClient(c -> onClient.getAsBoolean())) return true;
            ctx.waitTick();
        }
        return false;
    }

    static short[] tone(int frame, double hz) {
        short[] pcm = new short[AudioEngine.FRAME];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (9000 * Math.sin(2 * Math.PI * hz * (frame * pcm.length + i) / 48000.0));
        return pcm;
    }

    void run() {
        try { runChecked(); } catch (RuntimeException | Error e) { throw e; } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** Made-up server events: nothing but the user's own click may switch the microphone on, and only towards the chat they saw. */
    private void hostileServer() {
        String me = "{\"user\":{\"id\":" + myId + ",\"displayName\":\"me\"}}", call = "\"id\":999999,\"video\":false,\"status\":\"active\",\"startedBy\":{\"id\":0,\"displayName\":\"x\"}";
        ctx.runOnClient(c -> {
            var calls = PhoneOS.get().calls();
            calls.onEvent(JsonParser.parseString("{\"type\":\"call.incoming\",\"data\":{" + call.replace("\"id\":0,\"displayName\":\"x\"", "\"id\":" + myId + ",\"displayName\":\"Friend\"") + ",\"conversationId\":" + conv + ",\"participants\":[]}}").getAsJsonObject());
            check.accept(!calls.active(), "a call in the name of a friend but from the user's own account doesn't ring");
            calls.onEvent(JsonParser.parseString("{\"type\":\"call.incoming\",\"data\":{" + call + ",\"conversationId\":" + conv + ",\"participants\":[]}}").getAsJsonObject());
            check.accept(calls.state() == CallManager.State.INCOMING, "made-up incoming call rings");
            calls.onEvent(JsonParser.parseString("{\"type\":\"call.updated\",\"data\":{" + call + ",\"conversationId\":" + conv + ",\"participants\":[" + me + "]}}").getAsJsonObject());
            check.accept(!calls.active() && calls.engine() == null, "the server can't answer a call for the user");
            calls.onEvent(JsonParser.parseString("{\"type\":\"call.incoming\",\"data\":{" + call + ",\"conversationId\":" + conv + ",\"participants\":[]}}").getAsJsonObject());
            calls.onEvent(JsonParser.parseString("{\"type\":\"call.updated\",\"data\":{" + call.replace("\"video\":false", "\"video\":true") + ",\"conversationId\":" + conv + ",\"participants\":[]}}").getAsJsonObject());
            check.accept(calls.active() && !calls.video(), "the server can't turn a voice call into a video call");
            calls.onEvent(JsonParser.parseString("{\"type\":\"call.updated\",\"data\":{" + call + ",\"conversationId\":" + (conv + 1000) + ",\"participants\":[]}}").getAsJsonObject());
            check.accept(!calls.active() && calls.engine() == null, "the server can't move a call to another chat");
        });
    }

    private void runChecked() throws Exception {
        int[] phoneFrame = {0};
        ctx.runOnClient(c -> {
            var s = PhoneOS.get().settings();
            s.callVolume = 0; s.doNotDisturb = true; s.noiseGate = false; s.noiseSuppression = false; // a steady tone is noise to it
            PhoneOS.get().calls().setTestSource(pcm -> { System.arraycopy(tone(phoneFrame[0]++, 440), 0, pcm, 0, pcm.length); return true; });
        });

        hostileServer();
        long callId = post("/api/v1/calls", "{\"conversationId\":" + conv + "}").get("id").getAsLong();
        check.accept(waitFor(() -> PhoneOS.get().calls().state() == CallManager.State.INCOMING, 100), "incoming call reached the phone live");
        ctx.waitTicks(10);
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().caller()).startsWith("Caller "), "the ringing screen says: " + ctx.computeOnClient(c -> PhoneOS.get().calls().caller()));
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().lastError() == null), "an earlier call's error is gone when a new call rings");
        ctx.takeScreenshot("craftphone-13-incoming-call");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER); // answer with the keyboard on the call screen
        check.accept(waitFor(() -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL && PhoneOS.get().calls().audioConnected(), 200),
                "answered: call active and the phone's audio socket is connected");
        DuckingCheck ducking = new DuckingCheck(ctx, check, log);
        ducking.duringCall();

        check.accept(waitFor(() -> PhoneOS.get().calls().endToEnd(), 200), "the phone's call audio is end-to-end encrypted: " + ctx.computeOnClient(c -> PhoneOS.get().calls().protection()));
        CallCrypto crypto = new CallCrypto();
        crypto.update(friendKeys.callKeys(conv, callId).get(20, TimeUnit.SECONDS));

        // Friend joins the audio relay.
        BlockingQueue<ByteBuffer> heard = new LinkedBlockingQueue<>();
        BlockingQueue<String> text = new LinkedBlockingQueue<>();
        WebSocket ws = http.newWebSocketBuilder().buildAsync(URI.create(base.replaceFirst("^http", "ws") + "/voice"), new WebSocket.Listener() {
            private final MessageParts parts = new MessageParts();
            @Override public CompletionStage<?> onBinary(WebSocket w, ByteBuffer part, boolean last) {
                ByteBuffer d = parts.add(part, last);
                if (d != null) { ByteBuffer c = ByteBuffer.allocate(d.remaining()); c.put(d).flip(); heard.add(c); }
                w.request(1); return null;
            }
            @Override public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean last) { text.add(d.toString()); w.request(1); return null; }
        }).get(5, TimeUnit.SECONDS);
        ws.sendText("{\"type\":\"auth\",\"token\":\"" + friendToken + "\",\"callId\":" + callId + "}", true).get();
        check.accept(String.valueOf(text.poll(5, TimeUnit.SECONDS)).contains("ready"), "friend connected to the call's audio relay");

        // Friend -> phone: 1 s of a 660 Hz tone, sent in real time.
        OpusEncoder enc = new OpusEncoder(48000, 1, OpusApplication.OPUS_APPLICATION_VOIP);
        enc.setBitrate(24000);
        byte[] pkt = new byte[1275];
        long before = ctx.computeOnClient(c -> PhoneOS.get().calls().engine().packetsReceived());
        for (int f = 0; f < 50; f++) {
            int len = enc.encode(tone(f, 660), 0, AudioEngine.FRAME, pkt, 0, pkt.length);
            byte[] sealed = crypto.seal(f, java.util.Arrays.copyOf(pkt, len));
            ByteBuffer b = ByteBuffer.allocate(2 + sealed.length);
            b.putShort((short) f).put(sealed).flip();
            ws.sendBinary(b, true).get();
            Thread.sleep(20);
        }
        ctx.waitTicks(10);
        waitFor(() -> PhoneOS.get().calls().engine().packetsReceived() - before >= 45, 60); // the bad-network test stalls for 0.7 s
        long got = ctx.computeOnClient(c -> PhoneOS.get().calls().engine().packetsReceived()) - before;
        long played = ctx.computeOnClient(c -> PhoneOS.get().calls().engine().framesPlayed());
        check.accept(got >= 45, "phone received the friend's audio (" + got + "/50 packets)");
        long real = ctx.computeOnClient(c -> PhoneOS.get().calls().engine().packetsReceived());
        for (int f = 50; f < 60; f++) { // what a server could slip in: Opus without encryption
            int len = enc.encode(tone(f, 660), 0, AudioEngine.FRAME, pkt, 0, pkt.length);
            ByteBuffer b = ByteBuffer.allocate(2 + len);
            b.putShort((short) f).put(pkt, 0, len).flip();
            LeakCheck.PLANTED.add(java.util.Arrays.copyOf(pkt, len));
            ws.sendBinary(b, true).get();
            Thread.sleep(20);
        }
        ctx.waitTicks(10);
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().engine().packetsReceived()) == real, "phone ignores audio that is not encrypted with the call's keys");
        check.accept(played > 50, "phone's playback loop is decoding and mixing (" + played + " frames)");
        ctx.takeScreenshot("craftphone-14-in-call");

        // Phone -> friend: decode what arrives and check it is the phone's tone, tagged with the phone user's id.
        heard.clear();
        Thread.sleep(1000);
        OpusDecoder dec = new OpusDecoder(48000, 1);
        short[] out = new short[AudioEngine.FRAME];
        int packets = 0, wrongSender = 0, unreadable = 0;
        double energy = 0;
        ByteBuffer p;
        while ((p = heard.poll()) != null) {
            long sender = p.getLong();
            if (sender != myId) wrongSender++;
            int seq = p.getShort();
            byte[] frame = new byte[p.remaining()];
            p.get(frame);
            byte[] opus = crypto.open(sender, seq, frame);
            if (opus == null) { unreadable++; continue; }
            int n = dec.decode(opus, 0, opus.length, out, 0, AudioEngine.FRAME, false);
            for (int i = 0; i < n; i++) energy += out[i] * (double) out[i];
            packets++;
        }
        double rms = packets == 0 ? 0 : Math.sqrt(energy / (packets * (double) AudioEngine.FRAME));
        check.accept(packets >= 35 && wrongSender == 0 && unreadable == 0, "friend received and decrypted the phone's audio (" + packets + " packets in 1 s, " + unreadable + " unreadable, " + wrongSender + " from someone else)");
        check.accept(rms > 2000, "friend decoded a real signal from the phone (RMS " + Math.round(rms) + ")");

        new PushToTalkCheck(ctx, check, log, heard).run();

        // Mute: the phone stops sending and the server stops forwarding.
        ctx.runOnClient(c -> PhoneOS.get().calls().toggleMute());
        ctx.waitTicks(10);
        heard.clear();
        Thread.sleep(600);
        check.accept(heard.isEmpty(), "muted phone sends no audio");
        ctx.runOnClient(c -> PhoneOS.get().calls().toggleMute());

        // Friend hangs up: the call ends on the phone and audio is released.
        post("/api/v1/calls/" + callId + "/leave", null);
        check.accept(waitFor(() -> PhoneOS.get().calls().state() == CallManager.State.IDLE && PhoneOS.get().calls().engine() == null, 100),
                "friend hung up: call ended on the phone and audio lines released");
        ducking.afterCall();
        ws.abort();
        ctx.runOnClient(c -> {
            var s = PhoneOS.get().settings();
            s.callVolume = 100; s.doNotDisturb = false; s.noiseGate = true;
            PhoneOS.get().calls().setTestSource(null);
        });
        log.accept("Live call checks done");
    }
}
