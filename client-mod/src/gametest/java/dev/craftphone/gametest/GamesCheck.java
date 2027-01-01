package dev.craftphone.gametest;

import dev.craftphone.app.AppRegistry;
import dev.craftphone.apps.games.GamesApp;
import dev.craftphone.games.BoardGame;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.util.function.BiConsumer;

/** The Games app, played with real clicks and keys: against the computer, and between two games on two servers. */
final class GamesCheck {
    private static final int THINKING_TICKS = 200, FRIEND_TICKS = 600;

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;

    GamesCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check) { this.ctx = ctx; this.check = check; }

    private static GamesApp app() { return (GamesApp) PhoneOS.get().currentApp(); }
    private static int moves() { BoardGame b = app().board(); return b == null ? -1 : b.moves().size(); }
    private void click(String mark) { check.accept(TwoClients.click(ctx, mark), "clicked " + mark); }
    private void back() { ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); ctx.waitTicks(5); }
    private void picture(String name) { ctx.waitTicks(5); ctx.takeScreenshot("craftphone-98-games-" + name); }

    /** Without an account. */
    void alone() {
        TwoClients.openPhone(ctx, "games", null);
        picture("hub");
        click("game:chess");
        click("square:e2");
        picture("chess-moves");
        click("square:e4");
        check.accept(TwoClients.waitFor(ctx, () -> moves() == 2, THINKING_TICKS), "the computer answers e2-e4");
        picture("chess");
        click("square:e4");
        click("square:e8");
        check.accept(ctx.computeOnClient(c -> moves()) == 2, "an illegal move does nothing");
        back();
        ctx.runOnClient(c -> { PhoneOS.get().closeApp("games"); PhoneOS.get().open("games"); });
        ctx.waitTicks(25);
        click("game:chess");
        check.accept(ctx.computeOnClient(c -> moves()) == 2, "the game goes on where it was after the app was closed");
        click("Undo");
        check.accept(ctx.computeOnClient(c -> moves()) == 0, "Undo takes back both moves");
        click("square:d2");
        click("square:d4");
        check.accept(TwoClients.waitFor(ctx, () -> moves() == 2, THINKING_TICKS), "and the game goes on");
        back();
        ticTacToe();
        tiles();
        ctx.setScreen(() -> null);
    }

    private void ticTacToe() {
        click("game:tictactoe");
        for (int i = 0; i < 9 && ctx.computeOnClient(c -> app().board().result() == BoardGame.Result.RUNNING); i++) {
            int before = ctx.computeOnClient(c -> moves());
            String free = ctx.computeOnClient(c -> { for (int f = 0; f < 9; f++) if (!app().board().moves().contains(String.valueOf(f))) return "cell:" + f; return ""; });
            click(free);
            TwoClients.waitFor(ctx, () -> moves() >= before + 2 || app().board().result() != BoardGame.Result.RUNNING, THINKING_TICKS);
        }
        check.accept(ctx.computeOnClient(c -> app().board().result() != BoardGame.Result.RUNNING), "tic-tac-toe against the computer comes to an end");
        picture("tictactoe");
        back();
    }

    private void tiles() {
        click("game:2048");
        int[] keys = {GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_DOWN, GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_UP}; // all four: without one the board can jam at once
        for (int i = 0; i < 60; i++) { ctx.getInput().pressKey(keys[i % keys.length]); ctx.waitTick(); }
        check.accept(ctx.computeOnClient(c -> app().score2048()) > 50, "2048 is played with the arrow keys");
        ctx.waitTicks(10);
        picture("2048");
        back();
    }

    /** Every app in a dark and a light theme and the games at every size of the interface, to look at. */
    void tour() {
        for (String theme : new String[]{"premium_dark", "modern_light"}) {
            ctx.runOnClient(c -> PhoneOS.get().settings().themeId = theme);
            TwoClients.openPhone(ctx, "games", null);
            for (String id : ctx.computeOnClient(c -> AppRegistry.all().stream().map(a -> a.id()).toList())) {
                if (id.equals("browser")) continue; // starts a browser; it has its own check
                ctx.runOnClient(c -> PhoneOS.get().open(id));
                ctx.waitTicks(8);
                ctx.takeScreenshot("tour-" + theme + "-" + id);
            }
            ctx.runOnClient(c -> PhoneOS.get().goHome());
            ctx.waitTicks(8);
            ctx.takeScreenshot("tour-" + theme + "-home");
        }
        int normal = ctx.computeOnClient(c -> c.options.getGuiScale().getValue());
        for (int scale = 1; scale <= 4; scale++) {
            int s = scale;
            ctx.runOnClient(c -> { c.options.getGuiScale().setValue(s); c.onResolutionChanged(); });
            TwoClients.openPhone(ctx, "games", null);
            TwoClients.click(ctx, "game:chess");
            ctx.waitTicks(5);
            ctx.takeScreenshot("tour-scale" + s + "-chess");
            back();
            ctx.runOnClient(c -> PhoneOS.get().goHome());
            ctx.waitTicks(8);
            ctx.takeScreenshot("tour-scale" + s + "-home");
        }
        ctx.runOnClient(c -> { c.options.getGuiScale().setValue(normal); c.onResolutionChanged(); PhoneOS.get().settings().themeId = "premium_dark"; });
        ctx.setScreen(() -> null);
    }

    /** Player A invites, B accepts; whoever the server lets begin wins tic-tac-toe, and A gives up a chess game. */
    void withFriend(TwoClients.Sync sync, boolean inviter, long friend) {
        String me = inviter ? "a" : "b", other = inviter ? "b" : "a";
        for (String type : new String[]{"tictactoe", "chess"}) {
            if (inviter) {
                TwoClients.openPhone(ctx, "games", null);
                click("invite:" + type);
                ctx.waitTicks(10);
                click("play:" + friend);
            } else {
                check.accept(TwoClients.waitFor(ctx, () -> TwoClients.hasNotification("wants to play " + (type.equals("chess") ? "chess" : "tic-tac-toe")), FRIEND_TICKS), "B is told about the invitation to " + type);
                TwoClients.openPhone(ctx, "games", null);
                TwoClients.waitFor(ctx, () -> PhoneScreen.buttonOnScreen("Accept") != null, FRIEND_TICKS);
                picture("invited-" + type);
                click("Accept");
            }
            String[] script = type.equals("chess") ? new String[]{"square:e2 square:e4", "square:e7 square:e5"} : new String[]{"cell:0", "cell:4", "cell:1", "cell:5", "cell:2"};
            check.accept(TwoClients.waitFor(ctx, () -> app().friendsGameRuns(), FRIEND_TICKS), type + ": the game has started");
            boolean first = ctx.computeOnClient(c -> app().friendsGameFirst());
            for (int i = 0; i < script.length; i++) {
                if ((i % 2 == 0) != first) continue; // the friend's move
                int made = i;
                check.accept(TwoClients.waitFor(ctx, () -> moves() == made && app().friendsGameRuns(), FRIEND_TICKS), type + ": " + made + " moves, my turn");
                for (String mark : script[i].split(" ")) click(mark);
            }
            int made = script.length;
            check.accept(TwoClients.waitFor(ctx, () -> moves() == made, FRIEND_TICKS), type + ": all moves on both phones");
            sync.put(me + "-played-" + type, "1");
            check.accept(sync.await(ctx, other + "-played-" + type, FRIEND_TICKS) != null, "the friend has them too");
            if (type.equals("chess") && inviter) { click("Resign"); click("Really resign?"); }
            check.accept(TwoClients.waitFor(ctx, () -> !app().friendsGameRuns(), FRIEND_TICKS), type + ": both phones know that it is over");
            picture("friend-" + type + "-" + me);
            back();
            sync.put(me + "-over-" + type, "1");
            sync.await(ctx, other + "-over-" + type, FRIEND_TICKS);
        }
    }
}
