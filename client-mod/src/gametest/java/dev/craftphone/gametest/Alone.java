package dev.craftphone.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Games tested at the same time share the clipboard and the graphics card's encoder: one of them at a time. */
final class Alone implements AutoCloseable {
    private final FileChannel file;
    private final FileLock lock;

    Alone(ClientGameTestContext ctx) {
        try {
            file = FileChannel.open(Path.of(System.getProperty("java.io.tmpdir"), "phoneos-gametest.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock l;
            while ((l = file.tryLock()) == null) ctx.waitTicks(20);
            lock = l;
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    @Override public void close() {
        try { lock.release(); file.close(); } catch (IOException e) { throw new UncheckedIOException(e); }
    }
}
