package dev.craftphone.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Before 1.0 the plugin was called CraftPhone. Its folder has the server's encryption keys and waiting messages, so it moves along. */
final class OldFolder {
    private OldFolder() {}

    /** Renames the old folder unless the new one already exists. Returns whether it did. */
    static boolean takeOver(Path old, Path now) throws IOException {
        if (!Files.isDirectory(old) || Files.exists(now)) return false;
        Files.move(old, now);
        return true;
    }
}
