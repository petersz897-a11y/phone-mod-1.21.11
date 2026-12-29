package dev.craftphone.apps.games;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** The rules of 2048 on a 4x4 board: cells hold 0 or a power of two, row by row. */
final class Game2048 {
    static final int SIZE = 4, CELLS = SIZE * SIZE;
    enum Direction { LEFT, RIGHT, UP, DOWN }

    /** A tile on its way in the last move, with the value it had before. */
    record Slide(int from, int to, int value) {}

    private final Random random;
    private int[] cells;
    private int score;
    private int added = -1;

    /** @param cells a saved board, or null for a new game */
    Game2048(int[] cells, int score, Random random) {
        this.random = random;
        if (cells != null && cells.length == CELLS) { this.cells = cells.clone(); this.score = score; return; }
        this.cells = new int[CELLS];
        addTile();
        addTile();
    }

    int[] cells() { return cells.clone(); }
    int score() { return score; }
    /** Where the last new tile appeared. */
    int added() { return added; }

    /** The i-th cell of a line, counted from the side that the tiles move to. */
    private static int cell(Direction d, int line, int i) {
        return switch (d) {
            case LEFT -> line * SIZE + i;
            case RIGHT -> line * SIZE + SIZE - 1 - i;
            case UP -> i * SIZE + line;
            case DOWN -> (SIZE - 1 - i) * SIZE + line;
        };
    }

    /** Moves everything and adds a tile; an empty answer means that nothing could move. */
    List<Slide> move(Direction d) {
        int[] next = new int[CELLS];
        List<Slide> slides = new ArrayList<>();
        boolean changed = false;
        int points = 0;
        for (int line = 0; line < SIZE; line++) {
            int free = 0;
            boolean mergeable = false; // whether the tile before may still take this one
            for (int i = 0; i < SIZE; i++) {
                int from = cell(d, line, i), v = cells[from];
                if (v == 0) continue;
                if (mergeable && next[cell(d, line, free - 1)] == v) {
                    next[cell(d, line, free - 1)] = 2 * v;
                    points += 2 * v;
                    mergeable = false;
                } else {
                    next[cell(d, line, free++)] = v;
                    mergeable = true;
                }
                int to = cell(d, line, free - 1);
                slides.add(new Slide(from, to, v));
                changed |= from != to;
            }
        }
        if (!changed) return List.of();
        cells = next;
        score += points;
        addTile();
        return slides;
    }

    private void addTile() {
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < CELLS; i++) if (cells[i] == 0) free.add(i);
        added = free.get(random.nextInt(free.size()));
        cells[added] = random.nextInt(10) == 0 ? 4 : 2;
    }

    boolean over() {
        for (int i = 0; i < CELLS; i++) {
            if (cells[i] == 0 || i % SIZE < SIZE - 1 && cells[i] == cells[i + 1] || i + SIZE < CELLS && cells[i] == cells[i + SIZE]) return false;
        }
        return true;
    }
}
