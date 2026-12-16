package dev.craftphone.video;

import java.util.List;

/**
 * Adaptive send quality, one decision per stats sample (about once a second). Pure logic, unit-tested.
 * <p>
 * Steps down quickly (two bad samples) when the network or this machine struggles, and steps up slowly (eight good
 * samples in a row, with headroom for the next level), backing off further after each failed step up, so quality
 * does not oscillate. In a mesh each extra participant costs another upload of the same camera, so the per-sender
 * bitrate and the top level are capped by the number of remote participants.
 */
public final class QualityController {
    /** One stats sample. Use NaN / -1 for unknown values. */
    public record Sample(double availableOutgoingBps, boolean bandwidthLimited, double packetLoss, double rttMs, boolean cpuLimited,
                         double sendFps, double decodeFps, double expectedDecodeFps, double minecraftFrameMs) {}

    /** What to send: the ladder level and the encoding limits for every sender. */
    public record Decision(int level, VideoProfile.Choice choice, int maxBitratePerSender, double scaleDownBy, int maxFps, String reason) {}

    static final int DOWN_AFTER = 2, UP_AFTER = 8, COOLDOWN = 4, SLOW_GAME_AFTER = 3;
    static final double SLOW_GAME_MS = 1000.0 / 30; // below 30 Minecraft fps, video work is reduced first

    private final List<VideoProfile.Choice> ladder;
    private final CameraMode capture;
    private boolean auto;
    private int manualLevel, level, remotes = 1;
    private int badStreak, slowGameStreak, goodStreak, cooldown, upBackoff = UP_AFTER;
    private String reason = "start";

    /** @param ladder offered choices, lowest first, all captured from {@code capture}; {@code start} is the selected level. */
    public QualityController(List<VideoProfile.Choice> ladder, CameraMode capture, int start, boolean auto) {
        if (ladder.isEmpty()) throw new IllegalArgumentException("empty ladder");
        this.ladder = List.copyOf(ladder);
        this.capture = capture;
        this.manualLevel = clamp(start);
        this.level = manualLevel;
        this.auto = auto;
    }

    public void setAuto(boolean auto) { this.auto = auto; if (!auto) level = Math.min(manualLevel, maxLevel()); reason = auto ? "auto" : "manual"; }
    public boolean auto() { return auto; }
    public void setManualLevel(int l) { manualLevel = clamp(l); if (!auto) level = Math.min(manualLevel, maxLevel()); else level = Math.min(level, manualLevel); }
    public int level() { return level; }
    public List<VideoProfile.Choice> ladder() { return ladder; }

    public void setRemotes(int n) {
        remotes = Math.max(1, n);
        level = Math.min(level, maxLevel());
    }

    /** Highest level allowed: the user's choice, capped for meshes (each remote is a separate upload). */
    int maxLevel() {
        int cap = manualLevel;
        VideoProfile top = remotes >= 3 ? VideoProfile.HD : remotes == 2 ? VideoProfile.FULL_HD : VideoProfile.ULTRA_4K;
        while (cap > 0 && ladder.get(cap).profile().ordinal() > top.ordinal()) cap--;
        return cap;
    }

    static double meshFactor(int remotes) { return remotes <= 1 ? 1.0 : remotes == 2 ? 0.65 : 0.5; }

    int need(int l) { return (int) (ladder.get(l).bitrate() * meshFactor(remotes)); }

    public Decision update(Sample s) {
        int max = maxLevel();
        if (level > max) { level = max; reason = "participants"; }
        if (auto) adapt(s, max);
        return decision();
    }

    private void adapt(Sample s, int max) {
        if (cooldown > 0) cooldown--;
        boolean slowGame = s.minecraftFrameMs() > SLOW_GAME_MS;
        slowGameStreak = slowGame ? slowGameStreak + 1 : 0;
        String bad = null;
        // The estimate only grows while we send, so a low estimate alone is not a reason to step down (it would never
        // ramp up); the encoder reporting a bandwidth limit while the estimate is well under the target is.
        if (s.bandwidthLimited() && (Double.isNaN(s.availableOutgoingBps()) || s.availableOutgoingBps() < need(level) * 0.8)) bad = "bandwidth";
        else if (s.packetLoss() > 0.08) bad = "packet loss";
        else if (s.rttMs() > 500) bad = "latency";
        else if (s.cpuLimited()) bad = "encoder CPU";
        else if (s.expectedDecodeFps() > 0 && s.decodeFps() >= 0 && s.decodeFps() < s.expectedDecodeFps() * 0.6) bad = "decoding slow";
        badStreak = bad != null ? badStreak + 1 : 0;
        if (slowGameStreak >= SLOW_GAME_AFTER && bad == null) bad = "game frame time";

        if (bad != null && (badStreak >= DOWN_AFTER || slowGameStreak >= SLOW_GAME_AFTER)) {
            goodStreak = 0;
            if (level > 0 && cooldown == 0) {
                level--;
                cooldown = COOLDOWN;
                upBackoff = Math.min(upBackoff * 2, 64);
                badStreak = 0;
                slowGameStreak = 0;
            }
            reason = bad;
            return;
        }
        // Probe up only from a clean, unconstrained state: no bandwidth limit, and the estimate covers this level.
        boolean headroom = level < max && !s.bandwidthLimited() && s.packetLoss() < 0.01
                && (Double.isNaN(s.availableOutgoingBps()) || s.availableOutgoingBps() >= need(level) * 0.9);
        boolean clean = bad == null && s.packetLoss() < 0.02 && s.rttMs() < 300 && !slowGame;
        goodStreak = clean && headroom ? goodStreak + 1 : 0;
        if (goodStreak >= upBackoff && cooldown == 0) {
            level++;
            goodStreak = 0;
            cooldown = COOLDOWN;
            reason = "headroom";
        } else if (clean && !headroom && level == max) {
            upBackoff = Math.max(UP_AFTER, upBackoff / 2); // stable at the top: forget old failures slowly
            reason = "best available";
        }
    }

    public Decision decision() {
        VideoProfile.Choice c = ladder.get(level);
        double scale = Math.max(1.0, (double) capture.height() / c.profile().height);
        return new Decision(level, c, need(level), scale, c.fps(), reason);
    }

    private int clamp(int l) { return Math.max(0, Math.min(ladder.size() - 1, l)); }
}
