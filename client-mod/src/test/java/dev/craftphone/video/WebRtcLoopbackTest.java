package dev.craftphone.video;

import dev.onvoid.webrtc.client.*;
import dev.onvoid.webrtc.media.FourCC;
import dev.onvoid.webrtc.media.video.NativeI420Buffer;
import dev.onvoid.webrtc.media.video.VideoBufferConverter;
import dev.onvoid.webrtc.media.video.VideoFrame;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Experiment: two in-process peers, synthetic pattern, real WebRTC encode/decode. */
class WebRtcLoopbackTest {
    @Test
    void loopback() throws Exception {
        try (WebRtc rtc = WebRtc.builder().audio(AudioMode.HEADLESS).hardwareVideoCodecs(true).build()) {
            SignalingPair pair = Signaling.loopback();
            Peer a = rtc.createPeer(PeerOptions.builder().name("a").signaling(pair.first()).polite(false).build());
            Peer b = rtc.createPeer(PeerOptions.builder().name("b").signaling(pair.second()).polite(true).build());
            AtomicInteger frames = new AtomicInteger(), last = new AtomicInteger(-1);
            AtomicReference<String> size = new AtomicReference<>();
            b.onTrack(t -> t.asVideo().onFrame(FrameDelivery.LATEST, f -> {
                int w = f.buffer.getWidth(), h = f.buffer.getHeight();
                ByteBuffer rgba = ByteBuffer.allocateDirect(w * h * 4);
                try { VideoBufferConverter.convertFromI420(f.buffer, rgba, FourCC.ABGR); } catch (Exception e) { throw new RuntimeException(e); }
                last.set(TestPattern.decodeRgba(rgba, w, h));
                size.set(w + "x" + h);
                frames.incrementAndGet();
            }));
            CustomVideo src = rtc.media().customVideo("pattern");
            a.addTrack(src);
            long t0 = System.nanoTime();
            a.whenConnected().get(10, TimeUnit.SECONDS);
            String sw = a.withNative(pc -> {
                pc.setBitrate(300_000, 2_500_000, 6_000_000);
                StringBuilder sb = new StringBuilder();
                for (var t : pc.getTransceivers()) {
                    var s = t.getSender();
                    var p = s.getParameters();
                    sb.append(p.codecs);
                    for (var c : p.codecs) if (c.codecName.equalsIgnoreCase(System.getProperty("codec", "AV1"))) {
                        var cap = new dev.onvoid.webrtc.RTCRtpCodecCapability(dev.onvoid.webrtc.media.MediaType.VIDEO, c.codecName, c.clockRate, null, c.parameters);
                        for (var e : p.encodings) e.codec = cap;
                        p.degradationPreference = dev.onvoid.webrtc.RTCDegradationPreference.MAINTAIN_RESOLUTION;
                        s.setParameters(p);
                        sb.append(" -> set ").append(c);
                        break;
                    }
                    s.dispose(); t.getReceiver().dispose(); t.dispose();
                }
                return sb.toString();
            }).get(5, TimeUnit.SECONDS);
            System.out.println("codecs " + sw);
            for (int i = 0; i < 150; i++) {
                NativeI420Buffer buf = NativeI420Buffer.allocate(1280, 720);
                TestPattern.fillI420(buf.getDataY(), buf.getStrideY(), buf.getDataU(), buf.getStrideU(), buf.getDataV(), buf.getStrideV(), 1280, 720, i);
                VideoFrame f = new VideoFrame(buf, System.nanoTime());
                src.push(f);
                f.release();
                Thread.sleep(33);
            }
            PeerStats sa = a.stats().get(5, TimeUnit.SECONDS), sb = b.stats().get(5, TimeUnit.SECONDS);
            System.out.println("frames=" + frames + " last=" + last + " size=" + size + " out=" + sa.outboundVideo() + " in=" + sb.inboundVideo()
                    + " rtt=" + sa.roundTripTime() + " bitrate=" + sa.outgoingBitrate());
            sa.report().getStats().values().stream().filter(s -> s.getType().toString().contains("OUTBOUND")).forEach(s -> System.out.println(s.getAttributes()));
            sa.report().getStats().values().stream().filter(s -> s.getType().toString().contains("PAIR")).forEach(s -> System.out.println(s.getAttributes()));
            assertTrue(frames.get() > 50);
            assertTrue(last.get() > 100);
        }
    }
}
