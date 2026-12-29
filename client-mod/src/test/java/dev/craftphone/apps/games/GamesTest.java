package dev.craftphone.apps.games;

import com.google.gson.JsonParser;
import dev.craftphone.games.BoardGame;
import dev.craftphone.games.Chess;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class GamesTest {
    private static int[] row(int... first) { return Arrays.copyOf(first, 16); }

    @Test void tilesMergeOncePerMoveTowardsTheSide() {
        Game2048 g = new Game2048(row(2, 2, 4, 4), 0, new Random(1));
        assertEquals(4, g.move(Game2048.Direction.LEFT).size());
        assertArrayEquals(new int[]{4, 8}, Arrays.copyOf(g.cells(), 2));
        assertEquals(12, g.score());
        g = new Game2048(row(2, 2, 2, 0), 5, new Random(1));
        g.move(Game2048.Direction.RIGHT);
        assertEquals(2, g.cells()[2], "the pair nearest to the side merges");
        assertEquals(4, g.cells()[3]);
        assertEquals(9, g.score());
        g = new Game2048(row(4, 2, 2, 0), 0, new Random(1));
        g.move(Game2048.Direction.LEFT);
        assertEquals(4, g.cells()[1], "a merged tile doesn't merge again");
    }

    @Test void aMoveThatChangesNothingAddsNoTile() {
        Game2048 g = new Game2048(row(2, 4), 0, new Random(1));
        assertTrue(g.move(Game2048.Direction.LEFT).isEmpty());
        assertEquals(2, Arrays.stream(g.cells()).filter(v -> v > 0).count());
        g.move(Game2048.Direction.DOWN);
        assertEquals(3, Arrays.stream(g.cells()).filter(v -> v > 0).count());
    }

    @Test void theGameEndsOnlyWhenNothingCanMove() {
        int[] full = {2, 4, 2, 4, 4, 2, 4, 2, 2, 4, 2, 4, 4, 2, 4, 2};
        assertTrue(new Game2048(full, 0, new Random(1)).over());
        full[15] = 4;
        assertFalse(new Game2048(full, 0, new Random(1)).over());
        assertFalse(new Game2048(null, 0, new Random(1)).over());
        assertEquals(2, Arrays.stream(new Game2048(new int[3], 7, new Random(1)).cells()).filter(v -> v > 0).count(), "a damaged save starts a new game");
    }

    @Test void theComputerMatesInOneAndTakesWhatIsFree() {
        for (int level = 1; level <= 2; level++) {
            Chess mate = new Chess("6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1");
            assertEquals("a1a8", ChessAi.choose(mate, level, 1500, new Random(3)).toString());
        }
        Chess free = new Chess("4k3/8/8/3q4/8/8/8/3RK3 w - - 0 1");
        assertEquals("d1d5", ChessAi.choose(free, 2, 1500, new Random(3)).toString());
        Chess guarded = new Chess("4k3/8/2p5/3p4/8/8/8/3QK3 w - - 0 1");
        assertNotEquals("d1d5", ChessAi.choose(guarded, 2, 1500, new Random(3)).toString(), "a queen for a pawn");
    }

    @Test void theComputerPlaysOnlyLegalMovesInTimeAndHardBeatsEasy() {
        Random r = new Random(5);
        int hard = 0;
        for (int n = 0; n < 2; n++) {
            BoardGame g = BoardGame.create("chess");
            boolean hardFirst = n == 0;
            long worst = 0;
            while (g.result() == BoardGame.Result.RUNNING && g.moves().size() < 160) {
                long t = System.nanoTime();
                assertTrue(g.play(ChessAi.choose((Chess) g, g.firstToMove() == hardFirst ? 2 : 0, 60, r).toString()));
                worst = Math.max(worst, (System.nanoTime() - t) / 1_000_000);
            }
            assertTrue(worst < 1000, "slowest move " + worst + " ms");
            int score = ChessAi.evaluate((Chess) g) * (g.firstToMove() == hardFirst ? 1 : -1);
            if (g.result() == (hardFirst ? BoardGame.Result.FIRST_WINS : BoardGame.Result.SECOND_WINS) || g.result() == BoardGame.Result.RUNNING && score > 300) hard++;
        }
        assertEquals(2, hard);
    }

    private static OnlineGame game(String status, String moves, String winner, String reason, long me) {
        return OnlineGame.of(JsonParser.parseString(("{'id':5,'type':'chess','status':'" + status + "','reason':'" + reason + "','inviterId':1,'first':{'id':1,'displayName':'Ann'},'second':{'id':2,'displayName':'Bo'},'moves':["
                + moves + "],'winnerId':" + winner + "}").replace('\'', '"')).getAsJsonObject(), me);
    }

    @Test void eachPlayerReadsTheGameFromTheirSide() {
        assertEquals("Ann wants to play", game("invited", "", "null", "", 2).state());
        assertEquals("Waiting for Bo", game("invited", "", "null", "", 1).state());
        assertTrue(game("active", "", "null", "", 1).myTurn());
        assertEquals("Ann's turn", game("active", "'e2e4','e7e5'", "null", "", 2).state());
        assertEquals("You won - checkmate", game("finished", "'e2e4'", "1", "checkmate", 1).state());
        assertEquals("Draw - stalemate", game("finished", "'e2e4'", "null", "stalemate", 1).state());
    }

    @Test void onlyTheOtherPlayersActionsAreNews() {
        assertNotNull(game("invited", "", "null", "", 2).news());
        assertNull(game("invited", "", "null", "", 1).news());
        assertNotNull(game("active", "", "null", "", 1).news(), "the invitation was accepted");
        assertNull(game("active", "'e2e4'", "null", "", 1).news());
        assertNotNull(game("active", "'e2e4'", "null", "", 2).news());
        assertNull(game("finished", "'e2e4'", "1", "checkmate", 1).news());
        assertEquals("won the game", game("finished", "'e2e4'", "1", "checkmate", 2).news());
        assertEquals("gave up. You won!", game("finished", "'e2e4'", "1", "resigned", 1).news());
        assertNull(game("finished", "'e2e4'", "1", "resigned", 2).news());
        assertEquals(List.of(), List.copyOf(game("active", "", "null", "", 1).moves()));
    }
}
