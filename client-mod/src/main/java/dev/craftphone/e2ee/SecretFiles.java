package dev.craftphone.e2ee;

import dev.craftphone.net.CredentialStore;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Files encrypted with AES-256-GCM. The key exists only in the operating system's credential store; without a working
 * store this refuses to open, so keys and messages never reach the disk unprotected. The lock keeps a second game
 * from using the same keys, which would repeat message keys.
 */
final class SecretFiles implements AutoCloseable {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final byte VERSION = 1;
    private static final int LOCK_TRIES = 20; // 100 ms apart
    private final Path dir;
    private final CredentialStore store;
    private final String target;
    private final FileChannel lockFile;
    private byte[] key; // null once closed, so nothing can be written with a wiped key

    SecretFiles(Path dir, CredentialStore store, String target) {
        if (store == null) throw new E2eeException("This system has no secure credential store CraftPhone can use");
        this.dir = dir;
        this.store = store;
        this.target = target;
        this.lockFile = lock(); // first, or two games starting together could replace each other's new key
        try { this.key = loadKey(); }
        catch (E2eeException e) { close(); throw e; }
    }

    private byte[] loadKey() {
        try {
            String saved = store.read(target);
            if (saved == null) {
                byte[] fresh = new byte[32];
                RANDOM.nextBytes(fresh);
                saved = Base64.getUrlEncoder().withoutPadding().encodeToString(fresh);
                store.write(target, saved);
                if (!saved.equals(store.read(target))) throw new E2eeException(store.name() + " did not keep the encryption key");
            }
            byte[] k = Base64.getUrlDecoder().decode(saved);
            if (k.length != 32) throw new E2eeException("The encryption key in " + store.name() + " is damaged");
            return k;
        } catch (E2eeException e) {
            throw e;
        } catch (Throwable e) { // native stores also fail with errors such as UnsatisfiedLinkError
            throw new E2eeException(store.name() + " is not available", e);
        }
    }

    /** Waits a moment, because a session that was just signed out may still be finishing a step. */
    private FileChannel lock() {
        for (int i = 0; ; i++) {
            try { return tryLock(); }
            catch (E2eeException e) { if (i == LOCK_TRIES) throw e; }
            try { Thread.sleep(100); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new E2eeException("Interrupted", e); }
        }
    }

    private FileChannel tryLock() {
        FileChannel c = null;
        try {
            Files.createDirectories(dir);
            c = FileChannel.open(dir.resolve("lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock l = c.tryLock();
            if (l != null) return c;
        } catch (OverlappingFileLockException ignored) { // held by this process: same answer as below
        } catch (IOException e) {
            throw new E2eeException("The encrypted files could not be opened", e);
        }
        try { if (c != null) c.close(); } catch (IOException ignored) { } // nothing was written to it
        throw new E2eeException("Another running game already uses this account's encryption keys");
    }

    private Path path(String name) {
        if (key == null) throw new E2eeException("The encrypted files are closed");
        return dir.resolve(name + ".enc");
    }

    private static byte[] context(String name) { return ("CraftPhone " + VERSION + " " + name).getBytes(StandardCharsets.UTF_8); }

    /** The decrypted file, or null when there is none. */
    byte[] read(String name) {
        try {
            if (!Files.exists(path(name))) return null;
            byte[] raw = Files.readAllBytes(path(name));
            if (raw.length < 1 + Aes.NONCE + Aes.TAG || raw[0] != VERSION) throw new E2eeException("An encrypted file is damaged");
            return Aes.open(key, java.util.Arrays.copyOfRange(raw, 1, 1 + Aes.NONCE), context(name), raw, 1 + Aes.NONCE);
        } catch (IOException e) {
            throw new E2eeException("An encrypted file could not be read", e);
        }
    }

    /** Written completely or not at all, and flushed: a message key must never come back after a crash. */
    void write(String name, byte[] data) {
        Path file = path(name);
        byte[] nonce = new byte[Aes.NONCE];
        RANDOM.nextBytes(nonce);
        byte[] sealed = Aes.seal(key, nonce, context(name), data);
        Path tmp = dir.resolve(name + ".tmp");
        try {
            try (FileChannel c = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer b = ByteBuffer.allocate(1 + nonce.length + sealed.length).put(VERSION).put(nonce).put(sealed).flip();
                while (b.hasRemaining()) c.write(b);
                c.force(true);
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new E2eeException("An encrypted file could not be saved", e);
        }
    }

    /** Keeps an unreadable file under another name so a new one can be started. */
    void setAside(String name) {
        try { if (Files.exists(path(name))) Files.move(path(name), dir.resolve(name + ".enc.damaged-" + java.util.UUID.randomUUID())); }
        catch (IOException e) { throw new E2eeException("An encrypted file could not be replaced", e); }
    }

    /** Forgets the key, then deletes everything it opened. Without the key the files are unreadable even if one can't be deleted. */
    void erase() {
        try { store.delete(target); }
        catch (Throwable e) { throw new E2eeException(store.name() + " could not remove the encryption key", e); }
        java.util.Arrays.fill(key, (byte) 0);
        key = null;
        try (var files = Files.newDirectoryStream(dir, "*.{enc,tmp,enc.damaged-*}")) { for (Path p : files) Files.delete(p); }
        catch (IOException | java.nio.file.DirectoryIteratorException e) { throw new E2eeException("Some encrypted files could not be deleted; their key is gone", e); }
    }

    @Override public void close() {
        if (key != null) java.util.Arrays.fill(key, (byte) 0);
        key = null;
        try { lockFile.close(); } catch (IOException ignored) { } // the system releases the lock with the process at the latest
    }
}
