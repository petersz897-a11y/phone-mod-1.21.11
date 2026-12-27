package dev.craftphone.games;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Counts of legal positions ("perft") published for well-known positions: any mistake in the rules changes them. */
class RulesTest {
    private static long perft(Chess c, int depth) {
        if (depth == 0) return 1;
        long n = 0;
        for (Chess.Move m : c.legalMoves()) { Chess d = c.copy(); d.apply(m); n += perft(d, depth - 1); }
        return n;
    }

    @Test void positionsAreCountedLikeEverywhereElse() {
        assertEquals(197_281, perft(new Chess(), 4));
        assertEquals(97_862, perft(new Chess("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"), 3), "castling, pins, en passant");
        assertEquals(43_238, perft(new Chess("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1"), 4), "en passant that would uncover the king");
        assertEquals(9_467, perft(new Chess("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1"), 3), "promotions");
        assertEquals(62_379, perft(new Chess("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8"), 3));
    }

    private static Chess after(String... moves) { Chess c = new Chess(); for (String m : moves) assertTrue(c.play(m), m); return c; }

    @Test void endings() {
        Chess mate = after("f2f3", "e7e5", "g2g4", "d8h4");
        assertEquals(BoardGame.Result.SECOND_WINS, mate.result());
        assertFalse(mate.play("a2a3"), "the game is over");
        assertEquals("stalemate", new Chess("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1").reason());
        assertEquals("not enough pieces", new Chess("7k/8/6K1/8/8/8/8/6N1 b - - 0 1").reason());
        assertEquals(BoardGame.Result.RUNNING, new Chess("7k/8/6K1/8/8/8/8/6R1 b - - 0 1").result());
        assertEquals("same position three times", after("g1f3", "g8f6", "f3g1", "f6g8", "g1f3", "g8f6", "f3g1", "f6g8").reason());
        assertNull(BoardGame.replay("chess", List.of("e2e5")));
        Chess queen = new Chess("8/P6k/8/8/8/8/8/K7 w - - 0 1");
        assertFalse(queen.play("a7a8"), "a pawn has to become something");
        assertTrue(queen.play("a7a8q"));
    }

    @Test void ticTacToe() {
        BoardGame g = BoardGame.replay("tictactoe", List.of("0", "3", "1", "4", "2"));
        assertEquals(BoardGame.Result.FIRST_WINS, g.result());
        assertFalse(g.play("8"));
        assertNull(BoardGame.replay("tictactoe", List.of("0", "0")));
        assertEquals(-1, neverLoses(new TicTacToe(), true));
        assertEquals(-1, neverLoses(new TicTacToe(), false));
    }

    /** Tries every way to play against bestMove(); returns a losing line's length, or -1. */
    private static int neverLoses(TicTacToe t, boolean computerFirst) {
        if (t.result() != BoardGame.Result.RUNNING) {
            boolean lost = t.result() == (computerFirst ? BoardGame.Result.SECOND_WINS : BoardGame.Result.FIRST_WINS);
            return lost ? t.moves().size() : -1;
        }
        List<String> tries = t.firstToMove() == computerFirst ? List.of("" + t.bestMove()) : List.of("0", "1", "2", "3", "4", "5", "6", "7", "8");
        for (String m : tries) {
            TicTacToe n = (TicTacToe) BoardGame.replay("tictactoe", t.moves());
            if (n.play(m)) { int r = neverLoses(n, computerFirst); if (r >= 0) return r; }
        }
        return -1;
    }
}
