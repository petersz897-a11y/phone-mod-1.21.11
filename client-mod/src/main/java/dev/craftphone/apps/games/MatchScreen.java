package dev.craftphone.apps.games;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.apps.AppHeader;
import dev.craftphone.games.BoardGame;
import dev.craftphone.games.Chess;
import dev.craftphone.games.TicTacToe;
import dev.craftphone.net.ApiException;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

/** A chess or tic-tac-toe board against the computer (kept on this PC) or a friend (kept by the server). */
final class MatchScreen {
    private static final String[] LEVELS = {"Easy", "Medium", "Hard"};
    private static final int THINK_MS = 1200, RETRY_MS = 5000;

    private final PhoneOS os = PhoneOS.get();
    private final String type;
    private final GamesData.Solo solo; // null in a game with a friend
    private final Runnable save;
    private final Board board;
    private OnlineGame online;
    private BoardGame game;
    private CompletableFuture<String> thinking;
    private String unsent, error; // a move the server doesn't have yet
    private boolean sending, sure;
    private long retryAt; // when a move that did not get through is sent again

    MatchScreen(String type, GamesData.Solo solo, Runnable save) {
        this.type = type;
        this.solo = solo;
        this.save = save;
        board = Board.of(type);
        BoardGame saved = BoardGame.replay(type, solo.moves);
        game = saved == null ? BoardGame.create(type) : saved;
        think();
    }

    MatchScreen(OnlineGame online) {
        this.type = online.type();
        this.solo = null;
        this.save = null;
        board = Board.of(type);
        game = BoardGame.create(type);
        show(online);
    }

    OnlineGame online() { return online; }
    /** For tests. */
    BoardGame game() { return game; }

    private boolean first() { return solo != null ? solo.first : online.first(); }
    private boolean running() { return game.result() == BoardGame.Result.RUNNING && (solo != null || online.active()); }
    private boolean myTurn() { return running() && game.firstToMove() == first(); }

    private void play(String move) {
        if (!myTurn() || !game.play(move)) return;
        error = null;
        sure = false;
        if (solo != null) { store(); think(); }
        else { unsent = move; sendMove(); }
    }

    // ---- against the computer ----

    private void store() {
        solo.moves = new java.util.ArrayList<>(game.moves());
        solo.running = game.result() == BoardGame.Result.RUNNING;
        switch (game.result()) {
            case RUNNING -> { }
            case DRAW -> solo.drawn++;
            default -> { if ((game.result() == BoardGame.Result.FIRST_WINS) == solo.first) solo.won++; else solo.lost++; }
        }
        save.run();
    }

    private void think() {
        thinking = null;
        if (!running() || myTurn()) return;
        BoardGame g = BoardGame.replay(type, game.moves()); // its own copy: this one may be replaced meanwhile
        int level = solo.level;
        thinking = CompletableFuture.supplyAsync(() -> computerMove(g, level));
    }

    private static String computerMove(BoardGame g, int level) {
        Random random = new Random();
        if (g instanceof Chess c) return ChessAi.choose(c, level, THINK_MS, random).toString();
        TicTacToe t = (TicTacToe) g;
        if (random.nextInt(100) < new int[]{65, 25, 0}[level]) {
            List<Integer> free = java.util.stream.IntStream.range(0, 9).filter(i -> t.at(i) == '.').boxed().toList();
            return String.valueOf(free.get(random.nextInt(free.size())));
        }
        return String.valueOf(t.bestMove());
    }

    private void takeComputerMove() {
        if (thinking == null || !thinking.isDone()) return;
        CompletableFuture<String> done = thinking;
        thinking = null;
        if (done.isCompletedExceptionally()) { error = "The computer gives up. Start a new game."; return; }
        if (game.play(done.join())) store();
    }

    private void restart() {
        game = BoardGame.create(type);
        solo.moves = new java.util.ArrayList<>();
        solo.running = false;
        error = null;
        save.run();
        think();
    }

    /** Takes back the player's last move and the computer's answer to it. */
    private void undo() {
        List<String> left = new java.util.ArrayList<>(game.moves());
        do left.remove(left.size() - 1); while (!left.isEmpty() && (left.size() % 2 == 0) != solo.first);
        game = BoardGame.replay(type, left);
        store();
        think();
    }

    // ---- against a friend ----

    /** The server's state of the game. Known moves stay, so that only the new one is animated. */
    void show(OnlineGame g) {
        online = g;
        if (unsent != null && g.moves().size() < game.moves().size()) return; // it doesn't have our move yet
        unsent = null;
        List<String> known = game.moves();
        boolean goesOn = g.moves().size() >= known.size() && g.moves().subList(0, known.size()).equals(known);
        if (goesOn) for (String m : g.moves().subList(known.size(), g.moves().size())) game.play(m);
        else {
            BoardGame again = BoardGame.replay(type, g.moves());
            if (again == null) error = "This game needs a newer version of the mod."; else game = again;
        }
    }

