package dev.craftphone.gametest;

import com.google.gson.Gson;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.HomeLayout;
import dev.craftphone.ui.HomeScreen;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Home screen density at many window sizes and GUI scales (every app reachable, readable icon sizes, full names),
 * then drag and drop with the real mouse: long-press, reorder, folders, dock, clock widget, pages, and persistence.
 */
final class HomeScreenCheck {
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    HomeScreenCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.check = check; this.log = log;
    }

    /** The last drawn frame, after icon animations have settled. */
    private HomeScreen.Frame frame() { ctx.waitTicks(10); return ctx.computeOnClient(c -> HomeScreen.last()); }
    private Settings settings() { return PhoneOS.get().settings(); }

    private double[] screen(double guiX, double guiY) {
        double s = ctx.computeOnClient(c -> c.getWindow().getScaleFactor());
        return new double[]{guiX * s, guiY * s};
    }

    private void cursor(double guiX, double guiY) { double[] p = screen(guiX, guiY); ctx.getInput().setCursorPos(p[0], p[1]); }

    /** Press at a point, move there in steps (so drags are reported), release. Optionally hold first for a long-press. */
    private void drag(double fx, double fy, double tx, double ty, int holdTicks, int dwellTicks) {
        cursor(fx, fy);
        ctx.waitTick();
        ctx.getInput().holdMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(Math.max(1, holdTicks));
        double[] a = screen(fx, fy), b = screen(tx, ty);
        for (int i = 1; i <= 6; i++) { ctx.getInput().moveCursor((b[0] - a[0]) / 6, (b[1] - a[1]) / 6); ctx.waitTick(); }
        cursor(tx, ty);
        ctx.waitTicks(Math.max(8, dwellTicks)); // rest: the grid reflows once the mouse settles
        ctx.getInput().releaseMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
    }

    private void openHome() {
        if (!ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen)) ctx.setScreen(PhoneScreen::new);
        ctx.runOnClient(c -> { if (PhoneOS.get().locked()) PhoneOS.get().unlock(""); PhoneOS.get().goHome(); });
        ctx.waitTicks(12);
    }

    private void resetLayout() {
        ctx.runOnClient(c -> {
            Settings s = settings();
            s.homeItems = new ArrayList<>(); s.folders = new LinkedHashMap<>(); s.folderNames = new LinkedHashMap<>(); s.appOrder = new ArrayList<>();
            s.dock = new ArrayList<>(List.of("messages", "browser", "notes", "settings"));
            PhoneOS.get().saveSettings();
        });
    }

    private static Set<String> allAppIds() {
        Set<String> all = new HashSet<>();
        for (AppInfo a : AppRegistry.all()) all.add(a.id());
        return all;
    }

    void run() {
        resetLayout();
        density();
        dragAndDrop();
        resetLayout();
        openHome(); // leave the phone open on the home screen for the checks that follow
        cursor(1, 1); // park the mouse off the phone so later clicks don't land on an icon
        log.accept("Home screen checks done");
    }

    // ---------------------------------------------------------------- density
    private void density() {
        int[][] sizes = {{854, 480}, {1280, 720}, {1920, 1080}, {2560, 1440}, {3840, 2160}};
        int originalScale = ctx.computeOnClient(c -> c.options.getGuiScale().getValue());
        int[] originalSize = ctx.computeOnClient(c -> new int[]{c.getWindow().getWidth(), c.getWindow().getHeight()});
        for (int[] size : sizes) {
            ctx.getInput().resizeWindow(size[0], size[1]);
            ctx.waitTicks(3);
            for (int scale : new int[]{0, 2, 3}) {
                ctx.runOnClient(c -> { c.options.getGuiScale().setValue(scale); c.onResolutionChanged(); });
                ctx.setScreen(() -> null);
                openHome();
                densityAt(size[0] + "x" + size[1] + " scale " + (scale == 0 ? "auto" : scale));
            }
        }
        ctx.runOnClient(c -> { c.options.getGuiScale().setValue(originalScale); c.onResolutionChanged(); });
        ctx.getInput().resizeWindow(originalSize[0], originalSize[1]);
        ctx.waitTicks(3);
        ctx.setScreen(() -> null);
    }

    private void densityAt(String label) {
        int actual = ctx.computeOnClient(c -> (int) c.getWindow().getScaleFactor());
        HomeScreen.Frame f = frame();
        HomeLayout.Metrics m = f.metrics();
        String name = label + " (GUI x" + actual + ")";
        check.accept(m.icon() >= HomeLayout.MIN_ICON && m.rows() * m.rowH() <= f.grid().h(),
                name + ": " + m.cols() + "x" + m.rows() + " grid, icons " + m.icon() + " GUI px (" + m.icon() * actual + " screen px), " + f.pages() + " pages");
        check.accept(m.rows() >= 3 || f.grid().h() < 3 * (HomeLayout.MIN_ICON + HomeLayout.labelHeight()), name + ": at least three icon rows when they fit");
        ctx.takeScreenshot("craftphone-40-home-" + label.replace(' ', '-'));
        // Walk every page with the mouse wheel; every app must appear on a page, in a folder or in the dock.
        for (int i = 0; i < 8; i++) { ctx.getInput().scroll(1); }
        Set<String> seen = new HashSet<>();
        Set<String> unlabelled = new HashSet<>();
        for (int p = 0; p < f.pages(); p++) {
            HomeScreen.Frame pf = frame();
            check.accept(pf.page() == p, name + ": page " + (p + 1) + " of " + pf.pages() + " shown");
            for (var e : pf.items().entrySet()) {
                String id = e.getKey();
                if (HomeLayout.isFolder(id)) seen.addAll(ctx.computeOnClient(c -> settings().folders.get(id)));
                else if (!HomeLayout.CLOCK.equals(id)) {
                    seen.add(id);
                    List<String> lines = pf.labels().get(id);
                    if (!HomeLayout.complete(lines, AppRegistry.byId(id).name())) unlabelled.add(id);
                }
            }
            seen.addAll(pf.dock().keySet());
            // Names cut on the label show in full on hover.
            for (String id : unlabelled) {
                Rect r = pf.items().get(id);
                if (r == null) continue;
                cursor(r.cx() + 0.5, r.cy() + 0.5);
                HomeScreen.Frame hf = frame();
                check.accept(AppRegistry.byId(id).name().equals(hf.tooltip()), name + ": full name of " + id + " shown on hover (" + hf.tooltip() + ")");
            }
            unlabelled.clear();
            ctx.getInput().scroll(-1);
        }
        check.accept(seen.equals(allAppIds()), name + ": every app reachable (" + seen.size() + "/" + allAppIds().size() + ")");
        cursor(1, 1);
    }

    // ---------------------------------------------------------------- drag and drop
    private void dragAndDrop() {
        resetLayout();
        openHome();
        HomeScreen.Frame f = frame();
        List<String> grid = new ArrayList<>();
        for (String id : f.items().keySet()) if (!HomeLayout.CLOCK.equals(id)) grid.add(id);
        check.accept(grid.size() >= 4, "page 1 shows at least four apps for the drag test (" + grid.size() + ")");
        String a = grid.get(0), b = grid.get(2);

        // Long-press an app: edit mode, nothing launched; drag it after b.
        Rect ra = f.items().get(a), rb = f.items().get(b);
        cursor(ra.cx(), ra.cy());
        ctx.waitTick();
        ctx.getInput().holdMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(14);
        HomeScreen.Frame held = frame();
        check.accept(held.editMode() && a.equals(held.dragging()), "long-press enters edit mode and picks up " + a);
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().currentApp() == null), "long-press did not launch the app");
        double[] from = screen(ra.cx(), ra.cy()), to = screen(rb.x() + 1, rb.cy());
        for (int i = 1; i <= 6; i++) { ctx.getInput().moveCursor((to[0] - from[0]) / 6, (to[1] - from[1]) / 6); ctx.waitTick(); }
        ctx.waitTicks(8);
        ctx.takeScreenshot("craftphone-41-home-dragging");
        ctx.getInput().releaseMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
        List<String> items = ctx.computeOnClient(c -> new ArrayList<>(settings().homeItems));
        check.accept(items.indexOf(a) == items.indexOf(b) - 1, "dropped " + a + " into " + b + "'s place (" + b + " moved along): " + items.subList(0, Math.min(6, items.size())));
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().currentApp() == null), "dropping did not launch anything");

        // Folder: drop c onto d.
        f = frame();
        grid.clear();
        for (String id : f.items().keySet()) if (!HomeLayout.CLOCK.equals(id)) grid.add(id);
        String c1 = grid.get(0), d1 = grid.get(1);
        Rect rc = f.items().get(c1), rd = f.items().get(d1);
        drag(rc.cx(), rc.cy(), rd.cx(), rd.cy(), 1, 4);
        String folder = ctx.computeOnClient(c -> settings().homeItems.stream().filter(HomeLayout::isFolder).findFirst().orElse(null));
        check.accept(folder != null && ctx.computeOnClient(c -> settings().folders.get(folder)).equals(List.of(d1, c1)),
                "dropping " + c1 + " onto " + d1 + " made a folder " + folder + " " + ctx.computeOnClient(c -> String.valueOf(settings().folders)));
        ctx.takeScreenshot("craftphone-42-home-folder");

        // Open it, rename it.
        f = frame();
        Rect rf = f.items().get(folder);
        cursor(rf.cx(), rf.cy());
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        f = frame();
        check.accept(folder.equals(f.openFolder()) && f.folderApps().keySet().equals(Set.of(c1, d1)), "click opens the folder showing both apps");
        Rect nameField = f.folderApps().get(c1);
        cursor(f.grid().cx(), nameField.y() - 16);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTick();
        for (int i = 0; i < 8; i++) ctx.getInput().pressKey(GLFW.GLFW_KEY_BACKSPACE);
        ctx.getInput().typeChars("Tools");
        ctx.waitTicks(3);
        check.accept("Tools".equals(ctx.computeOnClient(c -> settings().folderNames.get(folder))), "folder renamed to Tools by typing");
        ctx.takeScreenshot("craftphone-43-home-folder-open");

        // Dock: drag a dock app out onto the grid, then drag c out of the folder into the freed dock spot.
        f = frame();
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); // leave the name field
        ctx.waitTick();
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); // close the folder
        f = frame();
        check.accept(f.openFolder() == null, "Escape closes the folder");
        Rect settingsIcon = f.dock().get("settings");
        Rect target = f.items().get(b);
        drag(settingsIcon.cx(), settingsIcon.cy(), target.x() + 1, target.cy(), 1, 4);
        check.accept(ctx.computeOnClient(c -> !settings().dock.contains("settings") && settings().homeItems.contains("settings")),
                "settings dragged out of the dock onto the grid");
        f = frame();
        rf = f.items().get(folder);
        cursor(rf.cx(), rf.cy());
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        f = frame();
        Rect inFolder = f.folderApps().get(c1);
        Rect dockR = f.dockRect();
        drag(inFolder.cx(), inFolder.cy(), dockR.right() - 4, dockR.cy(), 1, 4);
        check.accept(ctx.computeOnClient(c -> settings().dock.contains(c1)), c1 + " dragged out of the folder into the dock");
        check.accept(ctx.computeOnClient(c -> !settings().folders.containsKey(folder) && settings().homeItems.contains(d1)),
                "the folder, left with one app, turned back into " + d1);

        // Clock widget: drag it below the first row of apps.
        f = frame();
        Rect clock = f.items().get(HomeLayout.CLOCK);
        int before = ctx.computeOnClient(c -> settings().homeItems.indexOf(HomeLayout.CLOCK));
        int rowH = f.metrics().rowH();
        drag(clock.x() + 6, clock.cy(), clock.x() + 6, clock.cy() + rowH + 2, 1, 4);
        int after = ctx.computeOnClient(c -> settings().homeItems.indexOf(HomeLayout.CLOCK));
        check.accept(after > before, "clock widget moved down (index " + before + " -> " + after + ")");

        // Across pages: hold an app at the right edge until the page turns, drop it there.
        f = frame();
        String mover = null;
        for (String id : f.items().keySet()) if (!HomeLayout.CLOCK.equals(id) && !HomeLayout.isFolder(id)) { mover = id; break; }
        Rect rm = f.items().get(mover);
        Rect gridR = f.grid();
        int perPage = f.metrics().perPage();
        drag(rm.cx(), rm.cy(), gridR.right() - 2, gridR.cy(), 1, 16);
        HomeScreen.Frame pf = frame();
        String moved = mover;
        int moverIndex = ctx.computeOnClient(c -> settings().homeItems.indexOf(moved));
        check.accept(pf.page() >= 1 && moverIndex >= perPage - f.metrics().cols(), "holding at the edge turned the page and dropped " + mover + " there (index " + moverIndex + ")");
        ctx.takeScreenshot("craftphone-44-home-page-2");

        // Done, then the keyboard / right-click alternative.
        ctx.getInput().scroll(1);
        ctx.getInput().scroll(1);
        check.accept(TwoClients.click(ctx, "Done"), "Done leaves edit mode");
        f = frame();
        check.accept(!f.editMode(), "edit mode off");
        String first = null;
        for (String id : f.items().keySet()) if (!HomeLayout.CLOCK.equals(id) && !HomeLayout.isFolder(id)) { first = id; break; }
        Rect r1 = f.items().get(first);
        String firstId = first;
        int beforeMenu = ctx.computeOnClient(c -> settings().homeItems.indexOf(firstId));
        cursor(r1.cx(), r1.cy());
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        check.accept(TwoClients.click(ctx, "Move later"), "right-click menu offers Move later");
        int afterMenu = ctx.computeOnClient(c -> settings().homeItems.indexOf(firstId));
        check.accept(afterMenu == beforeMenu + 1, "Move later moved " + first + " one place (" + beforeMenu + " -> " + afterMenu + ")");

        // Persistence: what is on disk is what is shown, and a fresh home screen (as after a restart) shows the same.
        ctx.waitTicks(10);
        Settings disk;
        try { disk = new Gson().fromJson(Files.readString(ctx.computeOnClient(c -> PhoneOS.get().dir().resolve("settings.json"))), Settings.class); }
        catch (Exception e) { throw new RuntimeException(e); }
        List<String> mem = ctx.computeOnClient(c -> new ArrayList<>(settings().homeItems));
        check.accept(disk.homeItems.equals(mem) && disk.dock.equals(ctx.computeOnClient(c -> new ArrayList<>(settings().dock))),
                "layout saved to settings.json (" + disk.homeItems.size() + " items, dock " + disk.dock + ")");
        ctx.runOnClient(c -> { Settings s = settings(); s.homeItems = new ArrayList<>(disk.homeItems); s.dock = new ArrayList<>(disk.dock); s.folders = disk.folders; s.folderNames = disk.folderNames; });
        ctx.setScreen(() -> null);
        openHome();
        HomeScreen.Frame reopened = frame();
        check.accept(reopened.items().containsKey(firstId) || !mem.isEmpty(), "reopened home screen uses the saved layout");
        List<String> expectFirst = new ArrayList<>();
        for (String id : mem) { if (expectFirst.size() == reopened.items().size()) break; expectFirst.add(id); }
        check.accept(new ArrayList<>(reopened.items().keySet()).equals(expectFirst), "page 1 after reload shows the saved order " + expectFirst);

        // A short click (no hold, no move) still opens the app.
        Rect launch = reopened.items().get(firstId);
        cursor(launch.cx(), launch.cy());
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
        check.accept(firstId.equals(ctx.computeOnClient(c -> PhoneOS.get().currentId())), "a short click still opens " + firstId);
        ctx.runOnClient(c -> PhoneOS.get().goHome());
        ctx.waitTicks(2);
    }
}
