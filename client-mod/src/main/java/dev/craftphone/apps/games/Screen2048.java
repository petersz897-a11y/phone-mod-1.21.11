package dev.craftphone.apps.games;

import dev.craftphone.apps.AppHeader;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Random;

/** 2048: arrow keys, or drag across the board. The board is saved after every move. */
final class Screen2048 {
    private static final int SLIDE_MS = 110, POP_MS = 120, GAP = 3, MIN_DRAG = 8;
    /** From 2 to 2048, like Minecraft's materials: stone, iron, copper, gold, redstone, lapis, emerald, diamond, netherite. */
    private static final int[] COLORS = {0xFF8D8D8D, 0xFFB9B9B9, 0xFFE8E4DF, 0xFFE07B4F, 0xFFF0A43A, 0xFFF9D849, 0xFFD6322A, 0xFF3A62C9, 0xFF2FBF62, 0xFF45D9CB, 0xFF7A5CC8};

    private final GamesData data;
    private final Runnable save;
    private Game2048 game;
    private List<Game2048.Slide> slides = List.of();
    private long movedAt;
    private double pressX, pressY;
    private boolean pressed;

    Screen2048(GamesData data, Runnable save) {
        this.data = data;
        this.save = save;
        game = new Game2048(data.cells2048, data.score2048, new Random());
    }

    /** For tests. */
    Game2048 game() { return game; }

    private void move(Game2048.Direction d) {
        List<Game2048.Slide> s = game.move(d);
        if (s.isEmpty()) return;
        slides = s;
        movedAt = PhoneOS.get().settings().reducedMotion ? 0 : System.currentTimeMillis();
        store();
    }

    private void store() {
        data.cells2048 = game.cells();
        data.score2048 = game.score();
        data.best2048 = Math.max(data.best2048, game.score());
        save.run();
    }

    private void restart() { game = new Game2048(null, 0, new Random()); slides = List.of(); store(); }

    boolean keyPressed(int key) {
        switch (key) {
            case GLFW.GLFW_KEY_LEFT -> move(Game2048.Direction.LEFT);
            case GLFW.GLFW_KEY_RIGHT -> move(Game2048.Direction.RIGHT);
            case GLFW.GLFW_KEY_UP -> move(Game2048.Direction.UP);
            case GLFW.GLFW_KEY_DOWN -> move(Game2048.Direction.DOWN);
            default -> { return false; }
        }
        return true;
    }

    void render(Ui ui, Rect a, Runnable back) {
        Rect body = AppHeader.draw(ui, a, "2048", back, "New", this::restart);
        int half = (body.w() - 20) / 2;
        number(ui, new Rect(body.x() + 8, body.y() + 2, half, 24), "Score", game.score());
        number(ui, new Rect(body.right() - 8 - half, body.y() + 2, half, 24), "Best", Math.max(data.best2048, game.score()));
        int side = Math.min(body.w() - 16, body.h() - 46);
        Rect board = new Rect(body.cx() - side / 2, body.y() + 32, side, side);
        Gfx.round(ui.ctx, board, 6, ui.theme.card());
        int size = (side - 5 * GAP) / 4;
        for (int i = 0; i < Game2048.CELLS; i++) Gfx.round(ui.ctx, cell(board, size, i), 4, Theme.mix(ui.theme.card(), ui.theme.muted(), 0.18f));
        long t = ui.now - movedAt;
        if (t < SLIDE_MS && !slides.isEmpty()) for (Game2048.Slide s : slides) slide(ui, board, size, s, t / (float) SLIDE_MS);
        else {
            int[] cells = game.cells();
            float pop = Math.min(1f, (t - SLIDE_MS) / (float) POP_MS);
            for (int i = 0; i < cells.length; i++) if (cells[i] > 0) tile(ui, cell(board, size, i), cells[i], i == game.added() ? 0.5f + 0.5f * pop : 1);
        }
        ui.mark("2048", board);
        ui.onPointer(board, new Ui.Pointer() {
            @Override public void press(double x, double y) { pressX = x; pressY = y; pressed = true; }
            @Override public void drag(double x, double y) {
                double dx = x - pressX, dy = y - pressY;
                if (!pressed || Math.max(Math.abs(dx), Math.abs(dy)) < MIN_DRAG) return;
                pressed = false; // one move per drag
                move(Math.abs(dx) > Math.abs(dy) ? dx < 0 ? Game2048.Direction.LEFT : Game2048.Direction.RIGHT : dy < 0 ? Game2048.Direction.UP : Game2048.Direction.DOWN);
            }
        });
        if (game.over()) over(ui, board);
        else if (board.bottom() + 12 < body.bottom()) ui.fit("Arrow keys, or drag", new Rect(body.x() + 8, board.bottom() + 4, body.w() - 16, 8), ui.theme.muted());
    }

    private void over(Ui ui, Rect board) {
        Gfx.round(ui.ctx, board, 6, Theme.alpha(ui.theme.surface(), 0xC8));
        ui.scaledCentered("Game over", board.cx(), board.cy() - 22, 1.4f, ui.theme.text());
        ui.button(new Rect(board.cx() - 32, board.cy() + 2, 64, 16), "Play again", true, this::restart);
    }

    private static void number(Ui ui, Rect r, String label, int value) {
        ui.card(r);
        ui.fit(label, new Rect(r.x(), r.y() + 2, r.w(), 8), ui.theme.muted());
        ui.fit(String.valueOf(value), new Rect(r.x(), r.y() + 12, r.w(), 9), ui.theme.text());
    }

    private static Rect cell(Rect board, int size, int i) { return new Rect(board.x() + GAP + i % 4 * (size + GAP), board.y() + GAP + i / 4 * (size + GAP), size, size); }

    private static void slide(Ui ui, Rect board, int size, Game2048.Slide s, float way) {
        Rect a = cell(board, size, s.from()), b = cell(board, size, s.to());
        var m = ui.ctx.getMatrices();
        m.pushMatrix();
        m.translate((b.x() - a.x()) * way, (b.y() - a.y()) * way);
        tile(ui, a, s.value(), 1);
        m.popMatrix();
    }

    private static void tile(Ui ui, Rect r, int value, float scale) {
        int color = COLORS[Math.min(COLORS.length, Integer.numberOfTrailingZeros(value)) - 1], w = Math.round(r.w() * scale);
        Rect t = new Rect(r.cx() - w / 2, r.cy() - w / 2, w, w);
        Gfx.round(ui.ctx, t, 4, Theme.mix(color, 0xFF000000, 0.35f));
        Gfx.round(ui.ctx, t.x(), t.y(), w, w - 2, 4, color);
        String s = String.valueOf(value);
        float k = Math.min(1.5f, (w - 4) / (float) Math.max(1, ui.font.getWidth(s)));
        ui.scaledCentered(s, t.cx(), t.cy() - Math.round(4 * k) - 1, k, Ui.contrastOn(color));
    }
}
