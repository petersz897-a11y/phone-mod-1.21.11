package dev.craftphone.ui;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Home screen layout, free of Minecraft so it is unit-testable: density (columns, rows and icon size from the space
 * available), placement of items on pages, two-line app labels, and the editing operations behind drag and drop
 * (reorder, move between pages, dock, folders).
 *
 * <p>Items are one ordered list across pages: app ids, {@link #CLOCK} (a full-width widget row) and folder ids
 * ({@code folder:N}). Pages are cut from that list by the current density, so the order survives any window size.
 */
public final class HomeLayout {
    public static final String CLOCK = "widget:clock", FOLDER = "folder:";
    public static final int DOCK_MAX = 4;
    /** Smallest icon (GUI px) the density system will use; at GUI scale 2 that is 36 physical pixels. */
    public static final int MIN_ICON = 18, MAX_ICON = 30;
    static final int MIN_CELL = 34, LABEL_LINE = 7, LABEL_LINES = 2;
    public static final float LABEL_SCALE = 0.75f, SMALLEST_LABEL = 0.62f;

    private HomeLayout() {}

    public static boolean isFolder(String id) { return id != null && id.startsWith(FOLDER); }

    // ---- density ----
    public record Metrics(int cols, int rows, int icon, int cellW, int rowH) {
        public int perPage() { return cols * rows; }
    }

    /** Label block under an icon: gap, two lines at 3/4 size, gap. */
    public static int labelHeight() { return 2 + LABEL_LINES * LABEL_LINE + 2; }

    /** Columns from the width (cells at least {@link #MIN_CELL} wide), then the icon size giving the most rows (up to 4) without going below {@link #MIN_ICON}. */
    public static Metrics metrics(int width, int height) {
        int cols = Math.max(3, Math.min(6, (width - 8) / MIN_CELL));
        int cellW = (width - 8) / cols;
        int maxIcon = Math.max(MIN_ICON, Math.min(MAX_ICON, cellW - 8));
        int label = labelHeight();
        int rowsAtMax = Math.max(1, height / (maxIcon + label));
        int rowsAtMin = Math.max(1, height / (MIN_ICON + label));
        int icon = maxIcon;
        int target = Math.min(rowsAtMin, 4);
        if (rowsAtMax < target) icon = Math.max(MIN_ICON, Math.min(maxIcon, height / target - label));
        int rows = Math.max(1, height / (icon + label));
        return new Metrics(cols, rows, icon, cellW, height / rows);
    }

    // ---- placement ----
    public record Slot(String id, int page, int row, int col, int span) {}

    /** Pages of the item list: the clock widget takes a whole row (starting a new one if needed); everything else one cell. */
    public static List<Slot> place(List<String> items, int cols, int rows) {
        List<Slot> out = new ArrayList<>();
        int page = 0, row = 0, col = 0;
        for (String id : items) {
            int span = CLOCK.equals(id) ? cols : 1;
            if (col + span > cols) { col = 0; row++; }
            if (row >= rows) { row = 0; page++; }
            out.add(new Slot(id, page, row, col, span));
            col += span;
            if (col >= cols) { col = 0; row++; }
        }
        return out;
    }

    public static int pages(List<Slot> slots) { return slots.isEmpty() ? 1 : slots.get(slots.size() - 1).page() + 1; }

    // ---- labels ----
    /** The size of a name: a little smaller when that keeps its longest word whole. */
    public static float labelScale(String name, int width, TextEditor.Measure m) {
        int longest = 1;
        for (String word : name.strip().split(" ")) longest = Math.max(longest, m.width(word));
        float fits = (float) width / longest;
        return fits < SMALLEST_LABEL ? LABEL_SCALE : Math.min(LABEL_SCALE, fits);
    }

    /** Up to two lines that fit maxWidth: breaks between words, or hyphenates a word too long for a line; "..." if more is left. */
    public static List<String> wrapLabel(String name, int maxWidth, TextEditor.Measure m) {
        List<String> lines = new ArrayList<>();
        String rest = name.strip();
        while (!rest.isEmpty() && lines.size() < LABEL_LINES) {
            if (m.width(rest) <= maxWidth) { lines.add(rest); rest = ""; break; }
            int cut = 0;
            for (int i = 1; i <= rest.length(); i++) {
                if (i < rest.length() && Character.isLowSurrogate(rest.charAt(i))) continue;
                if (m.width(rest.substring(0, i)) > maxWidth) break;
                cut = i;
            }
            int space = rest.lastIndexOf(' ', cut);
            if (space > 0) { lines.add(rest.substring(0, space).strip()); rest = rest.substring(space).strip(); continue; }
            // One word wider than the line: break it with a hyphen, leaving at least three letters for the next line.
            int end = Math.max(1, cut);
            while (end > 1 && (m.width(rest.substring(0, end) + "-") > maxWidth || rest.length() - end < Math.min(3, rest.length() - 1))) end--;
            if (Character.isLowSurrogate(rest.charAt(end))) end--;
            lines.add(rest.substring(0, end) + "-");
            rest = rest.substring(end);
        }
        if (!rest.isEmpty()) { // more than two lines' worth: ellipsize the last line
            String last = lines.get(lines.size() - 1);
            while (!last.isEmpty() && m.width(last + "...") > maxWidth) last = last.substring(0, last.length() - 1);
            lines.set(lines.size() - 1, last + "...");
        }
        return lines;
    }

    /** True when the label shows the whole name (otherwise the full name is offered as a tooltip). */
    public static boolean complete(List<String> lines, String name) {
        return lines.isEmpty() ? name.isBlank() : !lines.get(lines.size() - 1).endsWith("...") || name.endsWith("...");
    }

    // ---- the editable model ----
    /** Home screen contents. Always normalised: every known app appears exactly once (grid, a folder or the dock). */
    public static final class Model {
        public final List<String> items, dock;
        public final Map<String, List<String>> folders;
        public final Map<String, String> names;

        public Model(List<String> items, List<String> dock, Map<String, List<String>> folders, Map<String, String> names) {
            this.items = new ArrayList<>(items);
            this.dock = new ArrayList<>(dock);
            this.folders = new LinkedHashMap<>();
            folders.forEach((k, v) -> this.folders.put(k, new ArrayList<>(v)));
            this.names = new LinkedHashMap<>(names);
        }

        public Model copy() { return new Model(items, dock, folders, names); }

        /**
         * Builds a valid model from saved data that may be stale or hand-edited: unknown apps dropped, new apps added at the
         * end, duplicates removed, folders with fewer than two apps dissolved, the clock widget kept exactly once.
         * When nothing was saved yet, the legacy app order is used.
         */
        public static Model normalise(List<String> savedItems, List<String> savedDock, Map<String, List<String>> savedFolders,
                                      Map<String, String> savedNames, List<String> legacyOrder, Collection<String> allApps) {
            Set<String> known = new HashSet<>(allApps), seen = new HashSet<>();
            List<String> dock = new ArrayList<>();
            for (String id : savedDock == null ? List.<String>of() : savedDock)
                if (known.contains(id) && dock.size() < DOCK_MAX && seen.add(id)) dock.add(id);
            boolean fresh = savedItems == null || savedItems.isEmpty();
            List<String> source = new ArrayList<>();
            if (fresh) { source.add(CLOCK); if (legacyOrder != null) source.addAll(legacyOrder); }
            else source.addAll(savedItems);
            Map<String, List<String>> folders = new LinkedHashMap<>();
            Map<String, String> names = new LinkedHashMap<>();
            List<String> items = new ArrayList<>();
            boolean clock = false;
            for (String id : source) {
                if (CLOCK.equals(id)) { if (!clock) items.add(id); clock = true; }
                else if (isFolder(id)) {
                    if (folders.containsKey(id)) continue; // listed twice
                    List<String> apps = new ArrayList<>();
                    for (String a : savedFolders == null ? List.<String>of() : savedFolders.getOrDefault(id, List.of()))
                        if (known.contains(a) && seen.add(a)) apps.add(a);
                    if (apps.isEmpty()) continue;
                    if (apps.size() == 1) items.add(apps.get(0));
                    else { folders.put(id, apps); items.add(id); if (savedNames != null && savedNames.containsKey(id)) names.put(id, savedNames.get(id)); }
                } else if (known.contains(id) && seen.add(id)) items.add(id);
            }
            if (!clock) items.add(0, CLOCK);
            for (String id : allApps) if (seen.add(id)) items.add(id);
            return new Model(items, dock, folders, names);
        }

        /** Where an app lives: "grid", "dock" or its folder id; null if unknown. */
        public String locate(String id) {
            if (items.contains(id)) return "grid";
            if (dock.contains(id)) return "dock";
            for (var e : folders.entrySet()) if (e.getValue().contains(id)) return e.getKey();
            return null;
        }

        /** Every app reachable from the home screen, folders opened. */
        public List<String> allApps() {
            List<String> out = new ArrayList<>(dock);
            for (String id : items) {
                if (isFolder(id)) out.addAll(folders.getOrDefault(id, List.of()));
                else if (!CLOCK.equals(id)) out.add(id);
            }
            return out;
        }

        /** Takes an item out of wherever it is; returns the grid index it had (or -1). A folder left with one app turns back into that app. */
        int detach(String id) {
            int at = items.indexOf(id);
            if (at >= 0) { items.remove(at); return at; }
            if (dock.remove(id)) return -1;
            for (var e : new ArrayList<>(folders.entrySet())) {
                if (!e.getValue().remove(id)) continue;
                if (e.getValue().size() == 1) {
                    int f = items.indexOf(e.getKey());
                    if (f >= 0) items.set(f, e.getValue().get(0));
                    folders.remove(e.getKey());
                    names.remove(e.getKey());
                }
                return -1;
            }
            return -1;
        }

        /** Moves an item to grid position {@code index} (in the list before the move); from the grid, the dock or a folder. */
        public boolean moveTo(String id, int index) {
            String from = locate(id);
            if (from == null && !items.contains(id)) return false;
            int old = detach(id);
            int i = old >= 0 && old < index ? index - 1 : index;
            items.add(Math.max(0, Math.min(items.size(), i)), id);
            return true;
        }

        /** Puts an app into the dock at {@code index}. Only apps; refused when the dock is full (unless it is already there). */
        public boolean toDock(String id, int index) {
            if (CLOCK.equals(id) || isFolder(id)) return false;
            boolean inDock = dock.contains(id);
            if (!inDock && dock.size() >= DOCK_MAX) return false;
            int old = inDock ? dock.indexOf(id) : -1;
            detach(id);
            int i = old >= 0 && old < index ? index - 1 : index;
            dock.add(Math.max(0, Math.min(dock.size(), i)), id);
            return true;
        }

        /** Drops an app onto another app (makes a folder in its place) or onto a folder (adds to it). */
        public boolean merge(String app, String target) {
            if (app.equals(target) || CLOCK.equals(app) || isFolder(app) || CLOCK.equals(target)) return false;
            if (isFolder(target)) {
                if (!folders.containsKey(target) || folders.get(target).contains(app)) return false;
                detach(app);
                if (!folders.containsKey(target)) return false; // cannot happen: target keeps >= 2 apps
                folders.get(target).add(app);
                return true;
            }
            if (!items.contains(target)) return false;
            detach(app);
            int at = items.indexOf(target);
            String id = newFolderId();
            folders.put(id, new ArrayList<>(List.of(target, app)));
            items.set(at, id);
            return true;
        }

        public void rename(String folder, String name) {
            if (!folders.containsKey(folder)) return;
            String n = name == null ? "" : name.strip();
            if (n.isEmpty()) names.remove(folder); else names.put(folder, n.length() > 24 ? n.substring(0, 24) : n);
        }

        public String folderName(String folder) { return names.getOrDefault(folder, "Folder"); }

        private String newFolderId() {
            int n = 1;
            while (folders.containsKey(FOLDER + n) || items.contains(FOLDER + n)) n++;
            return FOLDER + n;
        }
    }
}
