package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.integrations.ExternalLinks;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * One adapter per web service (YouTube, Twitch, TikTok, Google, Discord). Each uses the service's official
 * public URLs only: search, channels and links open on the official site or app. No scraping, no unofficial APIs.
 * Embedded players need the browser engine and official API keys; until then this is the supported fallback.
 */
public final class WebLauncherApp extends PhoneApp {
    public static final class Data { public List<String> recent = new ArrayList<>(); public List<String> saved = new ArrayList<>(); }

    private record Shortcut(String label, String url) {}

    private final String id, title, home, searchHint, savedHint, note;
    private final Function<String, String> searchUrl, savedUrl;
    private final List<Shortcut> shortcuts;
    private final JsonStore<Data> store;
    private final TextInput search, saveInput;
    private String status;

    private WebLauncherApp(String id, String title, String home, String searchHint, Function<String, String> searchUrl,
                           String savedHint, Function<String, String> savedUrl, List<Shortcut> shortcuts, String note) {
        this.id = id; this.title = title; this.home = home; this.searchHint = searchHint; this.searchUrl = searchUrl;
        this.savedHint = savedHint; this.savedUrl = savedUrl; this.shortcuts = shortcuts; this.note = note;
        this.store = PhoneOS.get().store("web_" + id, Data.class, Data::new);
        this.search = new TextInput(200, false).placeholder(searchHint).onSubmit(this::doSearch);
        this.saveInput = new TextInput(200, false).placeholder(savedHint).onSubmit(this::save);
    }

    public static WebLauncherApp youtube() {
        return new WebLauncherApp("youtube", "YouTube", "https://www.youtube.com", "Search YouTube",
                q -> "https://www.youtube.com/results?search_query=" + ExternalLinks.encode(q),
                "Save a channel handle, e.g. @Mojang", h -> "https://www.youtube.com/" + (h.startsWith("@") ? h : "@" + h),
                List.of(new Shortcut("Home", "https://www.youtube.com"), new Shortcut("Subscriptions", "https://www.youtube.com/feed/subscriptions"),
                        new Shortcut("Minecraft", "https://www.youtube.com/@Minecraft")),
                "Videos play on youtube.com in your browser.");
    }

    public static WebLauncherApp twitch() {
        return new WebLauncherApp("twitch", "Twitch", "https://www.twitch.tv", "Search Twitch",
                q -> "https://www.twitch.tv/search?term=" + ExternalLinks.encode(q),
                "Save a streamer, e.g. minecraft", n -> "https://www.twitch.tv/" + ExternalLinks.encode(n.strip()),
                List.of(new Shortcut("Browse", "https://www.twitch.tv/directory"), new Shortcut("Minecraft category", "https://www.twitch.tv/directory/category/minecraft"),
                        new Shortcut("Following", "https://www.twitch.tv/directory/following")),
                "Streams play on twitch.tv in your browser.");
    }

    public static WebLauncherApp tiktok() {
        return new WebLauncherApp("tiktok", "TikTok", "https://www.tiktok.com", "Search TikTok",
                q -> "https://www.tiktok.com/search?q=" + ExternalLinks.encode(q),
                "Save a creator, e.g. @minecraft", h -> "https://www.tiktok.com/" + (h.startsWith("@") ? h : "@" + h),
                List.of(new Shortcut("For You", "https://www.tiktok.com/foryou"), new Shortcut("#minecraft", "https://www.tiktok.com/tag/minecraft")),
                "Videos play on tiktok.com in your browser.");
    }

    public static WebLauncherApp google() {
        return new WebLauncherApp("google", "Google", "https://www.google.com", "Search Google",
                q -> "https://www.google.com/search?q=" + ExternalLinks.encode(q),
                "Save a site, e.g. minecraft.wiki", s -> ExternalLinks.resolve(s, "https://www.google.com/search?q={q}"),
                List.of(new Shortcut("Gmail", "https://mail.google.com"), new Shortcut("Calendar", "https://calendar.google.com"),
                        new Shortcut("Drive", "https://drive.google.com"), new Shortcut("Maps", "https://maps.google.com")),
                "Opens Google in your browser. No Google account is connected.");
    }

