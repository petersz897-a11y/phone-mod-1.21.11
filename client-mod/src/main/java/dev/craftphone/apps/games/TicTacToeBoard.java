package dev.craftphone.apps.games;

import dev.craftphone.games.BoardGame;
import dev.craftphone.games.TicTacToe;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;

import java.util.function.Consumer;

final class TicTacToeBoard implements Board {
    private static final int GAP = 4;

    @Override public void render(Ui ui, Rect a, BoardGame game, boolean first, boolean canMove, Consumer<String> play) {
        TicTacToe g = (TicTacToe) game;
        int size = (a.w() - 2 * GAP) / 3;
        int[] row = g.winningRow();
        for (int i = 0; i < 9; i++) {
            String move = String.valueOf(i);
            Rect r = new Rect(a.x() + i % 3 * (size + GAP), a.y() + i / 3 * (size + GAP), size, size);
            boolean free = g.at(i) == '.', wins = row != null && (row[0] == i || row[1] == i || row[2] == i);
            Gfx.round(ui.ctx, r, 6, wins ? Theme.mix(ui.theme.card(), ui.theme.success(), 0.45f) : free && canMove && ui.hovered(r) ? ui.theme.surfaceHover() : ui.theme.card());
            ui.mark("cell:" + i, r);
            float shown = ui.ease("ttt:" + i, free ? 0 : 1); // a mark pops up when it is made
            if (!free) {
                int mark = Math.round((size - 8) * (0.4f + 0.6f * shown));
                Gfx.sprite(ui.ctx, g.at(i) == 'X' ? 0 : 1, 2, r.cx() - mark / 2, r.cy() - mark / 2, mark, 0xFFFFFFFF);
            } else if (canMove) ui.onClick(r, () -> play.accept(move));
        }
    }
}
