package dev.craftphone.apps;

import com.google.gson.JsonElement;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;
import net.minecraft.client.network.ServerInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Searches apps, settings, notes, tasks, events, bookmarks, waypoints, servers and friends. All local data. */
public final class SearchApp extends PhoneApp {
    private record Result(String kind, String title, String subtitle, Runnable open) {}
    private static final String[][] SETTINGS = {
            {"Theme", "appearance"}, {"Accent colour", "appearance"}, {"Wallpaper", "appearance"}, {"Phone size", "appearance"},
            {"Reduced motion", "appearance"}, {"PIN lock", "security"}, {"Sleep timeout", "security"}, {"Private previews", "security"},
            {"Do not disturb", "notifications"}, {"Notification sound", "notifications"}, {"Game toasts", "notifications"},
            {"Server address", "account"}, {"Pause in singleplayer", "general"}, {"Restore defaults", "general"}, {"About", "about"}};

    private final TextInput query = new TextInput(80, false).placeholder("Search everything");
    private final Scroll scroll = new Scroll();
    private List<Result> results = List.of();
    private String lastQuery = null;

    @Override public void onOpen() { query.clear(); }
    @Override public void openTarget(String initial) { query.set(initial); }

    private List<Result> search(String q) {
        List<Result> out = new ArrayList<>();
        if (q.isBlank()) return out;
        String s = q.toLowerCase(Locale.ROOT);
        for (AppInfo a : AppRegistry.all()) if (a.name().toLowerCase(Locale.ROOT).contains(s)) out.add(new Result("App", a.name(), null, () -> os.open(a.id())));
        for (String[] st : SETTINGS) if (st[0].toLowerCase(Locale.ROOT).contains(s)) out.add(new Result("Setting", st[0], "Settings", () -> os.open("settings", st[1])));
        for (NotesApp.Note n : NotesApp.store().get().notes) if (n.text.toLowerCase(Locale.ROOT).contains(s)) out.add(new Result("Note", NotesApp.title(n), null, () -> os.open("notes", n.id)));
        for (TodoApp.Item i : TodoApp.store().get().items) if (i.text.toLowerCase(Locale.ROOT).contains(s)) out.add(new Result("Task", i.text, i.done ? "Done" : "Open", () -> os.open("todo")));
        for (CalendarApp.Event e : CalendarApp.store().get().events) if (e.title.toLowerCase(Locale.ROOT).contains(s)) out.add(new Result("Event", e.title, e.date, () -> os.open("calendar")));
        for (BrowserApp.Link l : BrowserApp.store().get().bookmarks)
            if ((l.title + " " + l.url).toLowerCase(Locale.ROOT).contains(s)) out.add(new Result("Bookmark", l.title, l.url, () -> os.open("browser", l.url)));
        for (WaypointsApp.Waypoint w : WaypointsApp.store().get().points)
            if (w.name.toLowerCase(Locale.ROOT).contains(s)) out.add(new Result("Waypoint", w.name, w.x + " " + w.y + " " + w.z, () -> os.open("waypoints")));
        try {
            for (ServerInfo si : ServersApp.load())
                if ((si.name + " " + si.address).toLowerCase(Locale.ROOT).contains(s)) out.add(new Result("Server", si.name, si.address, () -> os.open("servers")));
        } catch (RuntimeException ignored) { /* servers.dat unreadable: skip that source only */ }
        for (JsonElement f : FriendsApp.cachedFriends()) {
            var u = f.getAsJsonObject().getAsJsonObject("user");
            String name = u.get("displayName").getAsString() + " @" + u.get("username").getAsString();
            if (name.toLowerCase(Locale.ROOT).contains(s)) out.add(new Result("Contact", name, null, () -> os.open("friends", u.get("id").getAsString())));
        }
        return out;
    }

    @Override public void render(Ui ui, Rect a) {
        if (ui.focused() == null) ui.focus(query);
        Rect bar = new Rect(a.x() + 8, a.y() + 6, a.w() - 16, 16);
        ui.input(bar, query);
        if (!query.get().equals(lastQuery)) { lastQuery = query.get(); results = search(lastQuery); scroll.toTop(); }
        Rect list = new Rect(a.x(), bar.bottom() + 6, a.w(), a.bottom() - bar.bottom() - 6);
        if (query.get().isBlank()) { AppHeader.empty(ui, list, "Search your phone", "Apps, settings, notes, tasks, events, bookmarks, waypoints, servers and friends."); return; }
        if (results.isEmpty()) { AppHeader.empty(ui, list, "No results", null); return; }
        ui.scrollClip(list, scroll);
        int y = list.y() - scroll.offset();
        for (Result r : results) {
            ui.row(new Rect(list.x() + 8, y, list.w() - 16, r.subtitle() == null ? 18 : 28), r.title(), r.subtitle(), r.kind(), r.open());
            y += (r.subtitle() == null ? 18 : 28) + 3;
        }
        scroll.measure(y + scroll.offset() - list.y(), list.h());
        ui.setClip(a);
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
}
