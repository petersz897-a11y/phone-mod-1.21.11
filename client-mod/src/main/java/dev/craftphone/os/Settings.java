package dev.craftphone.os;

import java.util.ArrayList;
import java.util.List;

/** Persisted phone settings (config/craftphone/settings.json). Plain fields for Gson. */
public final class Settings {
    public String themeId = "premium_dark";
    public int accentOverride = 0;
    public String pinHash = null;
    public String pinSalt = null;
    public int sleepTimeoutSec = 60;
    public boolean pauseInSingleplayer = false;
    public boolean reducedMotion = false;
    public boolean hudToasts = true;
    public boolean doNotDisturb = false;
    public boolean notificationSound = true;
    public boolean privatePreviews = false;
    public int phoneSize = 1; // 0 small, 1 medium, 2 large
    public String backendUrl = "http://localhost:8080";
    public String homeLayout = "grid"; // grid | list
    public List<String> appOrder = new ArrayList<>();
    public List<String> dock = new ArrayList<>(List.of("messages", "browser", "notes", "settings"));
    public boolean setupComplete = false;
    public String wallpaper = "theme";

    // Physical phone (held in the hand)
    public boolean heldInOffHand = false;
    public float heldX = 0, heldY = 0, heldZ = 0, heldScale = 1f, heldTilt = 0; // position (blocks), size, rotation (degrees)
    public String phoneModel = "classic";
    public int phoneColour = 0;
    public String phoneCase = "none";
    public int screenBrightness = 100; // percent
    public boolean alwaysOnDisplay = false;
    public float animationSpeed = 1f;
    public String openMethod = "both"; // both | keyboard | mouse
    public boolean showOpenPrompt = true;
    public boolean leftClickOpens = false;
    public boolean autoPutAway = true;
    public boolean phoneSounds = true;
    public boolean shareServerAddress = false; // never sent to the backend unless enabled
    // Live screen: the real interface on the 3D phone
    public boolean liveScreen = true;
    public int liveScreenQuality = 2;        // 0 low 180x380, 1 medium 360x760, 2 high 540x1140 (default: same refresh cost as medium)
    public int liveScreenFps = 30;           // texture refreshes per second (full rate during calls)
    public boolean liveScreenAdaptive = true; // performance mode: lower the rate when the game runs slowly
    public String thirdPersonScreen = "preview"; // blank | lock | home | public | preview
    // Calls & audio
    public String micDevice = "";
    public String speakerDevice = "";
    public int callVolume = 100; // percent, 0..200
    public boolean noiseGate = true;
    public boolean pushToTalk = false;
    public boolean echoCancellation = true;
    // Video calls
    public String camera = "";              // camera descriptor; "" = first camera with capture modes
    public String videoQuality = "HD@30";   // VideoProfile id; only modes the camera really has are offered
    public boolean videoAutoQuality = true;
    public String videoCodec = "auto";      // auto | VP8 | VP9 | H264 | AV1
    public boolean videoHud = true;         // small overlay while playing with the phone put away
    public int videoHudCorner = 0;          // 0 top-left (under the call pill), 1 top-right, 2 bottom-left, 3 bottom-right
    public boolean mirrorSelfView = true;
}
