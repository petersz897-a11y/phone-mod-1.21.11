package dev.craftphone.apps.games;

import dev.craftphone.games.BoardGame;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.function.Consumer;

/** Draws a game's board and turns clicks into moves. */
interface Board {
    /**
     * @param area    a square
     * @param first   whether this player has the first move (their side is at the bottom)
     * @param canMove whether it is this player's turn
     * @param play    takes the chosen move, already checked against the rules
     */
    void render(Ui ui, Rect area, BoardGame game, boolean first, boolean canMove, Consumer<String> play);

    static Board of(String type) { return type.equals("chess") ? new ChessBoard() : new TicTacToeBoard(); }
}
