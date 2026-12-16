package dev.craftphone.ui;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Multi-line text editing model, free of Minecraft so it is unit-testable: caret and selection, soft-wrapped visual
 * lines, keyboard navigation (characters, words, lines, document), deletion, clipboard text, and undo/redo.
 *
 * <p>Offsets are UTF-16 indices into the text, but the caret only ever sits on code point boundaries, so surrogate
 * pairs (emoji and other supplementary characters) are moved over, selected and deleted as one character.
 */
public final class TextEditor {
    /** Measures the drawn width of a string (the font in game, a fixed width in tests). */
    public interface Measure { int width(String s); }

    /** One visual line: [start, end) in the text, without the line break. */
    public record Line(int start, int end) {}

    private record Snapshot(String text, int caret, int anchor) {}

    private enum Edit { NONE, TYPE, DELETE, OTHER }

    private static final int UNDO_LIMIT = 200;
    private static final long COALESCE_MS = 1000;

    private final StringBuilder text = new StringBuilder();
    private final int maxLength;
    private int caret, anchor;
    private int preferredX = -1; // remembered x for repeated up/down
    private final Deque<Snapshot> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private Edit lastEdit = Edit.NONE;
    private long lastEditAt;
    private int version;
    private Runnable onChange;

    // Layout cache, rebuilt when the text or the width changes.
    private List<Line> lines = List.of(new Line(0, 0));
    private int layoutVersion = -1, layoutWidth = -1;
    private Measure measure = s -> s.length() * 6;

    public TextEditor(int maxLength) { this.maxLength = maxLength; }

    public TextEditor onChange(Runnable r) { onChange = r; return this; }

