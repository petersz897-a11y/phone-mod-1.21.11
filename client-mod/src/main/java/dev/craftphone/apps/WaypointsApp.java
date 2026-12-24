package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.entity.player.PlayerEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Saved coordinates. Only saved when the user presses Save; stored locally, never uploaded. */
public final class WaypointsApp extends PhoneApp {
    public static final class Waypoint { public String name; public String world; public String dimension; public int x, y, z; public long created; }
    public static final class Data { public List<Waypoint> points = new ArrayList<>(); }

    private static JsonStore<Data> store;
    public static JsonStore<Data> store() {
        if (store == null) store = PhoneOS.get().store("waypoints", Data.class, Data::new);
        return store;
    }

    private final Scroll scroll = new Scroll();
    private final TextInput name = new TextInput(40, false).placeholder("Name, e.g. Base").onSubmit(s -> save());
    private boolean showAll;
    private String status;

    static String worldKey() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.getServer() != null) return "sp:" + mc.getServer().getSaveProperties().getLevelName();
        ServerInfo s = mc.getCurrentServerEntry();
        return s != null ? "mp:" + s.address.toLowerCase(Locale.ROOT) : "unknown";
    }

    private void save() {
        PlayerEntity p = MinecraftClient.getInstance().player;
        if (p == null) { status = "Join a world to save a waypoint."; return; }
        Waypoint w = new Waypoint();
        w.name = name.get().isBlank() ? "Waypoint " + (store().get().points.size() + 1) : name.get().strip();
        w.world = worldKey();
        w.dimension = p.getEntityWorld().getRegistryKey().getValue().toString();
        w.x = p.getBlockPos().getX(); w.y = p.getBlockPos().getY(); w.z = p.getBlockPos().getZ();
        w.created = System.currentTimeMillis();
        store().get().points.add(0, w);
        store().save();
        name.clear();
        status = "Saved " + w.name;
    }

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Waypoints", null, showAll ? "This world" : "All worlds", () -> showAll = !showAll);
        PlayerEntity p = MinecraftClient.getInstance().player;
        int x = body.x() + 8, w = body.w() - 16;
        if (p != null) ui.muted(String.format("You: %d %d %d", p.getBlockPos().getX(), p.getBlockPos().getY(), p.getBlockPos().getZ()), x + 2, body.y());
        else ui.muted("Not in a world", x + 2, body.y());
        ui.input(new Rect(x, body.y() + 12, w - 44, 15), name);
        ui.button(new Rect(x + w - 40, body.y() + 12, 40, 15), "Save", true, this::save);
        Rect list = new Rect(body.x(), body.y() + 32, body.w(), body.h() - 44);
        String key = worldKey();
        List<Waypoint> pts = new ArrayList<>(store().get().points);
        if (!showAll) pts.removeIf(wp -> !wp.world.equals(key));
        if (pts.isEmpty()) AppHeader.empty(ui, list, "No waypoints here", "Stand somewhere and press Save.");
        ui.setClip(list);
        int y = list.y() - scroll.offset();
        for (Waypoint wp : pts) {
            Rect r = new Rect(x, y, w, 28);
            String sub = wp.x + " " + wp.y + " " + wp.z + "  " + wp.dimension.replace("minecraft:", "");
            String dist = null;
            if (p != null && wp.world.equals(key) && wp.dimension.equals(p.getEntityWorld().getRegistryKey().getValue().toString())) {
                double dx = wp.x + 0.5 - p.getX(), dz = wp.z + 0.5 - p.getZ();
                dist = Math.round(Math.sqrt(dx * dx + dz * dz)) + "m " + compass(dx, dz);
            }
            ui.row(r, wp.name, sub, dist, () -> {
                MinecraftClient.getInstance().keyboard.setClipboard(wp.x + " " + wp.y + " " + wp.z);
                status = "Copied coordinates of " + wp.name;
            });
            ui.button(new Rect(r.right() - 14, r.bottom() - 14, 12, 12), "x", () -> { store().get().points.remove(wp); store().save(); });
            y += 31;
        }
        scroll.measure(pts.size() * 31, list.h());
        ui.setClip(a);
        if (status != null) ui.fit(status, x, a.bottom() - 11, w, ui.theme.muted());
    }

    static String compass(double dx, double dz) {
        double deg = (Math.toDegrees(Math.atan2(dx, -dz)) + 360) % 360; // 0 = north (-Z)
        String[] dirs = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        return dirs[(int) Math.round(deg / 45) % 8];
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
}