    /** After being offline: gets what was missed and sends what is waiting. */
    void reload() {
        os.backend().get("/api/v1/games/" + online.id()).whenComplete((r, e) -> {
            if (e != null) return;
            show(OnlineGame.of(r.getAsJsonObject(), os.backend().myId()));
            sendMove();
        });
    }

    private void sendMove() {
        if (unsent == null || sending) return;
        sending = true;
        JsonObject b = new JsonObject();
        b.addProperty("index", game.moves().size() - 1);
        b.addProperty("move", unsent);
        os.backend().post("/api/v1/games/" + online.id() + "/moves", b).whenComplete((r, e) -> {
            sending = false;
            if (e != null && BackendClient.unwrap(e) instanceof ApiException a && a.temporary()) {
                error = "Offline: your move goes out when you are back";
                retryAt = System.currentTimeMillis() + RETRY_MS;
                return;
            }
            unsent = null;
            error = e == null ? null : BackendClient.message(e);
            if (e == null) show(OnlineGame.of(r.getAsJsonObject(), os.backend().myId())); else reload();
        });
    }

    private void act(String action) {
        sure = false;
        answer(os.backend().post("/api/v1/games/" + online.id() + "/" + action, null));
    }

    private void rematch() {
        JsonObject b = new JsonObject();
        b.addProperty("type", type);
        b.addProperty("opponentId", online.otherId());
        answer(os.backend().post("/api/v1/games", b));
    }

    private void answer(CompletableFuture<JsonElement> f) {
        f.whenComplete((r, e) -> {
            error = e == null ? null : BackendClient.message(e);
            if (e == null) show(OnlineGame.of(r.getAsJsonObject(), os.backend().myId()));
        });
    }

    // ---- drawing ----

    private String status() {
        if (online != null && !(online.active() && unsent != null)) return online.state() + (myTurn() && check() ? " - check!" : "");
        if (game.result() == BoardGame.Result.DRAW) return "Draw - " + game.reason();
        if (!running()) return ((game.result() == BoardGame.Result.FIRST_WINS) == first() ? "You won - " : "You lost - ") + game.reason();
        if (online != null) return "Sending your move...";
        return myTurn() ? "Your turn" + (check() ? " - check!" : "") : "Computer is thinking...";
    }

    private boolean check() { return game instanceof Chess c && c.inCheck(); }

    void render(Ui ui, Rect a, Runnable back) {
        if (solo != null) takeComputerMove();
        else if (unsent != null && System.currentTimeMillis() >= retryAt) sendMove(); // the live connection may never have noticed
        boolean undo = solo != null && running() && game.moves().size() > (solo.first ? 0 : 1);
        Rect body = AppHeader.draw(ui, a, online == null ? OnlineGame.name(type) : online.other(), back, solo == null ? null : "New", this::restart, undo ? "Undo" : null, this::undo);
        ui.fit(error != null ? error : status(), new Rect(body.x() + 6, body.y() + 1, body.w() - 12, 9), error != null ? ui.theme.danger() : myTurn() ? ui.theme.accent() : ui.theme.muted());
        int side = Math.min(body.w() - 8, body.h() - 38) / 8 * 8;
        Rect square = new Rect(body.cx() - side / 2, body.y() + 13, side, side);
        board.render(ui, square, game, first(), myTurn() && unsent == null, this::play);
        Rect left = new Rect(square.x(), square.bottom() + 5, (side - 4) / 2, 15), right = new Rect(left.right() + 4, left.y(), left.w(), 15);
        if (solo != null) {
            ui.button(left, LEVELS[solo.level], () -> { solo.level = (solo.level + 1) % LEVELS.length; save.run(); });
            ui.button(right, type.equals("chess") ? solo.first ? "Play black" : "Play white" : solo.first ? "Play second" : "Play first", () -> { solo.first = !solo.first; restart(); });
        } else if (online.invited() && online.invitedMe()) {
            ui.button(left, "Accept", true, () -> act("accept"));
            ui.button(right, "Decline", () -> act("decline"));
        } else if (online.invited()) ui.button(left, "Take back", () -> act("decline"));
        else if (online.active()) {
            ui.button(left, sure ? "Really resign?" : "Resign", () -> { if (sure) act("resign"); else sure = true; });
            if (sure) ui.button(right, "Play on", true, () -> sure = false);
        } else ui.button(left, "Play again", true, this::rematch);
    }
}
