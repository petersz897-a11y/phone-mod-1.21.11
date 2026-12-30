package dev.craftphone.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HomeLayoutTest {
    private static final List<String> APPS = List.of("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l");
    private static final TextEditor.Measure MONO = s -> s.length() * 6;

    private static HomeLayout.Model fresh() {
        return HomeLayout.Model.normalise(List.of(), List.of("a", "b"), Map.of(), Map.of(), List.of(), APPS);
    }

    private static void assertEveryAppOnce(HomeLayout.Model m) {
        List<String> all = m.allApps();
        assertEquals(new HashSet<>(APPS), new HashSet<>(all), "every app reachable");
        assertEquals(APPS.size(), all.size(), "no duplicates: " + all);
    }

    @Test void densityNeverBelowMinimumIconAndFillsSmallPhones() {
        for (int w = 100; w <= 260; w += 7) for (int h = 60; h <= 320; h += 11) {
            HomeLayout.Metrics m = HomeLayout.metrics(w, h);
            assertTrue(m.icon() >= HomeLayout.MIN_ICON, "icon " + m + " at " + w + "x" + h);
            assertTrue(m.cols() >= 3 && m.cols() * m.cellW() <= w - 8, "columns fit: " + m);
            assertTrue(m.rows() * m.rowH() <= h, "rows fit: " + m);
            assertTrue(m.rowH() >= m.icon() + HomeLayout.labelHeight(), "room for two label lines: " + m);
        }
        // The small phone at 854x480 / GUI scale 2 used to fit two rows; now three.
        assertEquals(3, HomeLayout.metrics(106, 120).rows());
        assertTrue(HomeLayout.metrics(172, 240).icon() > HomeLayout.metrics(106, 120).icon(), "bigger phones get bigger icons");
    }

    @Test void placementPutsTheClockOnItsOwnRowAndPaginates() {
        List<String> items = List.of("a", HomeLayout.CLOCK, "b", "c", "d", "e", "f", "g");
        List<HomeLayout.Slot> s = HomeLayout.place(items, 3, 2);
        assertEquals(new HomeLayout.Slot("a", 0, 0, 0, 1), s.get(0));
        assertEquals(new HomeLayout.Slot(HomeLayout.CLOCK, 0, 1, 0, 3), s.get(1), "clock starts a new row and spans it");
        assertEquals(new HomeLayout.Slot("b", 1, 0, 0, 1), s.get(2), "page full: next page");
        assertEquals(new HomeLayout.Slot("g", 1, 1, 2, 1), s.get(7));
        assertEquals(2, HomeLayout.pages(s));
    }

    @Test void aNameShrinksALittleRatherThanBreakAWord() {
        assertEquals(HomeLayout.LABEL_SCALE, HomeLayout.labelScale("Notes", 40, MONO), "short names keep their size");
        float scale = HomeLayout.labelScale("Recording Studio", 36, MONO);
        assertTrue(scale < HomeLayout.LABEL_SCALE && scale >= HomeLayout.SMALLEST_LABEL && MONO.width("Recording") * scale <= 36.001, "just small enough: " + scale);
        assertEquals(HomeLayout.LABEL_SCALE, HomeLayout.labelScale("Uncharacteristically", 36, MONO), "one that would become unreadable is hyphenated instead");
    }

    @Test void labelsWrapToTwoLinesAndEllipsizeOnlyWhenNeeded() {
        assertEquals(List.of("Notes"), HomeLayout.wrapLabel("Notes", 40, MONO));
        assertEquals(List.of("Calcu-", "lator"), HomeLayout.wrapLabel("Calculator", 36, MONO), "a long word is hyphenated");
        assertEquals(List.of("Disc-", "over"), HomeLayout.wrapLabel("Discover", 30, MONO));
        assertEquals(List.of("Disco-", "ver"), HomeLayout.wrapLabel("Discover", 36, MONO), "at least three letters move down");
        assertEquals(List.of("To-do", "list"), HomeLayout.wrapLabel("To-do list", 36, MONO), "breaks between words");
        List<String> l = HomeLayout.wrapLabel("Extremely long application name", 36, MONO);
        assertEquals(2, l.size());
        assertTrue(l.get(1).endsWith("..."));
        assertFalse(HomeLayout.complete(l, "Extremely long application name"));
        assertTrue(HomeLayout.complete(HomeLayout.wrapLabel("Calculator", 36, MONO), "Calculator"));
    }

    @Test void normaliseRepairsStaleData() {
        Map<String, List<String>> folders = new LinkedHashMap<>();
        folders.put("folder:1", List.of("c", "zz", "d"));
        folders.put("folder:2", List.of("e"));   // one app: dissolved
        folders.put("folder:3", List.of("zz"));  // nothing known: dropped
        HomeLayout.Model m = HomeLayout.Model.normalise(List.of("folder:1", "c", "folder:2", "folder:3", "zz", "f", "f"),
                List.of("a", "a", "b", "zz", "g", "h", "i"), folders, Map.of("folder:1", "Tools"), List.of(), APPS);
        assertEquals(List.of("a", "b", "g", "h"), m.dock, "dock deduplicated, unknown dropped, at most 4");
        assertEquals(List.of("c", "d"), m.folders.get("folder:1"));
        assertEquals("Tools", m.folderName("folder:1"));
        assertFalse(m.folders.containsKey("folder:2"));
        assertTrue(m.items.contains("e"));
        assertEquals(1, m.items.stream().filter(HomeLayout.CLOCK::equals).count(), "clock added once");
        assertEveryAppOnce(m);
    }

    @Test void freshLayoutUsesLegacyOrder() {
        HomeLayout.Model m = HomeLayout.Model.normalise(null, List.of("a"), null, null, List.of("k", "j"), APPS);
        assertEquals(List.of(HomeLayout.CLOCK, "k", "j", "b"), m.items.subList(0, 4));
        assertEveryAppOnce(m);
    }

    @Test void reorderBetweenPositionsAndPages() {
        HomeLayout.Model m = fresh(); // [clock, c, d, e, f, ...]
        assertTrue(m.moveTo("f", 1));
        assertEquals(List.of(HomeLayout.CLOCK, "f", "c", "d", "e"), m.items.subList(0, 5));
        assertTrue(m.moveTo("c", m.items.size())); // to the end = last page
        assertEquals("c", m.items.get(m.items.size() - 1));
        assertTrue(m.moveTo(HomeLayout.CLOCK, 3), "the clock widget can be moved");
        assertEquals(HomeLayout.CLOCK, m.items.get(2));
        assertEveryAppOnce(m);
    }

    @Test void dockInAndOut() {
        HomeLayout.Model m = fresh();
        assertTrue(m.toDock("c", 0));
        assertEquals(List.of("c", "a", "b"), m.dock);
        assertFalse(m.items.contains("c"));
        assertTrue(m.toDock("d", 3));
        assertFalse(m.toDock("e", 0), "dock full");
        assertFalse(m.toDock(HomeLayout.CLOCK, 0), "widgets don't go in the dock");
        assertTrue(m.toDock("a", 4), "reorder inside a full dock");
        assertEquals(List.of("c", "b", "d", "a"), m.dock);
        assertTrue(m.moveTo("a", 1), "out of the dock onto the grid");
        assertEquals("a", m.items.get(1));
        assertEveryAppOnce(m);
    }

    @Test void foldersCreateAddRemoveDissolveRename() {
        HomeLayout.Model m = fresh();
        int at = m.items.indexOf("d");
        assertTrue(m.merge("c", "d"));
        String f = m.items.get(at - 1); // c was before d, so the folder sits one earlier
        assertTrue(HomeLayout.isFolder(f), m.items.toString());
        assertEquals(List.of("d", "c"), m.folders.get(f));
        assertTrue(m.merge("e", f));
        assertEquals(List.of("d", "c", "e"), m.folders.get(f));
        assertTrue(m.merge("a", f), "from the dock into a folder");
        assertFalse(m.dock.contains("a"));
        m.rename(f, "  Games  ");
        assertEquals("Games", m.folderName(f));
        assertFalse(m.merge(f, "g"), "folders don't nest");
        assertFalse(m.merge("g", HomeLayout.CLOCK));
        assertTrue(m.moveTo("c", 1), "drag out of the folder");
        assertEquals("c", m.items.get(1));
        assertTrue(m.moveTo("e", 1));
        assertTrue(m.moveTo("a", 1));
        assertFalse(m.folders.containsKey(f), "a folder left with one app becomes that app");
        assertTrue(m.items.contains("d"));
        assertFalse(m.names.containsKey(f));
        assertEveryAppOnce(m);
    }

    @Test void randomEditsKeepEveryAppReachable() {
        java.util.Random r = new java.util.Random(42);
        HomeLayout.Model m = fresh();
        for (int i = 0; i < 2000; i++) {
            List<String> ids = new ArrayList<>(m.allApps());
            ids.addAll(m.folders.keySet());
            ids.add(HomeLayout.CLOCK);
            String a = ids.get(r.nextInt(ids.size())), b = ids.get(r.nextInt(ids.size()));
            switch (r.nextInt(3)) {
                case 0 -> m.moveTo(a, r.nextInt(m.items.size() + 1));
                case 1 -> m.toDock(a, r.nextInt(5));
                default -> m.merge(a, b);
            }
            assertEveryAppOnce(m);
            Set<String> seen = new HashSet<>();
            for (String id : m.items) assertTrue(seen.add(id), "duplicate grid item " + id);
            for (List<String> f : m.folders.values()) assertTrue(f.size() >= 2, "folder with < 2 apps");
            for (String f : m.folders.keySet()) assertTrue(m.items.contains(f), "folder on the grid");
            assertEquals(1, m.items.stream().filter(HomeLayout.CLOCK::equals).count());
        }
    }
}
