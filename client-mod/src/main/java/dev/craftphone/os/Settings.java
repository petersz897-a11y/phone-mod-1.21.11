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
    // Calls & audio
    public String micDevice = "";
    public String speakerDevice = "";
    public int callVolume = 100; // percent, 0..200
    public boolean noiseGate = true;
    public boolean pushToTalk = false;
    public boolean echoCancellation = true;
}
