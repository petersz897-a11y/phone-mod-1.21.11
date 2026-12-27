package dev.craftphone.games;

import java.util.ArrayList;
import java.util.List;

/** Three in a row. Moves are the cells "0" to "8", row by row. */
public final class TicTacToe implements BoardGame {
    private static final int[][] ROWS = {{0, 1, 2}, {3, 4, 5}, {6, 7, 8}, {0, 3, 6}, {1, 4, 7}, {2, 5, 8}, {0, 4, 8}, {2, 4, 6}};
    private final char[] cells = ".........".toCharArray();
    private final List<String> moves = new ArrayList<>();

    /** 'X' (the first player), 'O' or '.'. */
    public char at(int cell) { return cells[cell]; }
    @Override public boolean firstToMove() { return moves.size() % 2 == 0; }
    @Override public List<String> moves() { return List.copyOf(moves); }

    @Override public boolean play(String move) {
        if (result() != Result.RUNNING || !move.matches("[0-8]") || cells[move.charAt(0) - '0'] != '.') return false;
        cells[move.charAt(0) - '0'] = firstToMove() ? 'X' : 'O';
        moves.add(move);
        return true;
    }

    /** The three winning cells, or null. */
    public int[] winningRow() {
        for (int[] r : ROWS) if (cells[r[0]] != '.' && cells[r[0]] == cells[r[1]] && cells[r[1]] == cells[r[2]]) return r;
        return null;
    }

    @Override public Result result() {
        int[] row = winningRow();
        if (row != null) return cells[row[0]] == 'X' ? Result.FIRST_WINS : Result.SECOND_WINS;
        return moves.size() == 9 ? Result.DRAW : Result.RUNNING;
    }

    @Override public String reason() { return winningRow() != null ? "three in a row" : moves.size() == 9 ? "board full" : ""; }

    /** The best cell for whoever's turn it is: wins when it can, and never loses. */
    public int bestMove() {
        int best = -1, top = -100;
        for (int c : new int[]{4, 0, 2, 6, 8, 1, 3, 5, 7}) if (cells[c] == '.') {
            int v = -after(c);
            if (v > top) { top = v; best = c; }
        }
        return best;
    }

    /** The value of the board for the other player once this cell is taken; sooner wins count more. */
    private int after(int c) {
        TicTacToe t = new TicTacToe();
        for (String m : moves) t.play(m);
        t.play(String.valueOf(c));
        if (t.result() == Result.DRAW) return 0;
        if (t.result() != Result.RUNNING) return -(10 - t.moves.size());
        return t.value();
    }

    private int value() { int top = -100; for (int c = 0; c < 9; c++) if (cells[c] == '.') top = Math.max(top, -after(c)); return top; }
}
