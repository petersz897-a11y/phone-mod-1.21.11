package dev.craftphone.ui;

import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.app.Scroll;
import dev.craftphone.hold.Spring;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.PhoneClock;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Home screen: search, paged grid (density from {@link HomeLayout}), dock, folders, clock widget, and an "All apps"
 * list that scrolls. Edit mode (long-press, or right-click > Edit home screen) lets icons be dragged with the mouse:
 * reorder, across pages (hold at the edge), into/out of the dock, onto each other to make folders. An app only
 * launches on a short click released over it, so dragging never opens anything. Keyboard: arrows select, Enter opens,
 * in edit mode Shift+arrows move the selected item; right-click menus offer the same moves.
 */
public final class HomeScreen {
    private static final long LONG_PRESS_MS = 450, EDGE_FLIP_MS = 550, REFLOW_MS = 180;
    private static final int DRAG_START_PX = 4, SWIPE_PX = 25, EDGE_PX = 7;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);

    private enum Kind { GRID, DOCK, FOLDER }
    private record Drop(Kind kind, int index, String target, boolean valid) {}

    /** What the last frame showed, for client game tests (GUI coordinates). */
    public record Frame(int page, int pages, HomeLayout.Metrics metrics, Map<String, Rect> items, Map<String, Rect> dock, Map<String, Rect> folderApps,
                        Map<String, List<String>> labels, Rect grid, Rect dockRect, boolean editMode, boolean allApps, String openFolder,
                        String tooltip, String dragging, List<String> allAppsShown) {}

    private static volatile Frame last;
    public static Frame last() { return last; }

    private final PhoneOS os = PhoneOS.get();
    private int page;
    private String menuFor;
    private boolean editMode, allApps;
    private final Scroll allScroll = new Scroll();
    private String openFolder;
    private final TextInput folderName = new TextInput(24, false).placeholder("Folder name");
    private String selected; // keyboard selection

    // pointer
    private String pressId, pressSource;
    private double pressX, pressY;
    private long pressAt;
    private boolean pressMoved;
    private String dragId, dragSource;
    private double dragX, dragY, grabDX, grabDY;
    private Drop drop, pending;
    private long pendingSince;
    private int gapIndex = -1; // where the dragged item would go back into the grid; kept while hovering a folder target
    private long edgeSince;
    private int edgeDir;
    private final Map<String, Spring[]> pos = new HashMap<>();
    /** Where each app is on the screen now: its icon, or the folder it is in. */
    private final Map<String, Rect> places = new HashMap<>();
    private boolean leaveList; // an app was opened from the "All apps" list, which stays until the app covers it

    // geometry of the last frame
    private Rect gridR = new Rect(0, 0, 0, 0), dockR = new Rect(0, 0, 0, 0), folderPanel;
    private HomeLayout.Metrics metrics = HomeLayout.metrics(100, 100);
    private int gridX0, pages = 1;
    private static final double PAGE_MS = 75;
    private final Spring view = new Spring(1 / PAGE_MS); // the page on the screen; between two pages while it moves
    private double swipe; // how far the mouse has pulled the pages, in GUI pixels
    private boolean swiping;
    private List<HomeLayout.Slot> slots = List.of();
    private List<String> display = List.of(), dockDisplay = List.of();

    private Settings s() { return os.settings(); }

    private HomeLayout.Model model() {
        Settings s = s();
        List<String> ids = new ArrayList<>();
        for (AppInfo a : AppRegistry.all()) ids.add(a.id());
        return HomeLayout.Model.normalise(s.homeItems, s.dock, s.folders, s.folderNames, s.appOrder, ids);
    }

    private void save(HomeLayout.Model m) {
        Settings s = s();
        s.homeItems = new ArrayList<>(m.items);
        s.dock = new ArrayList<>(m.dock);
        s.folders = new LinkedHashMap<>(m.folders);
        s.folderNames = new LinkedHashMap<>(m.names);
        os.saveSettings();
    }

    /** Grid order without folders (kept for callers that want a flat app list). */
    static List<String> orderedGrid(Settings s) {
        List<String> out = new ArrayList<>();
        HomeLayout.Model m = HomeLayout.Model.normalise(s.homeItems, s.dock, s.folders, s.folderNames, s.appOrder,
                AppRegistry.all().stream().map(AppInfo::id).toList());
        for (String id : m.allApps()) if (!m.dock.contains(id)) out.add(id);
        return out;
    }

    // ---------------------------------------------------------------- render
    /** Where an app's icon was drawn last, or null: it opens from there. */
    Rect placeOf(String app) { return places.get(app); }

    /** The app that is between its icon and the whole screen: its icon is not drawn here meanwhile. */
    String flying;
    /** How big that icon would be drawn now, so that the two change over unnoticed. */
    float flyingScale;

    void render(Ui ui, Rect area) {
        if (leaveList && !ui.inert) leaveList = allApps = false;
        places.clear();
        flyingScale = 1;
        if (allApps) { renderAllApps(ui, area); return; }
        Theme t = ui.theme;
        int fg = Ui.contrastOn(t.wallpaperTop());
        HomeLayout.Model m = model();
        TextEditor.Measure fm = s -> ui.font.getWidth(s);
        if (pressId != null && dragId == null && !pressMoved && ui.now - pressAt >= LONG_PRESS_MS && openFolder == null) {
            editMode = true; // long-press: edit mode, and the pressed icon follows the mouse
            startDrag(pressId, pressSource, ui.mouseX, ui.mouseY);
        }

        // Top row: search, and All apps (or Done while editing).
        int top = area.y() + 4;
        Rect search = new Rect(area.x() + 8, top, area.w() - 16 - 38, 14);
        Gfx.push(ui.ctx, search, 1 - 0.04f * ui.press("home:search"));
        Gfx.glass(ui.ctx, search, 7, Theme.mix(Theme.alpha(t.surface(), 0x88), Theme.alpha(t.surfaceHover(), 0xC0), ui.hover("home:search", search)));
        Gfx.round(ui.ctx, search.x() + 6, search.y() + 3.6f, 5.6f, 5.6f, 2.8f, Theme.alpha(fg, 0xB0)); // a magnifying glass
        Gfx.round(ui.ctx, search.x() + 7.1f, search.y() + 4.7f, 3.4f, 3.4f, 1.7f, Theme.alpha(Theme.mix(t.surface(), t.wallpaperTop(), 0.5f), 0xFF));
        Gfx.push(ui.ctx, search.x() + 10.6f, search.y() + 8.4f, 1);
        Gfx.rotate(ui.ctx, 45);
        Gfx.round(ui.ctx, 0f, -0.6f, 3.2f, 1.2f, 0.6f, Theme.alpha(fg, 0xB0));
        Gfx.pop(ui.ctx);
        ui.text("Search", search.x() + 17, search.y() + 3, Theme.alpha(fg, 0xB0));
        Gfx.pop(ui.ctx);
        ui.onClick(search, "home:search", () -> os.open("search"));
        Rect topBtn = new Rect(search.right() + 4, top, 34, 14);
        if (editMode) ui.button(topBtn, "Done", true, this::exitEdit);
        else {
            Gfx.push(ui.ctx, topBtn, 1 - 0.07f * ui.press("home:all"));
            Gfx.glass(ui.ctx, topBtn, 7, Theme.mix(Theme.alpha(t.surface(), 0x88), Theme.alpha(t.surfaceHover(), 0xC0), ui.hover("home:all", topBtn)));
            ui.fit("All", topBtn, fg);
            Gfx.pop(ui.ctx);
            ui.onClick(topBtn, "home:all", () -> { allApps = true; allScroll.toTop(); menuFor = null; });
            ui.mark("All", topBtn);
        }

        // Dock (icons sized like the grid's), page dots, then the grid fills what is left.
        HomeLayout.Metrics pre = HomeLayout.metrics(area.w(), 200);
        int dockIcon = Math.min(Math.min(pre.icon(), 26), (area.w() - 16) / HomeLayout.DOCK_MAX - 3); // a gap between them
        dockR = new Rect(area.x() + 6, area.bottom() - dockIcon - 12, area.w() - 12, dockIcon + 8);
        gridR = new Rect(area.x() + 4, search.bottom() + 4, area.w() - 8, dockR.y() - 10 - (search.bottom() + 4));
        metrics = HomeLayout.metrics(area.w(), gridR.h());
        gridX0 = gridR.x() + (gridR.w() - metrics.cols() * metrics.cellW()) / 2;

        if (dragId != null) updateDrag(ui, m);
        display = new ArrayList<>(m.items);
        display.remove(dragId);
        List<String> shown = new ArrayList<>(display);
        if (dragId != null && gapIndex >= 0) shown.add(Math.min(gapIndex, shown.size()), ""); // the gap where it will land
        slots = HomeLayout.place(shown, metrics.cols(), metrics.rows());
        pages = HomeLayout.pages(slots) + (dragId != null ? 1 : 0); // while dragging, a fresh page at the end can take it
        if (page >= pages) page = pages - 1;
        if (page < 0) page = 0;

        ui.onPointer(gridR, backgroundPointer());
        boolean inert = ui.inert;
        float at = pageShown(ui, area.w());
        Gfx.clip(ui.ctx, new Rect(area.x(), gridR.y() - 3, area.w(), gridR.h() + 7));
        Map<String, Rect> items = new LinkedHashMap<>();
        Map<String, List<String>> labels = new LinkedHashMap<>();
        String tooltip = null;
        Rect tooltipAt = null;
        int idx = 0;
        for (HomeLayout.Slot sl : slots) {
            idx++;
            if (Math.abs(sl.page() - at) >= 1) continue;
            boolean here = sl.page() == page;
            Rect cell = cell(sl);
            ui.inert = inert || !here;
            Gfx.push(ui.ctx, (sl.page() - at) * area.w(), 0, 1);
            tile(ui, m, sl, cell, idx, fg);
            Gfx.pop(ui.ctx);
            if (!here || sl.id().isEmpty()) continue;
            if (HomeLayout.CLOCK.equals(sl.id())) {
                Rect w = cell.inset(2);
                items.put(sl.id(), w);
                places.putIfAbsent("clock", w);
                register(ui, sl.id(), "grid", w);
                continue;
            }
            Rect icon = iconIn(cell);
            String name = HomeLayout.isFolder(sl.id()) ? m.folderName(sl.id()) : AppRegistry.byId(sl.id()).name();
            List<String> lines = label(name, metrics.cellW(), fm);
            items.put(sl.id(), icon);
            if (HomeLayout.isFolder(sl.id())) m.folders.getOrDefault(sl.id(), List.of()).forEach(app -> places.putIfAbsent(app, icon));
            else places.put(sl.id(), icon);
            labels.put(sl.id(), lines);
            boolean full = HomeLayout.complete(lines, name);
            if (dragId == null && menuFor == null && openFolder == null && ((!full && ui.hovered(cell)) || sl.id().equals(selected) && !full)) {
                tooltip = name;
                tooltipAt = icon;
            }
            register(ui, sl.id(), "grid", new Rect(cell.x(), cell.y(), metrics.cellW(), metrics.rowH()));
        }
        ui.inert = inert;
        ui.ctx.disableScissor();
        places.putIfAbsent("search", search);
        if (dragId != null && edgeDir != 0) {
            int ex = edgeDir < 0 ? gridR.x() : gridR.right() - 3;
            ui.ctx.fill(ex, gridR.y(), ex + 3, gridR.bottom(), Theme.alpha(t.accent(), 0x90));
        }

        // Dock.
        boolean dockTarget = drop != null && drop.kind == Kind.DOCK;
        Gfx.glass(ui.ctx, dockR, 12, dockTarget ? Theme.alpha(drop.valid ? t.accent() : t.danger(), 0x70) : Theme.alpha(t.card(), 0x78));
        List<String> dockShown = new ArrayList<>(m.dock);
        dockShown.remove(dragId);
        dockDisplay = new ArrayList<>(dockShown);
        if (dockTarget && drop.valid) dockShown.add(Math.min(drop.index, dockShown.size()), "");
        int dockCell = (dockR.w() - 4) / Math.max(HomeLayout.DOCK_MAX, dockShown.size());
        Map<String, Rect> dockRects = new LinkedHashMap<>();
        for (int i = 0; i < dockShown.size(); i++) {
            String id = dockShown.get(i);
            Rect r = new Rect(dockR.x() + 2 + i * dockCell + (dockCell - dockIcon) / 2, dockR.y() + 4, dockIcon, dockIcon);
            if (id.isEmpty()) { Gfx.round(ui.ctx, r, 6, Theme.alpha(t.accent(), 0x50)); continue; }
            AppInfo info = AppRegistry.byId(id);
            follow(ui, "dock:" + id, r, 0);
            if (id.equals(selected)) Gfx.round(ui.ctx, r.inset(-2), Math.max(4, r.w() / 4) + 2, t.accent());
            drawIcon(ui, "dock:" + id, info, r);
            Gfx.pop(ui.ctx);
            dockRects.put(id, r);
            places.put(id, r);
            if (dragId == null && menuFor == null && ui.hovered(r)) { tooltip = info.name(); tooltipAt = r; } // the dock has no labels
            register(ui, id, "dock", r);
        }

        // Page dots.
        if (pages > 1) {
            int dotsY = dockR.y() - 6, total = pages * 8;
            for (int p = 0; p < pages; p++) {
                int dx = area.cx() - total / 2 + p * 8 + 2;
                float near = Math.max(0, 1 - Math.abs(p - at));
                Gfx.round(ui.ctx, dx - 2 - near * 1.5f, dotsY - 2, 4 + near * 3, 4, 2, Theme.alpha(fg, Math.round(0x60 + 0x9F * near)));
                int target = p;
                ui.onClick(new Rect(dx - 4, dotsY - 4, 8, 8), () -> setPage(target));
            }
        }
        if (editMode && dragId == null && openFolder == null)
            ui.scaledCentered("Drag to move. Drop on an app for a folder.", area.cx(), dockR.y() - 14 - (pages > 1 ? 2 : 0), 0.75f, Theme.alpha(fg, 0xC0));

        Map<String, Rect> folderApps = new LinkedHashMap<>();
        if (openFolder != null) renderFolder(ui, m, area, folderApps);
        if (dragId != null) drawDragged(ui, m);
        if (menuFor != null) renderMenu(ui, area, m);
        if (tooltip != null && flying == null) tooltip(ui, area, tooltipAt, tooltip);
        last = new Frame(page, pages, metrics, items, dockRects, folderApps, labels, gridR, dockR, editMode, false, openFolder, tooltip, dragId, List.of());
    }

    private Rect cell(HomeLayout.Slot sl) {
        return new Rect(gridX0 + sl.col() * metrics.cellW(), gridR.y() + sl.row() * metrics.rowH(), sl.span() * metrics.cellW(), metrics.rowH());
    }

    private Rect iconIn(Rect cell) {
        return new Rect(cell.x() + (cell.w() - metrics.icon()) / 2, cell.y() + 1, metrics.icon(), metrics.icon());
    }

    private static List<String> label(String name, int width, TextEditor.Measure fm) {
        return HomeLayout.wrapLabel(name, (int) Math.ceil((width - 1) / HomeLayout.labelScale(name, width - 1, fm)), fm);
    }

    /** @param shadow a soft one, for names on the wallpaper */
    private static void drawLabel(Ui ui, String name, int width, Rect icon, int color, boolean shadow) {
        TextEditor.Measure fm = s -> ui.font.getWidth(s);
        List<String> lines = label(name, width, fm);
        float scale = HomeLayout.labelScale(name, width - 1, fm);
        if (shadow && Ui.contrastOn(color) != 0xFFFFFFFF) for (int i = 0; i < lines.size(); i++) {
            Gfx.push(ui.ctx, 0.4f, 0.6f, 1);
            ui.scaledCentered(lines.get(i), icon.cx(), icon.bottom() + 2 + i * HomeLayout.LABEL_LINE, scale, 0x90000000);
            Gfx.pop(ui.ctx);
        }
        for (int i = 0; i < lines.size(); i++) ui.scaledCentered(lines.get(i), icon.cx(), icon.bottom() + 2 + i * HomeLayout.LABEL_LINE, scale, color);
    }

    /** The page on the screen, in parts of a page: the pages follow the mouse and then glide to the nearest. */
    private float pageShown(Ui ui, int width) {
        if (!swiping) return ui.glide(view, page, 0.002);
        double pulled = -swipe / width;
        if (page + pulled < 0 || page + pulled > pages - 1) pulled /= 3; // there is nothing beyond the last one
        view.snap(page + Math.max(-1, Math.min(1, pulled)));
        ui.stir();
        return (float) view.now();
    }

    /** One thing of the grid with its label. */
    private void tile(Ui ui, HomeLayout.Model m, HomeLayout.Slot sl, Rect cell, int number, int fg) {
        Theme t = ui.theme;
        if (sl.id().isEmpty()) { Gfx.round(ui.ctx, cell.inset(3), 6, Theme.alpha(t.accent(), 0x40)); return; } // where the dragged one would land
        if (HomeLayout.CLOCK.equals(sl.id())) {
            Rect w = cell.inset(2);
            follow(ui, sl.id(), w, 0);
            Gfx.push(ui.ctx, w, 1 - 0.04f * ui.press("grid:" + sl.id()));
            clockWidget(ui, w, t);
            Gfx.pop(ui.ctx);
            Gfx.pop(ui.ctx);
            return;
        }
        boolean wiggling = editMode && !s().reducedMotion;
        if (wiggling) ui.stir();
        Rect icon = iconIn(cell);
        follow(ui, sl.id(), icon, wiggling ? (float) Math.sin(ui.now / 95.0 + number * 1.7) * 0.7f : 0);
        boolean target = drop != null && drop.kind == Kind.FOLDER && sl.id().equals(drop.target);
        if (target) Gfx.round(ui.ctx, icon.inset(-3), Math.max(5, icon.w() / 4 + 3), Theme.alpha(t.accent(), 0xC0));
        else if (sl.id().equals(selected)) Gfx.round(ui.ctx, icon.inset(-2), Math.max(4, icon.w() / 4) + 2, t.accent());
        String name;
        if (HomeLayout.isFolder(sl.id())) {
            lift(ui, "grid:" + sl.id(), icon);
            folderTile(ui, m, sl.id(), icon, target);
            Gfx.pop(ui.ctx);
            name = m.folderName(sl.id());
        } else {
            AppInfo info = AppRegistry.byId(sl.id());
            drawIcon(ui, "grid:" + sl.id(), info, icon);
            name = info.name();
        }
        drawLabel(ui, name, metrics.cellW(), icon, fg, true);
        Gfx.pop(ui.ctx);
    }

    /** What is drawn at its place from here to {@link Gfx#pop} glides there from where it was (at once with reduced motion). */
    private void follow(Ui ui, String id, Rect place, float up) {
        Spring[] p = pos.computeIfAbsent(id, k -> new Spring[]{new Spring(1 / PAGE_MS, place.x()), new Spring(1 / PAGE_MS, place.y())});
        Gfx.push(ui.ctx, ui.glide(p[0], place.x(), 0.03) - place.x(), ui.glide(p[1], place.y(), 0.03) - place.y() + up, 1);
    }

    /** What is drawn from here to {@link Gfx#pop} rises a little under the mouse, and gives way when it is pressed. */
    private float lift(Ui ui, String key, Rect r) {
        float scale = 1 + 0.07f * (dragId == null ? ui.hover(key, r) : 0) - 0.16f * ui.press(key);
        Gfx.push(ui.ctx, r, scale);
        return scale;
    }

    private void setPage(int p) {
        p = Math.max(0, Math.min(pages - 1, p));
        page = p;
        pos.clear();
        selected = null;
    }

    private void exitEdit() { editMode = false; menuFor = null; dragId = null; drop = null; }

    // ---------------------------------------------------------------- drawing pieces
    /** @param key the one {@link #register} gives to clicks on it */
    private void drawIcon(Ui ui, String key, AppInfo info, Rect r) {
        float scale = lift(ui, key, r);
        if (info.id().equals(flying)) { flyingScale = scale; Gfx.pop(ui.ctx); return; }
        Gfx.iconShadow(ui.ctx, r.x(), r.y(), r.w());
        icon(ui, info, r.x(), r.y(), r.w());
        int badge = os.notifications().unreadFor(info.id());
        if (badge > 0) {
            String b = badge > 9 ? "9+" : String.valueOf(badge);
            int w = Math.max(9, ui.font.getWidth(b) + 4);
            Gfx.round(ui.ctx, r.right() - w + 3, r.y() - 3, w, 9, 4, ui.theme.danger());
            ui.text(b, r.right() - w + 5, r.y() - 2, 0xFFFFFFFF);
        }
        Gfx.pop(ui.ctx);
    }

    /** App icon: rounded tile in the app colour with its glyph. */
    static void icon(Ui ui, AppInfo info, int x, int y, int size) {
        if (!Gfx.appIcon(ui.ctx, info.id(), x, y, size, 0xFFFFFFFF)) Gfx.round(ui.ctx, x, y, size, size, size / 4, info.color());
    }

    private void folderTile(Ui ui, HomeLayout.Model m, String id, Rect r, boolean target) {
        Gfx.glass(ui.ctx, r, Math.max(4, r.w() / 4), Theme.alpha(ui.theme.surface(), target ? 0xE0 : 0x90));
        List<String> apps = m.folders.getOrDefault(id, List.of());
        int mini = Math.max(5, (r.w() - 6) / 2 - 1);
        for (int i = 0; i < Math.min(4, apps.size()); i++) {
            AppInfo a = AppRegistry.byId(apps.get(i));
            int x = r.x() + 3 + (i % 2) * (mini + 2), y = r.y() + 3 + (i / 2) * (mini + 2);
            icon(ui, a, x, y, mini);
        }
    }

    /** The time, large and straight on the wallpaper, with the date and what is new under it. */
    private void clockWidget(Ui ui, Rect w, Theme t) {
        int fg = Ui.contrastOn(t.wallpaperTop());
        LocalDateTime now = LocalDateTime.now();
        String time = PhoneClock.time(now), date = now.format(DATE);
        float scale = Math.min(Math.max(8, Math.min(30, w.h() - 15)) / 8f, (w.w() * 0.8f) / ui.font.getWidth(time));
        int y = w.y() + Math.max(1, Math.round((w.h() - 8 * scale - 12) / 2));
        ui.scaled(time, w.x() + 5, y, scale, fg);
        int unread = os.notifications().unreadCount();
        BackendClient b = os.backend();
        String status = unread > 0 ? unread + " new" : switch (b.state()) { case ONLINE -> friendsOnline(); case CONNECTING -> "..."; case OFFLINE -> "Offline"; default -> ""; };
        int ty = Math.min(w.bottom() - 9, y + 3 + Math.round(8 * scale));
        ui.text(date, w.x() + 6, ty, Theme.alpha(fg, 0xC8));
        if (ui.font.getWidth(status) < w.w() - ui.font.getWidth(date) - 22) ui.right(status, w.right() - 6, ty, unread > 0 ? Theme.mix(t.accent(), fg, 0.35f) : Theme.alpha(fg, 0xA0));
    }

    private static String friendsOnline() {
        int n = dev.craftphone.apps.FriendsApp.online();
        return n == 0 ? "Online" : n == 1 ? "1 friend on" : n + " friends on";
    }

    private void drawDragged(Ui ui, HomeLayout.Model m) {
        int size = Math.round(metrics.icon() * 1.12f), left = (int) Math.floor(dragX - grabDX), top = (int) Math.floor(dragY - grabDY);
        Rect r = new Rect(left, top, size, size);
        Gfx.push(ui.ctx, (float) (dragX - grabDX - left), (float) (dragY - grabDY - top), 1);
        if (HomeLayout.CLOCK.equals(dragId)) { r = new Rect(r.x(), r.y(), metrics.cols() * metrics.cellW() - 4, metrics.rowH() - 4); }
        Gfx.shadow(ui.ctx, r, 8, 0x50);
        if (HomeLayout.CLOCK.equals(dragId)) clockWidget(ui, r, ui.theme);
        else if (HomeLayout.isFolder(dragId)) folderTile(ui, m, dragId, r, false);
        else icon(ui, AppRegistry.byId(dragId), r.x(), r.y(), r.w());
        if (drop != null && !drop.valid) ui.centered("x", r.right(), r.y() - 4, ui.theme.danger());
        Gfx.pop(ui.ctx);
    }

    private static void tooltip(Ui ui, Rect area, Rect at, String text) {
        int w = ui.font.getWidth(text) + 8;
        int x = Math.max(area.x() + 2, Math.min(area.right() - w - 2, at.cx() - w / 2));
        int y = at.y() - 13 < area.y() ? at.bottom() + 2 : at.y() - 13;
        float shown = ui.ease("tooltip:" + text, 0.1f, 1); // not from nothing: text that is almost clear is drawn solid
        Gfx.round(ui.ctx, x, y, w, 12, 4, Theme.alpha(0x101418, Math.round(0xF0 * shown)));
        ui.text(text, x + 4, y + 2, Theme.alpha(0xFFFFFF, Math.round(0xFF * shown)));
    }

    // ---------------------------------------------------------------- pointer handling
    private void register(Ui ui, String id, String source, Rect r) {
        if (!HomeLayout.CLOCK.equals(id) && !HomeLayout.isFolder(id)) ui.mark("app:" + id, r);
        ui.onClick(r, () -> { if (ui.rightClick) { menuFor = id; selected = id; } }); // right-click menu (left clicks go to the pointer)
        ui.onPointer(r, ("grid".equals(source) || "dock".equals(source) ? source : "folder") + ":" + id, new Ui.Pointer() {
            @Override public void press(double x, double y) {
                menuFor = null;
                pressId = id; pressSource = source; pressX = x; pressY = y; pressAt = System.currentTimeMillis(); pressMoved = false;
                grabDX = x - r.x(); grabDY = y - r.y();
            }
            @Override public void drag(double x, double y) {
                if (dragId == null && Math.hypot(x - pressX, y - pressY) > DRAG_START_PX) {
                    pressMoved = true;
                    if (editMode) startDrag(id, source, x, y);
                }
                if (dragId != null) { dragX = x; dragY = y; }
                else if (pressMoved && openFolder == null) pull(x);
            }
            @Override public void release(double x, double y) {
                swiping = false;
                if (dragId != null) finishDrag();
                else if (!pressMoved && pressId != null && r.contains(x, y)) activate(id);
                else if (pressMoved && !editMode && Math.abs(x - pressX) > SWIPE_PX) setPage(page + (x < pressX ? 1 : -1));
                pressId = null;
            }
        });
    }

    private Ui.Pointer backgroundPointer() {
        return new Ui.Pointer() {
            @Override public void press(double x, double y) { pressX = x; pressY = y; menuFor = null; }
            @Override public void drag(double x, double y) { if (swiping || Math.abs(x - pressX) > DRAG_START_PX) pull(x); }
            @Override public void release(double x, double y) {
                swiping = false;
                if (Math.abs(x - pressX) > SWIPE_PX) setPage(page + (x < pressX ? 1 : -1)); // swipe
                else if (editMode && Math.hypot(x - pressX, y - pressY) < DRAG_START_PX) exitEdit(); // tap on empty space
            }
        };
    }

    /** The pages come along with the mouse. */
    private void pull(double x) {
        swiping = true;
        swipe = x - pressX;
    }

    private void startDrag(String id, String source, double x, double y) {
        swiping = false;
        dragId = id;
        dragSource = source;
        gapIndex = "grid".equals(source) ? model().items.indexOf(id) : -1;
        dragX = x;
        dragY = y;
        selected = null;
        pressId = null;
    }

    private void activate(String id) {
        if (HomeLayout.isFolder(id)) { openFolder = id; folderName.set(model().folderName(id)); return; }
        if (editMode) { selected = id; return; } // editing: clicks select, never launch
        if (HomeLayout.CLOCK.equals(id)) { os.open("clock"); return; }
        menuFor = null;
        os.open(id);
    }

    /** Works out where the dragged item would land (stable: measured against the layout without the gap). */
    private void updateDrag(Ui ui, HomeLayout.Model m) {
        double x = dragX, y = dragY;
        if (openFolder != null && folderPanel != null && !folderPanel.contains(x, y)) openFolder = null; // dragged out of the folder
        boolean app = !HomeLayout.CLOCK.equals(dragId) && !HomeLayout.isFolder(dragId);
        // Hold at the left/right edge to change page.
        int dir = y >= gridR.y() && y < gridR.bottom() ? (x < gridR.x() + EDGE_PX ? -1 : x > gridR.right() - EDGE_PX ? 1 : 0) : 0;
        if (dir == -1 && page == 0) dir = 0;
        if (dir != edgeDir) { edgeDir = dir; edgeSince = ui.now; }
        else if (dir != 0 && ui.now - edgeSince > EDGE_FLIP_MS) { setPage(page + dir); edgeSince = ui.now; }

        if (openFolder != null) { drop = null; return; }
        if (dockR.contains(x, y)) {
            List<String> without = new ArrayList<>(m.dock);
            without.remove(dragId);
            int cellW = (dockR.w() - 4) / HomeLayout.DOCK_MAX;
            int i = (int) Math.max(0, Math.min(without.size(), Math.round((x - dockR.x() - 2) / (double) cellW)));
            boolean valid = app && (m.dock.contains(dragId) || m.dock.size() < HomeLayout.DOCK_MAX);
            drop = new Drop(Kind.DOCK, i, null, valid);
            return;
        }
        if (!gridR.contains(x, y)) { drop = null; return; }
        settle(gridDrop(m, x, y, app), ui.now);
    }

    /** Reflowing the grid waits until the mouse rests on a new spot, so passing over icons doesn't shuffle them. */
    private void settle(Drop cand, long now) {
        if (cand.kind == Kind.GRID && drop != null && drop.kind == Kind.GRID && cand.index != drop.index) {
            if (!cand.equals(pending)) { pending = cand; pendingSince = now; return; }
            if (now - pendingSince < REFLOW_MS) return;
        }
        drop = cand;
        pending = null;
        if (cand.kind == Kind.GRID) gapIndex = cand.index;
    }

    /** Decided from what the last frame drew (with the gap), so the drop always matches what is under the mouse. */
    private Drop gridDrop(HomeLayout.Model m, double x, double y, boolean app) {
        List<String> base = new ArrayList<>(m.items);
        base.remove(dragId);
        int gap = gapIndex;
        int lastOnPage = -1;
        for (HomeLayout.Slot sl : slots) {
            if (sl.page() != page) continue;
            int at = sl.id().isEmpty() ? gap : sl.id().equals(dragId) ? m.items.indexOf(dragId) : base.indexOf(sl.id());
            if (at < 0) continue;
            lastOnPage = Math.max(lastOnPage, at);
            Rect c = cell(sl);
            if (!c.contains(x, y)) continue;
            if (sl.id().isEmpty() || sl.id().equals(dragId)) return new Drop(Kind.GRID, at, null, true); // over the gap or its own place: stays
            Rect iconR = iconIn(c);
            Rect core = iconR.inset(Math.max(2, metrics.icon() / 5));
            if (app && !HomeLayout.CLOCK.equals(sl.id()) && core.contains(x, y)) return new Drop(Kind.FOLDER, at, sl.id(), true);
            return new Drop(Kind.GRID, at, null, true); // takes this cell; the item there moves along
        }
        return new Drop(Kind.GRID, lastOnPage >= 0 ? Math.min(base.size(), lastOnPage + 1) : base.size(), null, true); // after the page's items, or a fresh page
    }

    private void finishDrag() {
        HomeLayout.Model m = model();
        Drop d = drop;
        String id = dragId;
        dragId = null;
        drop = null;
        pending = null;
        gapIndex = -1;
        edgeDir = 0;
        for (String key : List.of(id, "dock:" + id)) // it glides from the mouse to its place, or back where it was
            pos.put(key, new Spring[]{new Spring(1 / PAGE_MS, dragX - grabDX), new Spring(1 / PAGE_MS, dragY - grabDY)});
        if (d == null || !d.valid) return;
        boolean changed = switch (d.kind) {
            case DOCK -> m.toDock(id, adjust(m.dock, id, d.index));
            case FOLDER -> m.merge(id, d.target);
            case GRID -> m.moveTo(id, adjust(m.items, id, d.index));
        };
        if (changed) save(m);
    }

    /** Converts an index in the list without the dragged item into an index in the list as it is. */
    private static int adjust(List<String> list, String id, int index) {
        int old = list.indexOf(id);
        return old >= 0 && index >= old ? index + 1 : index;
    }

    // ---------------------------------------------------------------- folder
    private void renderFolder(Ui ui, HomeLayout.Model m, Rect area, Map<String, Rect> appsOut) {
        List<String> apps = m.folders.get(openFolder);
        if (apps == null) { openFolder = null; return; }
        Theme t = ui.theme;
        float shown = ui.ease("open:" + openFolder, 0, 1);
        ui.ctx.fill(area.x(), area.y(), area.right(), area.bottom(), Math.round(0x90 * shown) << 24); // dim the home screen behind
        ui.onClick(area, () -> { openFolder = null; ui.focus(null); }); // tap outside closes
        int cols = 3, cw = Math.max(metrics.cellW(), 34);
        int rows = (apps.size() + cols - 1) / cols;
        int pw = Math.min(area.w() - 12, cols * cw + 16), ph = 34 + rows * metrics.rowH() + 6;
        folderPanel = new Rect(area.cx() - pw / 2, Math.max(area.y() + 20, area.cy() - ph / 2), pw, ph);
        Gfx.push(ui.ctx, folderPanel, 0.8f + 0.2f * shown);
        Gfx.shadow(ui.ctx, folderPanel, 10, 0x50);
        Gfx.glass(ui.ctx, folderPanel, 12, t.surface());
        ui.onClick(folderPanel, () -> {}); // swallow clicks inside the panel
        Rect nameR = new Rect(folderPanel.x() + 8, folderPanel.y() + 7, pw - 16, 15);
        ui.input(nameR, folderName);
        if (!folderName.get().equals(m.folderName(openFolder)) && !(folderName.isEmpty() && !m.names.containsKey(openFolder))) {
            m.rename(openFolder, folderName.get());
            save(m);
        }
        int x0 = folderPanel.x() + (pw - cols * cw) / 2, y0 = folderPanel.y() + 28;
        for (int i = 0; i < apps.size(); i++) {
            String id = apps.get(i);
            if (id.equals(dragId)) continue;
            AppInfo info = AppRegistry.byId(id);
            Rect cell = new Rect(x0 + (i % cols) * cw, y0 + (i / cols) * metrics.rowH(), cw, metrics.rowH());
            Rect icon = iconIn(cell);
            drawIcon(ui, "folder:" + id, info, icon);
            drawLabel(ui, info.name(), cw, icon, t.text(), false);
            appsOut.put(id, icon);
            places.put(id, icon);
            register(ui, id, openFolder, cell);
        }
        Gfx.pop(ui.ctx);
    }

    // ---------------------------------------------------------------- all apps (scrolling list)
    private void renderAllApps(Ui ui, Rect area) {
        Theme t = ui.theme;
        int fg = Ui.contrastOn(t.wallpaperTop());
        Gfx.push(ui.ctx, 0, (1 - ui.ease("open:all", 0, 1)) * area.h() * 0.2f, 1); // comes up from below
        Rect back = new Rect(area.x() + 4, area.y() + 3, 16, 16);
        Gfx.symbol(ui.ctx, "<", back.cx(), back.cy(), 12, fg);
        ui.onClick(back, () -> allApps = false);
        ui.text("All apps", back.right() + 4, area.y() + 7, fg);
        Rect list = new Rect(area.x() + 6, area.y() + 22, area.w() - 12, area.h() - 24);
        List<AppInfo> apps = new ArrayList<>(AppRegistry.all());
        apps.sort(Comparator.comparing(a -> a.name().toLowerCase(Locale.ROOT)));
        ui.scrollClip(list, allScroll);
        List<String> shown = new ArrayList<>();
        int y = list.y() - allScroll.offset();
        for (AppInfo a : apps) {
            Rect row = new Rect(list.x(), y, list.w(), 20);
            if (row.bottom() > list.y() && row.y() < list.bottom()) {
                Gfx.push(ui.ctx, row, 1 - 0.03f * ui.press("all:" + a.id()));
                Gfx.round(ui.ctx, row, 8, Theme.mix(Theme.alpha(t.surface(), 0xA0), t.surfaceHover(), ui.hover("all:" + a.id(), row)));
                icon(ui, a, row.x() + 3, row.y() + 2, 16);
                places.put(a.id(), new Rect(row.x() + 3, row.y() + 2, 16, 16));
                ui.text(ui.trim(a.name(), row.w() - 26), row.x() + 23, row.y() + 6, t.text());
                Gfx.pop(ui.ctx);
                ui.onClick(row, "all:" + a.id(), () -> { leaveList = true; os.open(a.id()); });
                if (row.y() >= list.y() && row.bottom() <= list.bottom()) shown.add(a.id());
            }
            y += 22;
        }
        allScroll.measure(apps.size() * 22, list.h());
        ui.setClip(area);
        Gfx.pop(ui.ctx);
        last = new Frame(page, pages, metrics, Map.of(), Map.of(), Map.of(), Map.of(), gridR, dockR, editMode, true, null, null, null, shown);
    }

    // ---------------------------------------------------------------- menu
    private void renderMenu(Ui ui, Rect area, HomeLayout.Model m) {
        String id = menuFor;
        String where = m.locate(id);
        if (where == null && !m.items.contains(id)) { menuFor = null; return; }
        boolean isApp = !HomeLayout.CLOCK.equals(id) && !HomeLayout.isFolder(id);
        String title = HomeLayout.CLOCK.equals(id) ? "Clock widget" : HomeLayout.isFolder(id) ? m.folderName(id) : AppRegistry.byId(id).name();
        List<String[]> opts = new ArrayList<>();
        if (!editMode) opts.add(new String[]{"edit", "Edit home screen"});
        if (m.items.contains(id)) { opts.add(new String[]{"earlier", "Move earlier"}); opts.add(new String[]{"later", "Move later"}); }
        if (isApp && "dock".equals(where)) opts.add(new String[]{"undock", "Remove from dock"});
        else if (isApp && m.dock.size() < HomeLayout.DOCK_MAX) opts.add(new String[]{"dock", "Add to dock"});
        if (isApp && where != null && HomeLayout.isFolder(where)) opts.add(new String[]{"unfolder", "Remove from folder"});
        Rect panel = new Rect(area.x() + 14, area.cy() - (opts.size() * 19 + 46) / 2, area.w() - 28, opts.size() * 19 + 46);
        Gfx.push(ui.ctx, panel, 0.88f + 0.12f * ui.ease("open:menu", 0, 1));
        Gfx.shadow(ui.ctx, panel, 10, 0x50);
        Gfx.glass(ui.ctx, panel, 10, ui.theme.surface());
        ui.onClick(panel, () -> {});
        ui.text(ui.trim(title, panel.w() - 20), panel.x() + 10, panel.y() + 8, ui.theme.text());
        Rect b = new Rect(panel.x() + 8, panel.y() + 22, panel.w() - 16, 16);
        for (String[] o : opts) {
            ui.button(b, o[1], () -> menuAction(o[0], id));
            b = b.offset(0, 19);
        }
        ui.button(new Rect(b.x(), panel.bottom() - 20, b.w(), 14), "Done", true, () -> menuFor = null);
        Gfx.pop(ui.ctx);
    }

    private void menuAction(String action, String id) {
        HomeLayout.Model m = model();
        switch (action) {
            case "edit" -> { editMode = true; menuFor = null; selected = id; return; }
            case "earlier", "later" -> { int i = m.items.indexOf(id); int j = i + ("earlier".equals(action) ? -1 : 1); if (i >= 0 && j >= 0 && j < m.items.size()) m.moveTo(id, j > i ? j + 1 : j); }
            case "dock" -> m.toDock(id, m.dock.size());
            case "undock", "unfolder" -> m.moveTo(id, m.items.size());
            default -> { }
        }
        save(m);
        menuFor = null;
    }

    // ---------------------------------------------------------------- input
    void scroll(double amount) {
        if (allApps) { allScroll.scroll(amount); return; }
        if (openFolder != null) return;
        setPage(page + (amount < 0 ? 1 : -1));
    }

    boolean back() {
        if (menuFor != null) { menuFor = null; return true; }
        if (openFolder != null) { openFolder = null; return true; }
        if (dragId != null) { dragId = null; drop = null; gapIndex = -1; return true; }
        if (editMode) { exitEdit(); return true; }
        if (allApps) { allApps = false; return true; }
        return false;
    }

    /** Arrows select (crossing pages at the edges), Enter opens; in edit mode Shift+arrows move the selected item. */
    boolean keyPressed(KeyInput input) {
        if (allApps || openFolder != null) return false;
        int key = input.key();
        boolean move = editMode && (input.hasShift() || Ui.shiftDown());
        List<HomeLayout.Slot> onPage = slots.stream().filter(sl -> sl.page() == page && !sl.id().isEmpty()).toList();
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { if (selected != null) activate(selected); return selected != null; }
        int step = switch (key) {
            case GLFW.GLFW_KEY_RIGHT -> 1;
            case GLFW.GLFW_KEY_LEFT -> -1;
            case GLFW.GLFW_KEY_DOWN -> metrics.cols();
            case GLFW.GLFW_KEY_UP -> -metrics.cols();
            default -> 0;
        };
        if (step == 0) return false;
        if (move && selected != null) {
            HomeLayout.Model m = model();
            int i = m.items.indexOf(selected);
            if (i < 0) return true;
            int j = Math.max(0, Math.min(m.items.size() - 1, i + step));
            m.moveTo(selected, j > i ? j + 1 : j);
            save(m);
            return true;
        }
        if (onPage.isEmpty()) return true;
        int at = -1;
        for (int i = 0; i < onPage.size(); i++) if (onPage.get(i).id().equals(selected)) at = i;
        if (at < 0) { selected = onPage.get(step > 0 ? 0 : onPage.size() - 1).id(); return true; }
        int next = at + (Math.abs(step) == 1 ? step : step / Math.max(1, Math.abs(step)) * Math.min(Math.abs(step), onPage.size()));
        if (next >= onPage.size() && Math.abs(step) == 1 && page + 1 < pages) { setPage(page + 1); return true; }
        if (next < 0 && Math.abs(step) == 1 && page > 0) { setPage(page - 1); return true; }
        selected = onPage.get(Math.max(0, Math.min(onPage.size() - 1, next))).id();
        return true;
    }

    /** Typing on the home screen starts a global search. */
    boolean charTyped(CharInput input, Ui ui) {
        if (!input.isValidChar() || input.asString().isBlank()) return true;
        os.open("search", input.asString());
        return true;
    }
}
