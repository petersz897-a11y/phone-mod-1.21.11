package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.ServerList;

import java.util.ArrayList;
import java.util.List;

/** Reads the game's own saved server list (servers.dat). Copying an address is local; nothing is uploaded. */
public final class ServersApp extends PhoneApp {
    private final Scroll scroll = new Scroll();
    private final List<ServerInfo> servers = new ArrayList<>();
    private String status;

    @Override public void onOpen() { reload(); }

    private void reload() {
        servers.clear();
        ServerList list = new ServerList(MinecraftClient.getInstance());
        list.loadFile();
        for (int i = 0; i < list.size(); i++) servers.add(list.get(i));
    }

    /** For global search. */
    public static List<ServerInfo> load() {
        ServerList list = new ServerList(MinecraftClient.getInstance());
        list.loadFile();
        List<ServerInfo> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) out.add(list.get(i));
        return out;
    }

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Servers", null, "Reload", this::reload);
        MinecraftClient mc = MinecraftClient.getInstance();
        ServerInfo current = mc.getCurrentServerEntry();
        String now = mc.isInSingleplayer() ? "Playing singleplayer" : current != null ? "Connected to " + current.address : "Not in a world";
        ui.fit(now, body.x() + 10, body.y(), body.w() - 16, ui.theme.muted());
        Rect list = new Rect(body.x(), body.y() + 14, body.w(), body.h() - 28);
        if (servers.isEmpty()) { AppHeader.empty(ui, list, "No saved servers", "Add servers in Multiplayer and they appear here."); }
        ui.scrollClip(list, scroll);
        int y = list.y() - scroll.offset();
        for (ServerInfo s : servers) {
            Rect r = new Rect(list.x() + 8, y, list.w() - 16, 28);
            boolean here = current != null && current.address.equalsIgnoreCase(s.address);
            ui.row(r, s.name + (here ? "  (here)" : ""), s.address, null, () -> {
                mc.keyboard.setClipboard(s.address);
                status = "Copied " + s.address;
            });
            y += 31;
        }
        scroll.measure(servers.size() * 31, list.h());
        ui.setClip(a);
        ui.fit(status != null ? status : "Click a server to copy its address.", a.x() + 8, a.bottom() - 11, a.w() - 16, ui.theme.muted());
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
}
