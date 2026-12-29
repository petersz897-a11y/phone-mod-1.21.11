package dev.craftphone.video;

import com.google.gson.JsonObject;
import dev.onvoid.webrtc.client.AudioMode;
import dev.onvoid.webrtc.client.CustomVideo;
import dev.onvoid.webrtc.client.WebRtc;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class MeshTransportTest {
    /** The camera opens on its own thread. Ready just while the connection was being made, it stayed off for the other person for the whole call. */
    @Test void aCameraThatIsReadyWhileTheConnectionIsMadeIsSent() {
        WebRtc rtc = WebRtc.builder().audio(AudioMode.HEADLESS).build();
        CustomVideo camera = rtc.media().customVideo("camera");
        AtomicReference<MeshTransport> mesh = new AtomicReference<>();
        AtomicReference<JsonObject> state = new AtomicReference<>();
        AtomicBoolean opened = new AtomicBoolean();
        mesh.set(new MeshTransport(rtc, 1, List.of(), (to, kind, payload) -> {
            if (kind.equals("renegotiate") && opened.compareAndSet(false, true)) mesh.get().setLocalVideo(camera); // the first thing a new connection says
            if (kind.equals("state")) state.set(payload);
        }));
        try {
            mesh.get().sync(Set.of(2L));
            assertTrue(state.get().get("camera").getAsBoolean(), "the other person is told that the camera is on");
            assertSame(camera, mesh.get().sentTo(2), "and gets its picture");
        } finally {
            mesh.get().close();
            rtc.close();
        }
    }
}
