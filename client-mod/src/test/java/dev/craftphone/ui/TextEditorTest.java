package dev.craftphone.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TextEditorTest {
    private static final TextEditor.Measure MONO = s -> s.length() * 6; // 6 px per UTF-16 unit; pairs count as 12

    private static TextEditor editor(String text, int width) {
        TextEditor e = new TextEditor(20_000);
        e.layout(width, MONO);
        e.set(text);
        return e;
    }

    @Test void insertsAtCaretNotAtEnd() {
        TextEditor e = editor("Hello world", 0);
        e.setCaret(5, false);
        e.insert(",");
        assertEquals("Hello, world", e.text());
        assertEquals(6, e.caret());
    }

    @Test void typingReplacesSelection() {
        TextEditor e = editor("one two three", 0);
        e.select(4, 7);
        assertEquals("two", e.selectedText());
        e.insert("2");
        assertEquals("one 2 three", e.text());
        assertFalse(e.hasSelection());
    }

    @Test void arrowsCollapseSelectionAndShiftExtends() {
        TextEditor e = editor("abcdef", 0);
        e.setCaret(2, false);
        e.right(true, false);
        e.right(true, false);
        assertEquals("cd", e.selectedText());
        e.left(false, false);
        assertEquals(2, e.caret());
        assertFalse(e.hasSelection());
        e.right(true, false);
        e.right(false, false);
        assertEquals(3, e.caret());
    }

    @Test void surrogatePairsAreOneCharacter() {
        String smile = new String(Character.toChars(0x1F600));
        TextEditor e = editor("a" + smile + "b", 0);
        e.setCaret(1, false);
        e.right(false, false);
        assertEquals(3, e.caret(), "right steps over both halves");
        e.left(false, false);
        assertEquals(1, e.caret());
        e.setCaret(2, false); // inside the pair: snapped to its start
        assertEquals(1, e.caret());
        e.setCaret(3, false);
        e.deleteBackward(false);
        assertEquals("ab", e.text(), "backspace removes the whole emoji");
        e.insert(smile);
        e.setCaret(1, false);
        e.deleteForward(false);
        assertEquals("ab", e.text(), "delete removes the whole emoji");
    }

    @Test void maxLengthNeverSplitsAPair() {
        TextEditor e = new TextEditor(4);
        e.set("abc");
        e.insert(new String(Character.toChars(0x1F600)));
        assertEquals("abc", e.text(), "only one unit of room: the pair is not cut in half");
    }

    @Test void controlCharactersDroppedTabsAndCrlfNormalised() {
        TextEditor e = editor("", 0);
        e.insert("a\tb\r\nc\u0007\rd");
        assertEquals("a    b\nc\nd", e.text());
    }

    @Test void wordNavigationAndDeletion() {
        TextEditor e = editor("The quick, brown fox", 0);
        e.docEnd(false);
        e.left(false, true);
        assertEquals(17, e.caret(), "start of 'fox'");
        e.left(false, true);
        assertEquals(11, e.caret(), "start of 'brown'");
        e.left(false, true);
        assertEquals(4, e.caret(), "over ', ' to 'quick'");
        e.right(false, true);
        assertEquals(11, e.caret(), "after 'quick, '");
        e.deleteBackward(true);
        assertEquals("The brown fox", e.text());
        e.deleteForward(true);
        assertEquals("The fox", e.text());
    }

    @Test void homeEndAndDocumentEnds() {
        TextEditor e = editor("first line\nsecond line\nthird", 0);
        e.setCaret(15, false);
        e.home(false);
        assertEquals(11, e.caret());
        e.end(true);
        assertEquals("second line", e.selectedText());
        e.docStart(false);
        assertEquals(0, e.caret());
        e.docEnd(true);
        assertEquals(e.length(), e.caret());
        assertEquals(e.text(), e.selectedText());
    }

    @Test void softWrapAtSpacesAndLongWords() {
        // 60 px = 10 characters per line.
        List<TextEditor.Line> lines = TextEditor.wrap("hello there world\nabcdefghijklmnop", 60, MONO);
        assertEquals(List.of(new TextEditor.Line(0, 6), new TextEditor.Line(6, 12), new TextEditor.Line(12, 17), new TextEditor.Line(18, 28), new TextEditor.Line(28, 34)), lines);
    }

    @Test void wrapNeverSplitsAPair() {
        String s = "abcd" + new String(Character.toChars(0x1F600)) + "ef"; // pair is 12 px wide at offset 4
        List<TextEditor.Line> lines = TextEditor.wrap(s, 30, MONO);
        for (TextEditor.Line l : lines) assertFalse(l.start() > 0 && Character.isLowSurrogate(s.charAt(l.start())), "line starts inside a pair: " + lines);
    }

    @Test void upDownKeepColumnAcrossShortLines() {
        TextEditor e = editor("long line here\nab\nanother long one", 0);
        e.setCaret(10, false);
        e.down(false);
        assertEquals(17, e.caret(), "clamped to end of the short line");
        e.down(false);
        assertEquals(18 + 10, e.caret(), "column remembered");
        e.up(false);
        e.up(false);
        assertEquals(10, e.caret());
        e.up(false);
        assertEquals(0, e.caret(), "up from the first line goes to the start");
    }

    @Test void upDownOnWrappedLines() {
        TextEditor e = editor("aaaa bbbb cccc dddd", 30); // 5 chars per line: "aaaa ", "bbbb ", ...
        assertEquals(4, e.lines().size());
        e.setCaret(1, false);
        e.down(false);
        assertEquals(6, e.caret());
        e.end(false);
        assertEquals(9, e.caret(), "End stops before the wrap space, staying on the line");
        assertEquals(1, e.lineOf(e.caret()));
    }

    @Test void offsetAtPicksNearestBoundary() {
        TextEditor e = editor("abcdef", 0);
        assertEquals(0, e.offsetAt(0, 2));
        assertEquals(1, e.offsetAt(0, 4));
        assertEquals(6, e.offsetAt(0, 500));
        assertEquals(18, e.xOf(3));
    }

    @Test void undoRedoGroupsTyping() {
        TextEditor e = editor("", 0);
        for (char c : "hello".toCharArray()) e.insert(String.valueOf(c));
        e.insert("\n");
        for (char c : "world".toCharArray()) e.insert(String.valueOf(c));
        assertEquals("hello\nworld", e.text());
        assertTrue(e.undo());
        assertEquals("hello\n", e.text());
        assertTrue(e.undo());
        assertEquals("hello", e.text());
        assertTrue(e.undo());
        assertEquals("", e.text());
        assertFalse(e.undo());
        assertTrue(e.redo());
        assertTrue(e.redo());
        assertEquals("hello\n", e.text());
        e.insert("X");
        assertFalse(e.canRedo(), "a new edit clears redo");
    }

    @Test void cutPasteRoundTrip() {
        TextEditor e = editor("alpha beta gamma", 0);
        e.select(6, 11);
        String clip = e.cut();
        assertEquals("beta ", clip);
        assertEquals("alpha gamma", e.text());
        e.docEnd(false);
        e.insert(" " + clip.strip());
        assertEquals("alpha gamma beta", e.text());
        e.undo();
        e.undo();
        assertEquals("alpha beta gamma", e.text());
    }

    @Test void selectWordForDoubleClick() {
        TextEditor e = editor("say hello_world now", 0);
        e.selectWord(7);
        assertEquals("hello_world", e.selectedText());
    }

    @Test void longDocumentLayoutIsLinear() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2000; i++) sb.append("Line ").append(i).append(" with some words to wrap around\n");
        TextEditor e = new TextEditor(200_000);
        e.layout(120, MONO);
        e.set(sb.toString());
        long t = System.nanoTime();
        int n = e.lines().size();
        assertTrue(n >= 4000, "wrapped lines: " + n);
        e.docEnd(false);
        assertEquals(n - 1, e.lineOf(e.caret()));
        assertTrue((System.nanoTime() - t) / 1_000_000 < 2000, "layout took too long");
    }

    @Test void clicksStayExactOnLongLinesWithFractionalLetterWidths() {
        TextEditor e = new TextEditor(200);
        e.set("x".repeat(60));
        e.layout(600, s -> (int) Math.ceil(s.length() * 4.3)); // like the phone's smooth font
        for (int i = 0; i <= 60; i++) assertEquals(i, e.offsetAt(0, e.xOf(i)));
        e.layout(130, s -> (int) Math.ceil(s.length() * 4.3));
        assertEquals(2, e.lines().size(), "30 letters are 129 wide and fit on a line of 130");
    }
}
