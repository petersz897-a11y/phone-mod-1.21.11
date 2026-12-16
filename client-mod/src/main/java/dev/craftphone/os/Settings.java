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
    // Calls & audio
    public String micDevice = "";
    public String speakerDevice = "";
    public int callVolume = 100; // percent, 0..200
    public boolean noiseGate = true;
    public boolean pushToTalk = false;
    public boolean echoCancellation = true;
}
