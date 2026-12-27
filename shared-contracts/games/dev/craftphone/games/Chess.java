package dev.craftphone.games;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The full rules of chess, used by the phone and by the server, so that neither has to trust the other. Squares are
 * 0..63 from a1 (0) to h8 (63); pieces are FEN letters, '.' is empty. Moves are written like "e2e4" and "e7e8q".
 */
public final class Chess implements BoardGame {
    public static final String START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";
    static final int MAX_PLIES = 1000;
    private static final int[][] KNIGHT = {{1, 2}, {2, 1}, {2, -1}, {1, -2}, {-1, -2}, {-2, -1}, {-2, 1}, {-1, 2}};
    private static final int[][] LINES = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}, {1, 1}, {1, -1}, {-1, -1}, {-1, 1}}; // first four straight, then diagonal

    /** promotion is 0 or one of "qrbn". */
    public record Move(int from, int to, char promotion) {
        @Override public String toString() { return square(from) + square(to) + (promotion == 0 ? "" : String.valueOf(promotion)); }
    }

    private final char[] board = new char[64];
    private boolean white = true;
    private int castling, passant = -1, quiet, plies; // castling: 1 K, 2 Q, 4 k, 8 q; passant: the square a pawn just skipped
    private final Map<String, Integer> seen = new HashMap<>();
    private final List<String> moves = new ArrayList<>();
    private Result result = Result.RUNNING;
    private String reason = "";

    public Chess() { this(START); }

    public Chess(String fen) {
        String[] f = fen.split(" ");
        java.util.Arrays.fill(board, '.');
        int sq = 56;
        for (char c : f[0].toCharArray()) {
            if (c == '/') sq -= 16;
            else if (Character.isDigit(c)) sq += c - '0';
            else board[sq++] = c;
        }
        white = f[1].equals("w");
        for (char c : f[2].toCharArray()) castling |= c == 'K' ? 1 : c == 'Q' ? 2 : c == 'k' ? 4 : c == 'q' ? 8 : 0;
        if (!f[3].equals("-")) passant = square(f[3]);
        quiet = f.length > 4 ? Integer.parseInt(f[4]) : 0;
        seen.put(key(), 1);
        judge();
    }

    /** A copy without the history, for the computer player to try moves on. */
    private Chess(Chess o) {
        System.arraycopy(o.board, 0, board, 0, 64);
        white = o.white; castling = o.castling; passant = o.passant; quiet = o.quiet; plies = o.plies;
    }

    public Chess copy() { return new Chess(this); }

    public static String square(int sq) { return "" + (char) ('a' + (sq & 7)) + (char) ('1' + (sq >> 3)); }
    public static int square(String s) { return s.charAt(0) - 'a' + 8 * (s.charAt(1) - '1'); }

    public char at(int sq) { return board[sq]; }
    public boolean whiteToMove() { return white; }
    @Override public boolean firstToMove() { return white; }
    @Override public List<String> moves() { return List.copyOf(moves); }
    @Override public Result result() { return result; }
    @Override public String reason() { return reason; }

    private static boolean isWhite(char p) { return p < 'a'; }
    private boolean own(int sq) { return board[sq] != '.' && isWhite(board[sq]) == white; }

    // ---- moves ----

    @Override public boolean play(String text) {
        if (result != Result.RUNNING) return false;
        for (Move m : legalMoves()) if (m.toString().equals(text)) {
            apply(m);
            moves.add(text);
            seen.merge(key(), 1, Integer::sum);
            judge();
            return true;
        }
        return false;
    }

    public List<Move> legalMoves() {
        List<Move> out = new ArrayList<>();
        for (Move m : pseudoMoves()) {
            Chess c = copy();
            c.apply(m);
            if (!c.attacked(c.king(white), !white)) out.add(m);
        }
        return out;
    }

    public boolean inCheck() { return attacked(king(white), !white); }

    private int king(boolean ofWhite) {
        char k = ofWhite ? 'K' : 'k';
        for (int i = 0; i < 64; i++) if (board[i] == k) return i;
        throw new IllegalStateException("no king");
    }

    private List<Move> pseudoMoves() {
        List<Move> out = new ArrayList<>(48);
        for (int sq = 0; sq < 64; sq++) if (own(sq)) switch (Character.toLowerCase(board[sq])) {
            case 'p' -> pawn(sq, out);
            case 'n' -> { for (int[] d : KNIGHT) step(sq, d, out); }
            case 'k' -> { for (int[] d : LINES) step(sq, d, out); castle(sq, out); }
            case 'r' -> slide(sq, 0, 4, out);
            case 'b' -> slide(sq, 4, 8, out);
            default -> slide(sq, 0, 8, out);
        }
        return out;
    }

    private static int off(int sq, int dx, int dy) {
        int x = (sq & 7) + dx, y = (sq >> 3) + dy;
        return x < 0 || x > 7 || y < 0 || y > 7 ? -1 : y * 8 + x;
    }

    private void step(int sq, int[] d, List<Move> out) {
        int to = off(sq, d[0], d[1]);
        if (to >= 0 && !own(to)) out.add(new Move(sq, to, (char) 0));
    }

    private void slide(int sq, int from, int until, List<Move> out) {
        for (int i = from; i < until; i++) for (int to = off(sq, LINES[i][0], LINES[i][1]); to >= 0 && !own(to); to = off(to, LINES[i][0], LINES[i][1])) {
            out.add(new Move(sq, to, (char) 0));
            if (board[to] != '.') break;
        }
    }

    private void pawn(int sq, List<Move> out) {
        int up = white ? 1 : -1, one = off(sq, 0, up);
        if (one >= 0 && board[one] == '.') {
            pawnTo(sq, one, out);
            int two = off(sq, 0, 2 * up);
            if (sq >> 3 == (white ? 1 : 6) && board[two] == '.') out.add(new Move(sq, two, (char) 0));
        }
        for (int dx = -1; dx <= 1; dx += 2) {
            int to = off(sq, dx, up);
            if (to >= 0 && (board[to] != '.' && !own(to) || to == passant)) pawnTo(sq, to, out);
        }
    }

    private static void pawnTo(int sq, int to, List<Move> out) {
        if (to >> 3 == 0 || to >> 3 == 7) for (char p : "qrbn".toCharArray()) out.add(new Move(sq, to, p));
        else out.add(new Move(sq, to, (char) 0));
    }

    private void castle(int sq, List<Move> out) {
        int home = white ? 4 : 60;
        if (sq != home || attacked(home, !white)) return;
        int rights = white ? castling : castling >> 2;
        if ((rights & 1) != 0 && empty(home + 1, home + 2) && !attacked(home + 1, !white)) out.add(new Move(home, home + 2, (char) 0));
        if ((rights & 2) != 0 && empty(home - 3, home - 1) && !attacked(home - 1, !white)) out.add(new Move(home, home - 2, (char) 0));
    }

    private boolean empty(int from, int to) { for (int i = from; i <= to; i++) if (board[i] != '.') return false; return true; }

    private boolean attacked(int sq, boolean byWhite) {
        for (int dx = -1; dx <= 1; dx += 2) if (is(off(sq, dx, byWhite ? -1 : 1), 'p', byWhite)) return true;
        for (int[] d : KNIGHT) if (is(off(sq, d[0], d[1]), 'n', byWhite)) return true;
        for (int i = 0; i < 8; i++) {
            int to = off(sq, LINES[i][0], LINES[i][1]);
            if (is(to, 'k', byWhite)) return true;
            while (to >= 0 && board[to] == '.') to = off(to, LINES[i][0], LINES[i][1]);
            if (is(to, i < 4 ? 'r' : 'b', byWhite) || is(to, 'q', byWhite)) return true;
        }
        return false;
    }

    private boolean is(int sq, char piece, boolean ofWhite) { return sq >= 0 && board[sq] == (ofWhite ? Character.toUpperCase(piece) : piece); }

    /** Makes a move without checking it. */
    public void apply(Move m) {
        char p = board[m.from()];
        boolean pawn = p == 'P' || p == 'p', takes = board[m.to()] != '.';
        if (pawn && m.to() == passant) board[m.to() + (white ? -8 : 8)] = '.';
        if ((p == 'K' || p == 'k') && Math.abs(m.to() - m.from()) == 2) {
            boolean kingSide = m.to() > m.from();
            int rook = kingSide ? m.from() + 3 : m.from() - 4;
            board[kingSide ? m.from() + 1 : m.from() - 1] = board[rook];
            board[rook] = '.';
        }
        board[m.to()] = m.promotion() == 0 ? p : white ? Character.toUpperCase(m.promotion()) : m.promotion();
        board[m.from()] = '.';
        castling &= rightsAfter(m.from()) & rightsAfter(m.to());
        passant = pawn && Math.abs(m.to() - m.from()) == 16 ? (m.from() + m.to()) / 2 : -1;
        quiet = pawn || takes ? 0 : quiet + 1;
        plies++;
        white = !white;
    }

    private static int rightsAfter(int sq) {
        return switch (sq) { case 0 -> ~2; case 4 -> ~3; case 7 -> ~1; case 56 -> ~8; case 60 -> ~12; case 63 -> ~4; default -> ~0; };
    }

    // ---- the end ----

    private void judge() {
        if (legalMoves().isEmpty()) {
            if (inCheck()) { result = white ? Result.SECOND_WINS : Result.FIRST_WINS; reason = "checkmate"; }
            else draw("stalemate");
        } else if (bareKings()) draw("not enough pieces");
        else if (quiet >= 100) draw("50 moves without a capture");
        else if (seen.getOrDefault(key(), 0) >= 3) draw("same position three times");
        else if (plies >= MAX_PLIES) draw("game too long");
    }

    private void draw(String why) { result = Result.DRAW; reason = why; }

    /** Neither side can mate: only kings, and at most one bishop or knight, or bishops that all stand on one colour. */
    private boolean bareKings() {
        int knights = 0, light = 0, dark = 0;
        for (int i = 0; i < 64; i++) switch (Character.toLowerCase(board[i])) {
            case '.', 'k' -> { }
            case 'n' -> knights++;
            case 'b' -> { if (((i & 7) + (i >> 3)) % 2 == 0) dark++; else light++; }
            default -> { return false; }
        }
        return knights + light + dark <= 1 || knights == 0 && (light == 0 || dark == 0);
    }

    /** What makes two positions the same: en passant counts only when a pawn could really take. */
    private String key() {
        boolean takes = false;
        if (passant >= 0) for (Move m : pseudoMoves()) takes |= m.to() == passant && Character.toLowerCase(board[m.from()]) == 'p';
        return new String(board) + white + castling + (takes ? passant : -1);
    }
}