    public static WebLauncherApp discord() {
        return new WebLauncherApp("discord", "Discord", "https://discord.com/app", "Invite code or link",
                q -> q.contains("discord") ? ExternalLinks.resolve(q, "https://discord.com/invite/{q}") : "https://discord.com/invite/" + ExternalLinks.encode(q.strip()),
                "Save a server or channel link", s -> ExternalLinks.resolve(s, "https://discord.com/invite/{q}"),
                List.of(new Shortcut("Open Discord app", "discord://-/channels/@me"), new Shortcut("Open web client", "https://discord.com/app")),
                "Opens Discord itself. CraftPhone calls and chats are separate from Discord.");
    }

    private void doSearch(String q) {
        if (q.isBlank()) return;
        open(searchUrl.apply(q.strip()));
        List<String> r = store.get().recent;
        r.remove(q.strip());
        r.add(0, q.strip());
        while (r.size() > 8) r.remove(r.size() - 1);
        store.save();
    }

    private void save(String s) {
        if (s.isBlank()) return;
        store.get().saved.remove(s.strip());
        store.get().saved.add(0, s.strip());
        store.save();
        saveInput.clear();
    }

    /** Opens inside the phone when the in-phone browser is on (mobile site, thanks to its phone user agent), else outside. */
    private void open(String url) {
        if (url != null && BrowserApp.embeddedEnabled() && dev.craftphone.browser.WebPolicy.loadable(url)) {
            status = null;
            os.open("browser", url);
            return;
        }
        openExternally(url);
    }

    private void openExternally(String url) {
        String err = url == null ? "Invalid address" : ExternalLinks.open(url);
        status = err == null ? "Opened " + title + " in your browser" : err;
    }

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, title, null, "Open", () -> open(home));
        int x = body.x() + 8, w = body.w() - 16, y = body.y();
        ui.input(new Rect(x, y, w, 16), search);
        y += 20;
        for (Shortcut s : shortcuts) {
            if (y + 16 > body.bottom()) break;
            ui.button(new Rect(x, y, w, 14), s.label(), () -> open(s.url()));
            y += 17;
        }
        y += 3;
        ui.muted("Saved", x + 2, y); y += 11;
        ui.input(new Rect(x, y, w, 15), saveInput); y += 18;
        for (String s : new ArrayList<>(store.get().saved)) {
            if (y + 16 > body.bottom() - ui.wrappedHeight(note, w) - 14) break;
            Rect r = new Rect(x, y, w, 15);
            ui.row(r, s, null, null, () -> open(savedUrl.apply(s)));
            ui.button(new Rect(r.right() - 14, r.y() + 1, 13, 13), "x", () -> { store.get().saved.remove(s); store.save(); });
            y += 17;
        }
        int footer = ui.wrappedHeight(note, w) + 14;
        if (!store.get().recent.isEmpty() && y + 26 < body.bottom() - footer) {
            ui.muted("Recent searches", x + 2, y + 2); y += 13;
            for (String s : store.get().recent) {
                if (y + 14 > body.bottom() - footer) break;
                ui.row(new Rect(x, y, w, 13), s, null, null, () -> doSearch(s));
                y += 15;
            }
        }
        int noteH = ui.wrappedHeight(note, w);
        int ny = body.bottom() - noteH - 2;
        if (BrowserApp.embeddedEnabled() && home.startsWith("http")) { // pages open on the phone; keep a way out
            noteH = 14;
            ny = body.bottom() - noteH - 2;
            ui.button(new Rect(x, ny, w, 14), "Open in system browser", () -> openExternally(home));
        } else ui.wrapped(note, x + 2, ny, w, ui.theme.muted());
        if (status != null) ui.text(ui.trim(status, w), x + 2, ny - 11, ui.theme.accent());
    }
}
