package dev.craftphone.apps.games;

import dev.craftphone.games.Chess;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/** The computer's chess player: looks ahead with alpha-beta and counts pieces and their places. Runs on a background thread. */
final class ChessAi {
    private static final int MATE = 1_000_000, NEVER = 10_000_000, MAX_DEPTH = 6;
    /** Easy sees one move ahead and often overlooks things, hard uses its whole time. */
    private static final int[] DEPTH = {1, 2, MAX_DEPTH}, BLUR = {140, 12, 0};

    private final long deadline;
    private final int level;

    private static final class OutOfTime extends RuntimeException {
        OutOfTime() { super(null, null, false, false); }
    }

    private ChessAi(int level, long millis) { this.level = level; deadline = System.nanoTime() + millis * 1_000_000; }

    /** A legal move for whoever's turn it is; the game must still be running. */
    static Chess.Move choose(Chess game, int level, long millis, Random random) { return new ChessAi(level, millis).choose(game, random); }

    private Chess.Move choose(Chess game, Random random) {
        List<Chess.Move> moves = ordered(game);
        Chess.Move best = moves.get(0);
        for (int depth = 1; depth <= DEPTH[level]; depth++) {
            try { best = best(game, moves, depth, random); } catch (OutOfTime e) { break; }
            moves.remove(best); // looked at first in the deeper round, which then cuts off more
            moves.add(0, best);
        }
        return best;
    }

    private Chess.Move best(Chess game, List<Chess.Move> moves, int depth, Random random) {
        Chess.Move best = moves.get(0);
        int bestScore = -NEVER;
        for (Chess.Move m : moves) {
            int blur = BLUR[level] == 0 ? 0 : random.nextInt(BLUR[level]);
            int score = blur - search(after(game, m), depth - 1, -NEVER, blur - bestScore); // exact only when it beats the best so far
            if (score > bestScore) { bestScore = score; best = m; }
        }
        return best;
    }

    private static Chess after(Chess c, Chess.Move m) { Chess n = c.copy(); n.apply(m); return n; }

    private int search(Chess c, int depth, int alpha, int beta) {
        if (depth <= 0) return quiet(c, alpha, beta, 4);
        checkTime();
        List<Chess.Move> moves = ordered(c);
        if (moves.isEmpty()) return c.inCheck() ? -MATE - depth : 0; // sooner is worse
        for (Chess.Move m : moves) {
            alpha = Math.max(alpha, -search(after(c, m), depth - 1, -beta, -alpha));
            if (alpha >= beta) break;
        }
        return alpha;
    }

    /** Plays captures to their end, so that a piece about to be taken back isn't counted as won. */
    private int quiet(Chess c, int alpha, int beta, int depth) {
        checkTime();
        alpha = Math.max(alpha, evaluate(c));
        if (alpha >= beta || depth == 0) return alpha;
        for (Chess.Move m : ordered(c)) {
            if (c.at(m.to()) == '.') break; // captures come first
            alpha = Math.max(alpha, -quiet(after(c, m), -beta, -alpha, depth - 1));
            if (alpha >= beta) break;
        }
        return alpha;
    }

    private void checkTime() { if (System.nanoTime() > deadline) throw new OutOfTime(); }

    /** Legal moves, the most promising captures first. */
    private static List<Chess.Move> ordered(Chess c) {
        List<Chess.Move> moves = new ArrayList<>(c.legalMoves());
        moves.sort(Comparator.comparingInt(m -> c.at(m.to()) == '.' ? 0 : worth(c.at(m.from())) - 100 * worth(c.at(m.to()))));
        return moves;
    }

    private static int worth(char piece) {
        return switch (Character.toLowerCase(piece)) { case 'p' -> 100; case 'n' -> 320; case 'b' -> 330; case 'r' -> 500; case 'q' -> 900; default -> 1000; };
    }

    /** How good the position is for the side to move, in hundredths of a pawn. */
    static int evaluate(Chess c) {
        int sum = 0, big = 0;
        for (int i = 0; i < 64; i++) if ("nbrqNBRQ".indexOf(c.at(i)) >= 0) big += worth(c.at(i));
        for (int i = 0; i < 64; i++) {
            char p = c.at(i);
            if (p == '.') continue;
            boolean white = p < 'a';
            int x = i & 7, y = white ? i >> 3 : 7 - (i >> 3), centre = 6 - (Math.abs(2 * x - 7) + Math.abs(2 * (i >> 3) - 7)) / 2;
            int v = switch (Character.toLowerCase(p)) {
                case 'p' -> 100 + 5 * y + (x == 3 || x == 4 ? 8 * Math.min(y, 3) : 0) + (y == 6 ? 60 : 0);
                case 'n' -> 320 + 8 * centre - (y == 0 ? 15 : 0);
                case 'b' -> 330 + 5 * centre - (y == 0 ? 12 : 0);
                case 'r' -> 500 + (y == 6 ? 20 : 0) + (x == 3 || x == 4 ? 8 : 0);
                case 'q' -> 900 + 2 * centre;
                default -> big < 2600 ? 8 * centre : (x < 3 || x > 5 ? 25 : 0) - 20 * y; // hides first, helps at the end
            };
            sum += white == c.whiteToMove() ? v : -v;
        }
        return sum;
    }
}
