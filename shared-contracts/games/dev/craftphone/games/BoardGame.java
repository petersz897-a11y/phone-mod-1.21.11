package dev.craftphone.games;

import java.util.List;

/** A two-player game that is fully described by its moves. */
public interface BoardGame {
    enum Result { RUNNING, FIRST_WINS, SECOND_WINS, DRAW }

    /** Plays a move for whoever's turn it is; false (and nothing changes) when the rules don't allow it. */
    boolean play(String move);
    boolean firstToMove();
    List<String> moves();
    Result result();
    /** How it ended, e.g. "checkmate"; empty while it runs. */
    String reason();

    /** A new game of a type, or null when there is no such type. */
    static BoardGame create(String type) {
        return switch (type) { case "chess" -> new Chess(); case "tictactoe" -> new TicTacToe(); default -> null; };
    }

    /** A game after these moves, or null when one of them is not allowed. */
    static BoardGame replay(String type, List<String> moves) {
        BoardGame g = create(type);
        if (g != null) for (String m : moves) if (!g.play(m)) return null;
        return g;
    }
}