    // ---- state ----
    public String text() { return text.toString(); }
    public int length() { return text.length(); }
    public int caret() { return caret; }
    public int anchor() { return anchor; }
    public int version() { return version; }
    public boolean hasSelection() { return caret != anchor; }
    public int selectionStart() { return Math.min(caret, anchor); }
    public int selectionEnd() { return Math.max(caret, anchor); }
    public String selectedText() { return text.substring(selectionStart(), selectionEnd()); }
    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }

    /** Replaces the whole text (loading a document): caret at the end, history cleared. */
    public void set(String s) {
        text.setLength(0);
        text.append(clean(s == null ? "" : s, maxLength));
        caret = anchor = text.length();
        undo.clear();
        redo.clear();
        lastEdit = Edit.NONE;
        version++;
    }

    /** Places the caret (snapped to a code point boundary); with extend, keeps the selection anchor. */
    public void setCaret(int offset, boolean extend) {
        caret = snap(Math.max(0, Math.min(text.length(), offset)));
        if (!extend) anchor = caret;
        preferredX = -1;
        lastEdit = Edit.NONE;
    }

    public void select(int from, int to) { anchor = snap(clamp(from)); caret = snap(clamp(to)); preferredX = -1; lastEdit = Edit.NONE; }

    public void selectAll() { select(0, text.length()); }

    // ---- editing ----
    /** Types or pastes text at the caret, replacing the selection. Control characters other than line breaks are dropped. */
    public void insert(String s) {
        String add = clean(s, Integer.MAX_VALUE);
        if (add.isEmpty() && !hasSelection()) return;
        int room = maxLength - (text.length() - (selectionEnd() - selectionStart()));
        if (room <= 0 && !hasSelection()) return;
        if (add.length() > room) {
            int cut = Math.max(0, room);
            if (cut > 0 && Character.isHighSurrogate(add.charAt(cut - 1))) cut--; // never keep half a pair
            add = add.substring(0, cut);
        }
        boolean typing = add.length() <= 2 && add.codePointCount(0, add.length()) == 1 && !add.equals("\n") && !hasSelection();
        record(typing ? Edit.TYPE : Edit.OTHER);
        int from = selectionStart();
        text.replace(from, selectionEnd(), add);
        caret = anchor = from + add.length();
        preferredX = -1;
        changed();
    }

    /** Backspace (word: Ctrl+Backspace). Deletes the selection if there is one. */
    public void deleteBackward(boolean word) {
        if (hasSelection()) { deleteSelection(); return; }
        if (caret == 0) return;
        int from = word ? wordLeft(caret) : prev(caret);
        record(Edit.DELETE);
        text.delete(from, caret);
        caret = anchor = from;
        preferredX = -1;
        changed();
    }

    /** Delete (word: Ctrl+Delete). Deletes the selection if there is one. */
    public void deleteForward(boolean word) {
        if (hasSelection()) { deleteSelection(); return; }
        if (caret >= text.length()) return;
        int to = word ? wordRight(caret) : next(caret);
        record(Edit.DELETE);
        text.delete(caret, to);
        anchor = caret;
        preferredX = -1;
        changed();
    }

    public void deleteSelection() {
        if (!hasSelection()) return;
        record(Edit.OTHER);
        int from = selectionStart();
        text.delete(from, selectionEnd());
        caret = anchor = from;
        preferredX = -1;
        changed();
    }

    /** Returns the selected text and removes it (empty when nothing is selected). */
    public String cut() {
        String s = selectedText();
        deleteSelection();
        return s;
    }

    public boolean undo() { return swap(undo, redo); }
    public boolean redo() { return swap(redo, undo); }

    private boolean swap(Deque<Snapshot> from, Deque<Snapshot> to) {
        if (from.isEmpty()) return false;
        to.push(new Snapshot(text.toString(), caret, anchor));
        Snapshot s = from.pop();
        text.setLength(0);
        text.append(s.text);
        caret = s.caret;
        anchor = s.anchor;
        lastEdit = Edit.NONE;
        preferredX = -1;
        changed();
        return true;
    }

    /** Saves the state before an edit; consecutive typing (or deleting) within a second is one undo step. */
    private void record(Edit kind) {
        long now = System.currentTimeMillis();
        boolean merge = kind != Edit.OTHER && kind == lastEdit && now - lastEditAt < COALESCE_MS;
        if (!merge) {
            undo.push(new Snapshot(text.toString(), caret, anchor));
            while (undo.size() > UNDO_LIMIT) undo.removeLast();
        }
        redo.clear();
        lastEdit = kind;
        lastEditAt = now;
    }

    private void changed() {
        version++;
        if (onChange != null) onChange.run();
    }

    // ---- caret movement ----
    public void left(boolean extend, boolean word) {
        if (hasSelection() && !extend) setCaret(selectionStart(), false);
        else setCaret(word ? wordLeft(caret) : prev(caret), extend);
    }

    public void right(boolean extend, boolean word) {
        if (hasSelection() && !extend) setCaret(selectionEnd(), false);
        else setCaret(word ? wordRight(caret) : next(caret), extend);
    }

    /** Home: start of the visual line. */
    public void home(boolean extend) { setCaret(lines().get(lineOf(caret)).start(), extend); }

    /** End: end of the visual line (before the space a wrapped line broke at). */
    public void end(boolean extend) {
        List<Line> ls = lines();
        int i = lineOf(caret);
        Line l = ls.get(i);
        boolean wrapped = i + 1 < ls.size() && ls.get(i + 1).start() == l.end();
        setCaret(wrapped && l.end() > l.start() ? prev(l.end()) : l.end(), extend);
    }

    public void docStart(boolean extend) { setCaret(0, extend); }
    public void docEnd(boolean extend) { setCaret(text.length(), extend); }

    public void up(boolean extend) { vertical(-1, extend); }
    public void down(boolean extend) { vertical(1, extend); }
    public void pageUp(int lines, boolean extend) { vertical(-Math.max(1, lines), extend); }
    public void pageDown(int lines, boolean extend) { vertical(Math.max(1, lines), extend); }

    private void vertical(int delta, boolean extend) {
        if (hasSelection() && !extend) {
            int keep = delta < 0 ? selectionStart() : selectionEnd();
            caret = anchor = keep;
        }
        List<Line> ls = lines();
        int i = lineOf(caret);
        int x = preferredX >= 0 ? preferredX : xOf(caret);
        int target = i + delta;
        int offset = target < 0 ? 0 : target >= ls.size() ? text.length() : offsetAt(target, x);
        setCaret(offset, extend);
        preferredX = x;
    }

    private int prev(int i) { return i <= 0 ? 0 : i - Character.charCount(Character.codePointBefore(text, i)); }
    private int next(int i) { return i >= text.length() ? text.length() : i + Character.charCount(Character.codePointAt(text, i)); }

    private static boolean wordChar(int cp) { return Character.isLetterOrDigit(cp) || cp == '_' || cp == '\''; }

    /** Ctrl+Left: back over spaces/punctuation, then over the word; a line break is its own stop. */
    int wordLeft(int i) {
        if (i > 0 && text.charAt(i - 1) == '\n') return i - 1;
        while (i > 0 && !wordChar(Character.codePointBefore(text, i)) && text.charAt(i - 1) != '\n') i = prev(i);
        while (i > 0 && wordChar(Character.codePointBefore(text, i))) i = prev(i);
        return i;
    }

    /** Ctrl+Right: over the word, then over the spaces after it (to the start of the next word). */
    int wordRight(int i) {
        int n = text.length();
        if (i < n && text.charAt(i) == '\n') return i + 1;
        while (i < n && wordChar(Character.codePointAt(text, i))) i = next(i);
        while (i < n && !wordChar(Character.codePointAt(text, i)) && text.charAt(i) != '\n') i = next(i);
        return i;
    }

    /** Word around an offset, for double-click selection. */
    public void selectWord(int offset) {
        int i = snap(clamp(offset));
        int from = i, to = i;
        while (from > 0 && wordChar(Character.codePointBefore(text, from))) from = prev(from);
        while (to < text.length() && wordChar(Character.codePointAt(text, to))) to = next(to);
        if (from == to && to < text.length() && text.charAt(to) != '\n') to = next(to);
        select(from, to);
    }

    private int clamp(int i) { return Math.max(0, Math.min(text.length(), i)); }

    private int snap(int i) {
        return i > 0 && i < text.length() && Character.isLowSurrogate(text.charAt(i)) && Character.isHighSurrogate(text.charAt(i - 1)) ? i - 1 : i;
    }

    /** Keeps printable characters and line breaks; tabs become spaces; CRLF/CR become LF. */
    static String clean(String s, int max) {
        StringBuilder out = new StringBuilder(Math.min(s.length(), 1024));
        for (int i = 0; i < s.length() && out.length() < max; ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\r') { if (i < s.length() && s.charAt(i) == '\n') continue; cp = '\n'; }
            if (cp == '\t') { out.append("    "); continue; }
            if (cp == '\n' || (cp >= 32 && cp != 127 && !(cp >= 0x80 && cp < 0xA0) && Character.isValidCodePoint(cp)
                    && Character.getType(cp) != Character.SURROGATE)) {
                if (out.length() + Character.charCount(cp) > max) break;
                out.appendCodePoint(cp);
            }
        }
        return out.toString();
    }

    // ---- layout ----
    /** Sets how text is measured and how wide lines may be; the layout is recomputed lazily. */
    public void layout(int width, Measure m) {
        if (width != layoutWidth || m != measure) { layoutWidth = width; measure = m; layoutVersion = -1; }
    }

    public List<Line> lines() {
        if (layoutVersion != version) { lines = wrap(text, layoutWidth, measure); layoutVersion = version; }
        return lines;
    }

    /** Greedy soft wrap at spaces; words longer than a line are broken between characters (never inside a pair). */
    static List<Line> wrap(CharSequence t, int width, Measure m) {
        List<Line> out = new ArrayList<>();
        int n = t.length(), start = 0;
        while (true) {
            int nl = start;
            while (nl < n && t.charAt(nl) != '\n') nl++;
            wrapParagraph(t, start, nl, width, m, out);
            if (nl >= n) break;
            start = nl + 1;
        }
        return out;
    }

    private static void wrapParagraph(CharSequence t, int start, int end, int width, Measure m, List<Line> out) {
        if (width <= 0 || start == end) { out.add(new Line(start, end)); return; }
        int lineStart = start, x = 0, lastBreak = -1;
        for (int i = start; i < end; ) {
            int cp = Character.codePointAt(t, i);
            int len = Character.charCount(cp);
            int w = m.width(new String(Character.toChars(cp)));
            if (x + w > width && i > lineStart) {
                int cut = lastBreak > lineStart ? lastBreak : i;
                out.add(new Line(lineStart, cut));
                lineStart = cut;
                lastBreak = -1;
                x = 0;
                for (int j = lineStart; j < i; ) { int c = Character.codePointAt(t, j); x += m.width(new String(Character.toChars(c))); j += Character.charCount(c); }
                continue; // re-measure the current character on the new line
            }
            x += w;
            i += len;
            if (cp == ' ') lastBreak = i; // break after the space
        }
        out.add(new Line(lineStart, end));
    }

    /** Index of the visual line holding an offset (an offset at a soft-wrap point belongs to the next line). */
    public int lineOf(int offset) {
        List<Line> ls = lines();
        int lo = 0, hi = ls.size() - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (ls.get(mid).start() <= offset) lo = mid; else hi = mid - 1;
        }
        return lo;
    }

    /** Horizontal pixel position of an offset within its visual line. */
    public int xOf(int offset) {
        Line l = lines().get(lineOf(offset));
        return measure.width(text.substring(l.start(), Math.max(l.start(), Math.min(offset, l.end()))));
    }

    /** Closest offset to an x position on a visual line. */
    public int offsetAt(int lineIndex, int x) {
        List<Line> ls = lines();
        Line l = ls.get(Math.max(0, Math.min(ls.size() - 1, lineIndex)));
        int best = l.start(), px = 0;
        for (int i = l.start(); i < l.end(); ) {
            int cp = Character.codePointAt(text, i);
            int w = measure.width(new String(Character.toChars(cp)));
            if (x < px + (w + 1) / 2) return i;
            px += w;
            i += Character.charCount(cp);
            best = i;
        }
        boolean wrapped = lineIndex + 1 < ls.size() && ls.get(lineIndex + 1).start() == l.end() && l.end() > l.start();
        return wrapped && best == l.end() ? prev(best) : best; // stay on this line, not the start of the next
    }
}
