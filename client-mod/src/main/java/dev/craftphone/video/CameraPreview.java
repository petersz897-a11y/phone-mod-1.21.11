package dev.craftphone.video;

import dev.onvoid.webrtc.client.AudioMode;
import dev.onvoid.webrtc.client.CameraOptions;
import dev.onvoid.webrtc.client.LocalCamera;
import dev.onvoid.webrtc.client.WebRtc;
import dev.onvoid.webrtc.media.video.VideoDevice;

import java.util.ArrayList;
import java.util.List;

/** Settings camera test: opens one camera at one real mode, shows it locally, and reports what actually arrives. */
public final class CameraPreview implements AutoCloseable {
    private final WebRtc rtc;
    private final LocalCamera camera;
    private final VideoFeed feed = new VideoFeed();
    private final CameraMonitor monitor;
    private final CameraMode mode;
    private volatile String problem;

    /** Opens the camera (blocking, call off the render thread). Throws if it cannot be opened. */
    public CameraPreview(String descriptor, CameraMode mode) {
        VideoDevice d = RtcSupport.device(descriptor);
        if (d == null) throw new IllegalStateException("Camera not found");
        this.mode = mode;
        this.rtc = WebRtc.builder().audio(AudioMode.HEADLESS).build();
        try {
            camera = rtc.media().camera(CameraOptions.builder().device(d).resolution(mode.width(), mode.height()).frameRate(mode.fps()).build());
        } catch (RuntimeException e) {
            rtc.close();
            throw e;
        }
        monitor = new CameraMonitor(d.getDescriptor());
        camera.onFrame(feed::accept);
        rtc.media().devices().onChange(devs -> {
            List<String> present = new ArrayList<>();
            for (VideoDevice v : devs.cameras()) present.add(v.getDescriptor());
            if (monitor.devicesChanged(present)) problem = monitor.reason();
        });
    }

    public VideoFeed feed() { return feed; }
    public CameraMode mode() { return mode; }

    /** Null while fine; a message once the camera disconnected or stopped delivering frames. */
    public String problem() {
        if (problem == null && feed.frames() > 0 && feed.sinceLastFrameNanos() > VideoCall.CAPTURE_STALL_NANOS) problem = "Camera stopped delivering video";
        return problem;
    }

    @Override public void close() {
        try { camera.close(); } finally { rtc.close(); }
    }
}
