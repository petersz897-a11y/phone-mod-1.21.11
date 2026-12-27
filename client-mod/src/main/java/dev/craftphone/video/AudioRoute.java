package dev.craftphone.video;

/**
 * Where call audio flows. Exactly one path carries a call's audio, so nothing is heard twice: video calls keep
 * CraftPhone's own voice for audio and use WebRTC for video only (no WebRTC audio tracks, headless
 * WebRTC audio device). In SVC_GROUP the server companion has moved the call into a Simple Voice Chat group and the
 * CraftPhone relay is stopped for that call (see dev.craftphone.svc).
 */
public enum AudioRoute {
    /** No call audio. */
    NONE,
    /** CraftPhone's own voice, for voice and video calls: straight between the players (WebRTC) or through the server's relay (/voice). */
    CRAFTPHONE_VOICE,
    /** A private Simple Voice Chat group on the shared Minecraft server (voice and video calls; video stays on WebRTC). */
    SVC_GROUP;

    private static volatile AudioRoute current = NONE;

    public static AudioRoute current() { return current; }

    public static void set(AudioRoute route) { current = route == null ? NONE : route; }
}
