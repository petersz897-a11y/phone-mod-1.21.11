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
    public boolean clock12h = false; // 9:05 PM instead of 21:05, see PhoneClock
    public boolean hudToasts = true;
    public boolean doNotDisturb = false;
    public boolean notificationSound = true;
    public boolean privatePreviews = false;
    public List<String> mutedServerPlayers = new ArrayList<>(); // "steve@somesmp", see net/ServerChat
    public int phoneSize = 1; // 0 small, 1 medium, 2 large
    public String backendUrl = builtInServer();
    private static final String LOCAL = "://(localhost|127\\.0\\.0\\.1)(:\\d+)";

    /** The account server chosen when the mod was built (server_url in gradle.properties). */
    static String builtInServer() {
        try (java.io.InputStream in = Settings.class.getResourceAsStream("/craftphone/server.txt")) {
            if (in != null) return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip();
        } catch (java.io.IOException e) {
            org.slf4j.LoggerFactory.getLogger("CraftPhone").warn("[CraftPhone] The built-in server address can't be read: {}", e.toString());
        }
        return "http://localhost:8080";
    }

    /** The address to use for what was typed. The server on this computer has no certificate, so https can only fail there: it becomes http. */
    public static String serverAddress(String typed) { return typed.strip().replaceFirst("(?i)^https(?=" + LOCAL + "/?$)", "http"); }
    public static boolean onThisComputer(String address) { return address.matches("(?i)^https?" + LOCAL + "/?$"); }

    public String homeLayout = "grid"; // grid | list
    public List<String> appOrder = new ArrayList<>();
    public List<String> dock = new ArrayList<>(List.of("messages", "browser", "notes", "settings"));
    // Home screen editing (ui/HomeLayout): grid order across pages (apps, "widget:clock", "folder:N"); empty = from appOrder.
    public List<String> homeItems = new ArrayList<>();
    public java.util.Map<String, List<String>> folders = new java.util.LinkedHashMap<>();
    public java.util.Map<String, String> folderNames = new java.util.LinkedHashMap<>();
    public boolean setupComplete = false;
    public String wallpaper = "theme";

    // Physical phone (held in the hand)
    public boolean phoneInMainHand = false; // default: off hand, so the selected hotbar item stays visible and usable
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
    public boolean smoothEdges = true;       // anti-aliased 3D phone in first person
    public boolean liveScreen = true;
    public int liveScreenQuality = 2;        // 0 low 288x608, 1 medium 432x912, 2 high 576x1216 (default: same refresh cost as medium)
    public int liveScreenFps = 30;           // texture refreshes per second (full rate during calls)
    public boolean liveScreenAdaptive = true; // performance mode: lower the rate when the game runs slowly
    public String thirdPersonScreen = "preview"; // blank | lock | home | public | preview
    // Calls & audio
    public String micDevice = "";
    public String speakerDevice = "";
    public int callVolume = 100; // percent, 0..200
    public boolean directVoice = true; // sound straight between the players; off: always through the server, so nobody sees your IP address
    public boolean noiseGate = true;
    public boolean pushToTalk = false;
    public String pushToTalkMode = "hold"; // hold | toggle
    public boolean pushToTalkInOtherScreens = true; // also while inventories/menus are open (never while typing)
    // Lower Minecraft's sounds during calls (runtime multiplier; the game's own volume options are never changed)
    public boolean duckGameAudio = true;
    public int duckIntensity = 100; // percent, scales every category level below
    public int duckSpeedMs = 400; // ramp time
    public java.util.Map<String, Integer> duckLevels = dev.craftphone.voice.DuckRamp.defaultLevels(); // category -> percent lowered
    public boolean echoCancellation = true;
    public boolean noiseSuppression = true;
    public boolean autoGain = true;
    // Video calls
    public String camera = "";              // camera descriptor; "" = first camera with capture modes
    public String videoQuality = "HD@30";   // VideoProfile id; only modes the camera really has are offered
    public boolean videoAutoQuality = true;
    public String videoCodec = "auto";      // auto | VP8 | VP9 | H264 | AV1
    public boolean videoHud = true;         // small overlay while playing with the phone put away
    public int videoHudCorner = 0;          // 0 top-left (under the call pill), 1 top-right, 2 bottom-left, 3 bottom-right
    public boolean mirrorSelfView = true;
}
