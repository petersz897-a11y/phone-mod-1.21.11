package dev.craftphone.net;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Secret stores driven by their command-line tools, always with argument arrays (no shell) and the secret on stdin,
 * never on the command line where other processes could see it.
 */
abstract class CommandCredentialStore implements CredentialStore {
    /** Runs a program; separated out so tests can check the exact arguments and input. */
    interface Runner { Result run(List<String> command, String stdin) throws IOException, InterruptedException; }

    record Result(int exit, String stdout) {}

    static final class SystemRunner implements Runner {
        @Override public Result run(List<String> command, String stdin) throws IOException, InterruptedException {
            Process p = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try (OutputStream in = p.getOutputStream()) { if (stdin != null) in.write(stdin.getBytes(StandardCharsets.UTF_8)); }
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(10, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException(command.get(0) + " timed out"); }
            return new Result(p.exitValue(), out);
        }
    }

    final Runner runner;
    CommandCredentialStore(Runner runner) { this.runner = runner; }

    Result run(List<String> cmd, String stdin) throws Exception {
        Result r = runner.run(cmd, stdin);
        return r;
    }

    /** Tokens are opaque base64url-like strings; anything else is refused rather than escaped. */
    static String checkToken(String s) {
        if (!s.matches("[A-Za-z0-9._~+/=-]{1,4096}")) throw new IllegalArgumentException("unexpected characters in secret");
        return s;
    }

    /** macOS: the login keychain through `security`; the add command is fed on stdin in interactive mode. */
    static final class MacKeychain extends CommandCredentialStore {
        MacKeychain(Runner r) { super(r); }
        @Override public String name() { return "macOS Keychain"; }

        @Override public void write(String target, String secret) throws Exception {
            String t = target.replaceAll("[^A-Za-z0-9._:/-]", "_"); // no spaces or quotes: safe for security -i
            Result r = run(List.of("security", "-i"), "add-generic-password -U -a CraftPhone -s " + t + " -w " + checkToken(secret) + "\n");
            if (r.exit() != 0) throw new IllegalStateException("security add-generic-password failed (" + r.exit() + ")");
        }

        @Override public String read(String target) throws Exception {
            String t = target.replaceAll("[^A-Za-z0-9._:/-]", "_");
            Result r = run(List.of("security", "find-generic-password", "-a", "CraftPhone", "-s", t, "-w"), null);
            if (r.exit() == 44) return null; // item not found
            if (r.exit() != 0) throw new IllegalStateException("security find-generic-password failed (" + r.exit() + ")");
            return r.stdout().strip();
        }

        @Override public void delete(String target) throws Exception {
            String t = target.replaceAll("[^A-Za-z0-9._:/-]", "_");
            Result r = run(List.of("security", "delete-generic-password", "-a", "CraftPhone", "-s", t), null);
            if (r.exit() != 0 && r.exit() != 44) throw new IllegalStateException("security delete-generic-password failed (" + r.exit() + ")");
        }
    }

    /** Linux: the Secret Service (GNOME Keyring, KWallet) through libsecret's `secret-tool`, which reads the secret from stdin. */
    static final class SecretTool extends CommandCredentialStore {
        SecretTool(Runner r) { super(r); }
        @Override public String name() { return "Secret Service (secret-tool)"; }

        @Override public void write(String target, String secret) throws Exception {
            Result r = run(List.of("secret-tool", "store", "--label=CraftPhone sign-in", "application", "craftphone", "target", target), checkToken(secret));
            if (r.exit() != 0) throw new IllegalStateException("secret-tool store failed (" + r.exit() + ")");
        }

        @Override public String read(String target) throws Exception {
            Result r = run(List.of("secret-tool", "lookup", "application", "craftphone", "target", target), null);
            if (r.exit() != 0) return null; // lookup exits 1 when nothing matches
            return r.stdout().isEmpty() ? null : r.stdout().strip();
        }

        @Override public void delete(String target) throws Exception {
            run(List.of("secret-tool", "clear", "application", "craftphone", "target", target), null);
        }
    }
}
