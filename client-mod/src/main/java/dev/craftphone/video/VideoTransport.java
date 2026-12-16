package dev.craftphone.video;

import com.google.gson.JsonObject;
import dev.onvoid.webrtc.client.LocalVideo;

import java.util.Map;
import java.util.Set;

/**
 * How video gets to the other participants. Today: {@link MeshTransport}, one peer connection per remote
 * participant (fine up to ~4 people). An SFU transport would implement the same interface with a single peer
 * connection to the media server, simulcast layers and server-side subscription (see reports/video-calls.md).
 */
public interface VideoTransport extends AutoCloseable {
    /** Carries a signal to one participant through the CraftPhone backend. */
    interface Signaller { void send(long to, String kind, JsonObject payload); }

    /** Per-connection numbers from getStats, for the UI and for adaptive quality. Unknown = 0 / -1 / null. */
    record LinkStats(String state, int sendWidth, int sendHeight, double sendFps, String sendCodec, String encoder, boolean hardwareEncoder,
                     String qualityLimitation, int recvWidth, int recvHeight, double recvFps, String recvCodec, String decoder,
                     double rttMs, double packetLoss, long outBps, long inBps, double availableOutBps, String candidateType,
                     double framesDecodedPerSec, double framesReceivedPerSec, long framesDropped) {
        public static final LinkStats NONE = new LinkStats("new", 0, 0, 0, null, null, false, null, 0, 0, 0, null, null,
                -1, 0, 0, 0, Double.NaN, null, -1, -1, 0);
    }

    /** The joined participants other than us; links are opened and closed to match. */
    void sync(Set<Long> remotes);

    void onSignal(long from, String kind, JsonObject payload);

    /** Our camera track (null = camera off: nothing is sent). */
    void setLocalVideo(LocalVideo track);

    /** Our camera state, told to every participant. */
    void announceCamera(boolean on);

    void apply(QualityController.Decision decision, String codec);

    Map<Long, VideoFeed> feeds();

    Map<Long, LinkStats> stats();

    /** Whether the participant said their camera is on (unknown = true). */
    boolean remoteCamera(long uid);

    @Override void close();
}
