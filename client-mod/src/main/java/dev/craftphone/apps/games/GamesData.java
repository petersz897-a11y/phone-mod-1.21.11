package dev.craftphone.apps.games;

import java.util.ArrayList;
import java.util.List;

/** What the Games app keeps on this computer: games against the computer and scores. */
public final class GamesData {
    public static final class Solo {
        public List<String> moves = new ArrayList<>();
        /** Whether there is a game to go on with. */
        public boolean running;
        /** Whether the player has the first move (white, or X). */
        public boolean first = true;
        /** 0 easy, 1 medium, 2 hard. */
        public int level = 1;
        public int won, lost, drawn;
    }

    public Solo chess = new Solo(), tictactoe = new Solo();
    public int[] cells2048;
    public int score2048, best2048;

    Solo solo(String type) { return type.equals("chess") ? chess : tictactoe; }
}
