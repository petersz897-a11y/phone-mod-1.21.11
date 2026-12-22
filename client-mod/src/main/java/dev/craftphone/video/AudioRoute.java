package dev.craftphone.video;

/**
 * Where call audio flows. Exactly one path carries a call's audio, so nothing is heard twice: video calls keep
 * CraftPhone's own Opus voice relay for audio and use WebRTC for video only (no WebRTC audio tracks, headless
 * WebRTC audio device). Readable by other code; another stream adds SVC_GROUP (Simple Voice Chat group routing).
 */
public enum AudioRoute {
    /** No call audio. */
    NONE,
    /** CraftPhone's Opus relay (/voice) - voice and video calls. */
    CRAFTPHONE_VOICE;

    private static volatile AudioRoute current = NONE;

    public static AudioRoute current() { return current; }

    public static void set(AudioRoute route) { current = route == null ? NONE : route; }
}
