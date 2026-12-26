package dev.craftphone.server;

import dev.craftphone.net.CredentialStore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * Keeps the key of the encrypted files in the plugin's folder, because a Minecraft host has no credential store that
 * works without a signed-in user. Whoever can read the folder can read this server's messages; the runbook says so.
 */
final class KeyFile implements CredentialStore {
    private final Path file;

    KeyFile(Path file) { this.file = file; }

    @Override public String name() { return "the plugin folder"; }
    @Override public void write(String target, String secret) throws IOException { writePrivately(file, secret); }
    @Override public String read(String target) throws IOException { return Files.exists(file) ? Files.readString(file).strip() : null; }
    @Override public void delete(String target) throws IOException { Files.deleteIfExists(file); }

    /** Written completely or not at all, and readable by the server's own user only where the system knows such rights. */
    static void writePrivately(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.deleteIfExists(tmp);
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(tmp, text);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
