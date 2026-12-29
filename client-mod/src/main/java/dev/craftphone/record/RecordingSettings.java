package dev.craftphone.record;

/** Recording Studio settings (config/craftphone/data/recording.json). Plain fields for Gson. */
public final class RecordingSettings {
    public String ffmpegPath = "";            // empty: find ffmpeg on PATH
    public String folder = "";                // empty: <game dir>/recordings
    public String mode = "FULL";              // FULL | FULL_WITH_PHONE | PHONE | CALL
    public String preset = "HQ_1080";
    public boolean allowScaling = false;      // upscaling only when the user says so; the file says it was scaled
    // Advanced (0 / "" = from the preset)
    public int bitrateKbps = 0;
    public String codec = "";                 // H264 | HEVC | AV1
    public String encoder = "";               // e.g. h264_nvenc
    public int fps = 0;                       // 24, 30, 48, 60
    public String audioCodec = "aac";         // aac | libopus
    public int audioKbps = 192;
    public String container = "mp4";          // mp4 (remuxed from the crash-safe MKV on stop) | mkv
    public boolean slowGame = true;           // hold the game near the recording's frame rate while the graphics card encodes
    // Audio sources
    public boolean gameAudio = false;
    public String gameAudioDevice = "";       // "": this game only | "*": everything you hear | a DirectShow device
    public boolean micAudio = false;
    public String micDevice = "";
    public boolean callAudio = true;          // only with everyone's consent
    public boolean separateTracks = false;
    // Privacy
    public boolean excludeNotifications = true;
    public boolean hideMessageContents = true;
    public boolean onlySelectedApp = false;
    public String selectedApp = "";
    public boolean excludeSelfView = true;
    // Storage
    public boolean autoCleanup = false;       // off unless the user turns it on
    public int keepDays = 30;
    public int minFreeGb = 2;                 // stop safely below this
}
