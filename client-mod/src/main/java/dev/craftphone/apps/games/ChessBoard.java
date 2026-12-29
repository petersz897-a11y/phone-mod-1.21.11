package dev.craftphone.apps.games;

import dev.craftphone.games.BoardGame;
import dev.craftphone.games.Chess;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;

import java.util.List;
import java.util.function.Consumer;

/** A wooden board with pixel pieces: click a piece, then one of the marked squares. */
final class ChessBoard implements Board {
    private static final String PIECES = "KQRBNP", CHOICES = "qrbn";
    private static final int SLIDE_MS = 180;

    private int selected = -1;
    private List<Chess.Move> targets = List.of();
    private String promoting; // the squares of a pawn's move while the new piece is being chosen
    private BoardGame shown;
    private int moves;
    private long movedAt;

    private static void piece(Ui ui, char p, int x, int y, int size) {
        Gfx.sprite(ui.ctx, PIECES.indexOf(Character.toUpperCase(p)), p < 'a' ? 0 : 1, x, y, size, 0xFFFFFFFF);
    }

    private void unselect() { selected = -1; targets = List.of(); promoting = null; }

    @Override public void render(Ui ui, Rect a, BoardGame game, boolean white, boolean canMove, Consumer<String> play) {
        Chess g = (Chess) game;
        List<String> played = g.moves();
        if (shown != game || moves != played.size()) {
            boolean one = moves + 1 == played.size() && !PhoneOS.get().settings().reducedMotion;
            shown = game;
            moves = played.size();
            movedAt = one ? ui.now : 0;
            unselect();
        }
        int size = a.w() / 8;
        String last = played.isEmpty() ? null : played.get(played.size() - 1);
        int from = last == null ? -1 : Chess.square(last.substring(0, 2)), to = last == null ? -1 : Chess.square(last.substring(2, 4));
        float way = Math.min(1f, (ui.now - movedAt) / (float) SLIDE_MS);
        for (int sq = 0; sq < 64; sq++) square(ui, g, square(a, size, sq, white), sq, sq == from || sq == to, sq == to && way < 1, white, canMove, play);
        if (to >= 0 && way < 1) { // the piece on its way
            Rect s = square(a, size, from, white), e = square(a, size, to, white);
            float k = way * way * (3 - 2 * way);
            var m = ui.ctx.getMatrices();
            m.pushMatrix();
            m.translate(s.x() + (e.x() - s.x()) * k, s.y() + (e.y() - s.y()) * k);
            piece(ui, g.at(to), 0, 0, size);
            m.popMatrix();
        }
        if (promoting != null) choosePiece(ui, a, size, white, play);
    }

    private static Rect square(Rect a, int size, int sq, boolean white) {
        int x = sq & 7, y = sq >> 3;
        return new Rect(a.x() + (white ? x : 7 - x) * size, a.y() + (white ? 7 - y : y) * size, size, size);
    }

    private void square(Ui ui, Chess g, Rect r, int sq, boolean last, boolean moving, boolean white, boolean canMove, Consumer<String> play) {
        char p = g.at(sq);
        boolean light = ((sq & 7) + (sq >> 3)) % 2 == 1, own = p != '.' && p < 'a' == white;
        Gfx.sprite(ui.ctx, light ? 2 : 3, 2, r.x(), r.y(), r.w(), 0xFFFFFFFF);
        if (last) ui.ctx.fill(r.x(), r.y(), r.right(), r.bottom(), 0x60F2D43D);
        if (sq == selected) ui.ctx.fill(r.x(), r.y(), r.right(), r.bottom(), Theme.alpha(ui.theme.accent(), 0x90));
        else if (canMove && own && ui.hovered(r)) ui.ctx.fill(r.x(), r.y(), r.right(), r.bottom(), 0x30FFFFFF);
        if ((p == 'K' || p == 'k') && p < 'a' == g.whiteToMove() && g.inCheck()) ui.ctx.fill(r.x(), r.y(), r.right(), r.bottom(), 0x90E0302A);
        if (p != '.' && !moving) piece(ui, p, r.x(), r.y(), r.w());
        boolean target = targets.stream().anyMatch(m -> m.to() == sq);
        if (target) {
            if (p == '.') Gfx.circle(ui.ctx, r.cx(), r.cy(), Math.max(2, r.w() / 7), 0xB03DBB55);
            else ui.ctx.fill(r.x(), r.y(), r.right(), r.bottom(), 0x703DBB55);
        }
        ui.mark("square:" + Chess.square(sq), r);
        if (!canMove) return;
        ui.onClick(r, () -> {
            if (target) {
                String squares = Chess.square(selected) + Chess.square(sq);
                if (targets.stream().anyMatch(m -> m.to() == sq && m.promotion() != 0)) { promoting = squares; return; }
                unselect();
                play.accept(squares);
            } else if (own && sq != selected) {
                selected = sq;
                targets = g.legalMoves().stream().filter(m -> m.from() == sq).toList();
            } else unselect();
        });
    }

    private void choosePiece(Ui ui, Rect a, int size, boolean white, Consumer<String> play) {
        ui.ctx.fill(a.x(), a.y(), a.x() + 8 * size, a.y() + 8 * size, 0x80000000);
        ui.onClick(a, this::unselect);
        int big = size * 3 / 2;
        Rect box = new Rect(a.cx() - 2 * big - 3, a.cy() - big / 2 - 3, 4 * big + 6, big + 6);
        Gfx.round(ui.ctx, box, 6, ui.theme.surface());
        for (int i = 0; i < CHOICES.length(); i++) {
            char c = CHOICES.charAt(i);
            Rect r = new Rect(box.x() + 3 + i * big, box.y() + 3, big, big);
            if (ui.hovered(r)) Gfx.round(ui.ctx, r, 4, ui.theme.surfaceHover());
            piece(ui, white ? Character.toUpperCase(c) : c, r.x() + 1, r.y() + 1, big - 2);
            ui.mark("promote:" + c, r);
            ui.onClick(r, () -> { String move = promoting + c; unselect(); play.accept(move); });
        }
    }
}
