package dev.craftphone.ui;

import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Home screen: clock widget, search, paged app grid and dock. Right-click an icon to rearrange it. */
final class HomeScreen {
    private static final int COLS = 4;
    private final PhoneOS os = PhoneOS.get();
    private int page;
    private String menuFor; // app id whose context menu is open

    /** App order for the grid: the saved order first, then any apps it does not mention yet. */
    static List<String> orderedGrid(Settings s) {
        List<String> out = new ArrayList<>();
        for (String id : s.appOrder) if (AppRegistry.byId(id) != null && !out.contains(id) && !s.dock.contains(id)) out.add(id);
        for (AppInfo a : AppRegistry.all()) if (!out.contains(a.id()) && !s.dock.contains(a.id())) out.add(a.id());
        return out;
    }

    void render(Ui ui, Rect area) {
        Theme t = ui.theme;
        Settings s = os.settings();
        int fg = Ui.contrastOn(t.wallpaperTop());

        // Clock widget with real status only.
        Rect clock = new Rect(area.x() + 8, area.y() + 4, area.w() - 16, 44);
        Gfx.round(ui.ctx, clock, 9, Theme.alpha(t.surface(), 0x90));
        LocalDateTime now = LocalDateTime.now();
        String time = now.format(DateTimeFormatter.ofPattern("HH:mm"));
        float clockScale = Math.min(2.2f, (clock.w() - 16) / (float) ui.font.getWidth(time));
        ui.scaled(time, clock.x() + 8, clock.y() + 6, clockScale, t.text());
        ui.muted(now.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)), clock.x() + 9, clock.y() + 30);
        BackendClient b = os.backend();
        int unread = os.notifications().unreadCount();
        String status = unread > 0 ? unread + " new" : switch (b.state()) {
            case ONLINE -> "Online"; case CONNECTING -> "..."; case OFFLINE -> "Offline"; default -> "";
        };
        int dateW = ui.font.getWidth(now.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)));
        if (ui.font.getWidth(status) < clock.w() - dateW - 24) ui.right(status, clock.right() - 8, clock.y() + 30, unread > 0 ? t.accent() : t.muted());

        // Search pill opens global search.
        Rect search = new Rect(area.x() + 8, clock.bottom() + 5, area.w() - 16, 15);
        Gfx.round(ui.ctx, search, 7, ui.hovered(search) ? t.surfaceHover() : Theme.alpha(t.surface(), 0xB0));
        ui.muted("Search", search.x() + 8, search.y() + 4);
        ui.onClick(search, () -> os.open("search"));

        // Dock.
        int cell = (area.w() - 16) / COLS;
        int iconSize = Math.min(28, cell - 8);
        Rect dock = new Rect(area.x() + 6, area.bottom() - iconSize - 12, area.w() - 12, iconSize + 8);
        Gfx.round(ui.ctx, dock, 10, Theme.alpha(t.surface(), 0x80));
        for (int i = 0; i < s.dock.size() && i < COLS; i++) {
            AppInfo info = AppRegistry.byId(s.dock.get(i));
            if (info == null) continue;
            int x = area.x() + 8 + i * cell + (cell - iconSize) / 2;
            drawLaunchable(ui, info, x, dock.y() + 4, iconSize, false);
        }

        // Paged grid.
        int gridTop = search.bottom() + 8;
        int rowH = iconSize + 13;
        int rows = Math.max(1, (dock.y() - 10 - gridTop) / rowH);
        List<String> grid = orderedGrid(s);
        int perPage = rows * COLS;
        int pages = Math.max(1, (grid.size() + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = page * perPage; i < Math.min(grid.size(), (page + 1) * perPage); i++) {
            AppInfo info = AppRegistry.byId(grid.get(i));
            int slot = i - page * perPage;
            int x = area.x() + 8 + (slot % COLS) * cell + (cell - iconSize) / 2;
            int y = gridTop + (slot / COLS) * rowH;
            drawLaunchable(ui, info, x, y, iconSize, true);
            // Labels at 3/4 size so names fit under icons on small phones.
            String label = info.name();
            while (label.length() > 3 && ui.font.getWidth(label) * 0.75f > cell - 2) label = label.substring(0, label.length() - 1);
            if (!label.equals(info.name())) label = label.substring(0, label.length() - 1) + ".";
            ui.scaledCentered(label, x + iconSize / 2, y + iconSize + 3, 0.75f, fg);
        }
        if (pages > 1) {
            int dotsY = dock.y() - 7, total = pages * 8;
            for (int p = 0; p < pages; p++) {
                int dx = area.cx() - total / 2 + p * 8 + 2;
                Gfx.circle(ui.ctx, dx, dotsY, 2, p == page ? fg : Theme.alpha(fg, 0x60));
                int target = p;
                ui.onClick(new Rect(dx - 4, dotsY - 4, 8, 8), () -> page = target);
            }
        }

        if (menuFor != null) renderMenu(ui, area);
    }

    private void drawLaunchable(Ui ui, AppInfo info, int x, int y, int size, boolean inGrid) {
        Rect r = new Rect(x, y, size, size);
        icon(ui, info, x, y, size, ui.hovered(r));
        int badge = os.notifications().unreadFor(info.id());
        if (badge > 0) {
            String b = badge > 9 ? "9+" : String.valueOf(badge);
            int w = Math.max(9, ui.font.getWidth(b) + 4);
            Gfx.round(ui.ctx, x + size - w + 3, y - 3, w, 9, 4, ui.theme.danger());
            ui.text(b, x + size - w + 5, y - 2, 0xFFFFFFFF);
        }
        ui.mark("app:" + info.id(), r);
        ui.onClick(r, () -> {
            if (ui.rightClick) menuFor = info.id();
            else { menuFor = null; os.open(info.id()); }
        });
    }

    /** App icon: rounded tile in the app colour with its glyph. */
    static void icon(Ui ui, AppInfo info, int x, int y, int size, boolean hot) {
        int c = hot ? Theme.mix(info.color(), 0xFFFFFFFF, 0.15f) : info.color();
        int radius = Math.max(4, size / 4);
        Gfx.round(ui.ctx, x, y, size, size, radius, Theme.mix(c, 0xFF000000, 0.25f));
        Gfx.round(ui.ctx, x, y, size, size - 1, radius, c);
        ui.ctx.fillGradient(x + radius, y + 1, x + size - radius, y + size / 2, 0x22FFFFFF, 0x00FFFFFF);
        float scale = size >= 24 ? 1.5f : 1f;
        int gw = Math.round(ui.font.getWidth(info.glyph()) * scale);
        ui.scaled(info.glyph(), x + (size - gw) / 2, y + Math.round((size - 8 * scale) / 2f), scale, Ui.contrastOn(c));
    }

    private void renderMenu(Ui ui, Rect area) {
        AppInfo info = AppRegistry.byId(menuFor);
        if (info == null) { menuFor = null; return; }
        Settings s = os.settings();
        boolean docked = s.dock.contains(info.id());
        Rect panel = new Rect(area.x() + 14, area.cy() - 56, area.w() - 28, 112);
        Gfx.shadow(ui.ctx, panel, 10, 0x50);
        Gfx.round(ui.ctx, panel, 10, ui.theme.surface());
        ui.text(info.name(), panel.x() + 10, panel.y() + 8, ui.theme.text());
        if (info.requirement() != null) ui.muted("Needs: " + info.requirement(), panel.x() + 10, panel.y() + 19);
        Rect b = new Rect(panel.x() + 8, panel.y() + 32, panel.w() - 16, 16);
        if (!docked) {
            ui.button(b, "Move earlier", () -> move(info.id(), -1));
            ui.button(b.offset(0, 19), "Move later", () -> move(info.id(), 1));
        }
        ui.button(b.offset(0, docked ? 0 : 38), docked ? "Remove from dock" : "Add to dock", () -> {
            if (docked) s.dock.remove(info.id());
            else if (s.dock.size() < COLS) s.dock.add(info.id());
            else { s.dock.remove(s.dock.size() - 1); s.dock.add(info.id()); }
            os.saveSettings();
            menuFor = null;
        });
        ui.button(new Rect(b.x(), panel.bottom() - 20, b.w(), 14), "Done", true, () -> menuFor = null);
    }

    private void move(String id, int delta) {
        Settings s = os.settings();
        List<String> order = orderedGrid(s);
        int i = order.indexOf(id), j = i + delta;
        if (i < 0 || j < 0 || j >= order.size()) return;
        order.set(i, order.get(j));
        order.set(j, id);
        s.appOrder = order;
        os.saveSettings();
    }

    void scroll(double amount) { page += amount < 0 ? 1 : -1; if (page < 0) page = 0; }

    boolean back() {
        if (menuFor != null) { menuFor = null; return true; }
        return false;
    }

    boolean keyPressed(KeyInput input) {
        if (input.key() == GLFW.GLFW_KEY_RIGHT) { page++; return true; }
        if (input.key() == GLFW.GLFW_KEY_LEFT) { page = Math.max(0, page - 1); return true; }
        return false;
    }

    /** Typing on the home screen starts a global search. */
    boolean charTyped(CharInput input, Ui ui) {
        if (!input.isValidChar() || input.asString().isBlank()) return true;
        os.open("search", input.asString());
        return true;
    }
}
