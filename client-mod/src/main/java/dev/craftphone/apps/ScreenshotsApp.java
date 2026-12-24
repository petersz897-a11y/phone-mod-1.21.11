package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/** Lists the game's screenshots folder. Files stay on disk; opening uses the system image viewer. */
public final class ScreenshotsApp extends PhoneApp {
    private record Shot(Path path, long modified, long size) {}
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm").withZone(ZoneId.systemDefault());
    private final Scroll scroll = new Scroll();
    private volatile List<Shot> shots = List.of();
    private volatile boolean loading;

    private static Path dir() { return MinecraftClient.getInstance().runDirectory.toPath().resolve("screenshots"); }

    @Override public void onOpen() {
        loading = true;
        CompletableFuture.runAsync(() -> {
            List<Shot> out = new ArrayList<>();
            if (Files.isDirectory(dir())) {
                try (Stream<Path> s = Files.list(dir())) {
                    s.filter(p -> p.toString().toLowerCase().endsWith(".png")).forEach(p -> {
                        try { out.add(new Shot(p, Files.getLastModifiedTime(p).toMillis(), Files.size(p))); } catch (IOException ignored) {}
                    });
                } catch (IOException ignored) {}
            }
            out.sort(Comparator.comparingLong(Shot::modified).reversed());
            shots = out;
            loading = false;
        });
    }

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Gallery", null, "Folder", () -> {
            try { Files.createDirectories(dir()); } catch (IOException ignored) {}
            Util.getOperatingSystem().open(dir());
        });
        List<Shot> list = shots;
        ui.fit(loading ? "Loading..." : list.size() + " screenshots (F2 takes one)", body.x() + 10, body.y(), body.w() - 20, ui.theme.muted());
        Rect area = new Rect(body.x(), body.y() + 13, body.w(), body.h() - 13);
        if (!loading && list.isEmpty()) { AppHeader.empty(ui, area, "No screenshots yet", "Press F2 in game."); return; }
        ui.setClip(area);
        int y = area.y() - scroll.offset();
        for (Shot s : list) {
            if (y + 28 > area.y() && y < area.bottom())
                ui.row(new Rect(area.x() + 8, y, area.w() - 16, 28), s.path().getFileName().toString(),
                        WHEN.format(Instant.ofEpochMilli(s.modified())) + "  " + (s.size() / 1024) + " KB", null,
                        () -> Util.getOperatingSystem().open(s.path()));
            y += 31;
        }
        scroll.measure(list.size() * 31, area.h());
        ui.setClip(a);
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
}
