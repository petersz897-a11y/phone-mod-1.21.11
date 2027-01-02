package dev.craftphone.app;

import dev.craftphone.app.PhoneApp.Category;
import dev.craftphone.apps.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Every app on the phone. Adding a built-in one is one line here plus its class; games from the App Store come and go. */
public final class AppRegistry {
    private static final Map<String, AppInfo> APPS = new LinkedHashMap<>();

    static {
        add(new AppInfo("messages", "Messages", "✉", 0xFF34C759, Category.COMMUNICATION, "Account", MessagesApp::new));
        add(new AppInfo("phone", "Phone", "\u260E", 0xFF30D158, Category.COMMUNICATION, "Account", PhoneCallApp::new));
        add(new AppInfo("friends", "Friends", "☺", 0xFF0A84FF, Category.COMMUNICATION, "Account", FriendsApp::new));
        add(new AppInfo("discover", "Discover", "⊕", 0xFF64D2FF, Category.COMMUNICATION, "Account", DiscoverApp::new));
        add(new AppInfo("profile", "Account", "@", 0xFF5E5CE6, Category.COMMUNICATION, null, AccountApp::new));
        add(new AppInfo("gifts", "Gifts", "★", 0xFFFF375F, Category.COMMUNICATION, "Account", GiftsApp::new));
        add(new AppInfo("games", "Games", "#", 0xFF5B3FE0, Category.ENTERTAINMENT, null, dev.craftphone.apps.games.GamesApp::new));
        add(new AppInfo("store", "App Store", "A", 0xFF1B7BF5, Category.ENTERTAINMENT, null, StoreApp::new));
        add(new AppInfo("browser", "Browser", "◎", 0xFF0A84FF, Category.SYSTEM, "Internet", BrowserApp::new));
        add(new AppInfo("google", "Google", "G", 0xFFFFFFFF, Category.SYSTEM, "Internet", () -> WebLauncherApp.google()));
        add(new AppInfo("youtube", "YouTube", "▶", 0xFFFF0000, Category.ENTERTAINMENT, "Internet", () -> WebLauncherApp.youtube()));
        add(new AppInfo("twitch", "Twitch", "T", 0xFF9146FF, Category.ENTERTAINMENT, "Internet", () -> WebLauncherApp.twitch()));
        add(new AppInfo("tiktok", "TikTok", "♪", 0xFF111111, Category.ENTERTAINMENT, "Internet", () -> WebLauncherApp.tiktok()));
        add(new AppInfo("discord", "Discord", "D", 0xFF5865F2, Category.COMMUNICATION, "Internet", () -> WebLauncherApp.discord()));
        add(new AppInfo("notes", "Notes", "✎", 0xFFFFCC00, Category.PRODUCTIVITY, null, NotesApp::new));
        add(new AppInfo("todo", "To-do", "✓", 0xFFFF9500, Category.PRODUCTIVITY, null, TodoApp::new));
        add(new AppInfo("calendar", "Calendar", "31", 0xFFFF3B30, Category.PRODUCTIVITY, null, CalendarApp::new));
        add(new AppInfo("calculator", "Calculator", "=", 0xFF636366, Category.PRODUCTIVITY, null, CalculatorApp::new));
        add(new AppInfo("clock", "Clock", "◷", 0xFF1C1C1E, Category.PRODUCTIVITY, null, ClockApp::new));
        add(new AppInfo("weather", "Weather", "☀", 0xFF32ADE6, Category.PRODUCTIVITY, "Internet", WeatherApp::new));
        add(new AppInfo("servers", "Servers", "≡", 0xFF30B0C7, Category.MINECRAFT, null, ServersApp::new));
        add(new AppInfo("waypoints", "Waypoints", "⚑", 0xFF6ABE30, Category.MINECRAFT, null, WaypointsApp::new));
        add(new AppInfo("recorder", "Recording Studio", "\u25C9", 0xFFFF3B30, Category.MINECRAFT, null, RecordingStudioApp::new));
        add(new AppInfo("camera", "Camera", "\u25CE", 0xFF8E8E93, Category.MINECRAFT, null, CameraApp::new));
        add(new AppInfo("screenshots", "Gallery", "▣", 0xFFAF52DE, Category.MINECRAFT, null, ScreenshotsApp::new));
        add(new AppInfo("search", "Search", "?", 0xFF8E8E93, Category.SYSTEM, null, SearchApp::new));
        add(new AppInfo("notifications", "Alerts", "!", 0xFFFF453A, Category.SYSTEM, null, NotificationsApp::new));
        add(new AppInfo("settings", "Settings", "⚙", 0xFF8E8E93, Category.SYSTEM, null, SettingsApp::new));
    }

    private AppRegistry() {}

    public static void add(AppInfo info) { APPS.put(info.id(), info); }

    public static void remove(String id) { APPS.remove(id); }

    public static AppInfo byId(String id) { return id == null ? null : APPS.get(id); }

    public static List<AppInfo> all() { return List.copyOf(APPS.values()); }
}
