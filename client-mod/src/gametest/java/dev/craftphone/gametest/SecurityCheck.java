package dev.craftphone.gametest;

import dev.craftphone.net.BackendClient;
import dev.craftphone.os.PhoneOS;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BiConsumer;

/** Account > Security with real clicks and keys, on an account of its own: password, clearing this PC, deleting the account. */
final class SecurityCheck {
    private static final String OLD = "two-client-password", NEW = "another-password-1";
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final String base, name = "sec_" + System.currentTimeMillis() % 1_000_000;

    SecurityCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, String base) { this.ctx = ctx; this.check = check; this.base = base; }

    void run() {
        TwoClients.register(ctx, base, name, "Sam");
        check.accept(TwoClients.waitFor(ctx, () -> encFiles() > 0, 200), "the account has encrypted files on this PC");
        open();
        ctx.takeScreenshot("craftphone-67-security");
        type("Current password", "not-my-password");
        type("New password (8+)", NEW);
        TwoClients.click(ctx, "Change password");
        ctx.waitTicks(40);
        login(NEW, false, "a wrong current password changes nothing");
        login(OLD, true, "the old password still works");
        ctx.waitTicks(40);
        String trouble = ctx.computeOnClient(c -> PhoneOS.get().backend().encryptionNotice());
        check.accept(trouble == null, "signed in again, the encryption goes on with the files on this PC" + (trouble == null ? "" : ": " + trouble));
        open();
        type("Current password", OLD);
        type("New password (8+)", NEW);
        TwoClients.click(ctx, "Change password");
        ctx.waitTicks(40);
        check.accept(signedIn(), "still signed in after changing the password");
        login(OLD, false, "the old password no longer works");
        login(NEW, true, "the new password works");
        open();
        twice("Clear this PC");
        check.accept(TwoClients.waitFor(ctx, () -> !PhoneOS.get().backend().signedIn() && encFiles() == 0, 200), "Clear this PC: signed out, no encrypted file is left");
        login(NEW, true, "the account itself is still there");
        open();
        type("Current password", NEW);
        ctx.getInput().scroll(-20); // the mouse is still over the phone
        ctx.waitTicks(20);
        ctx.takeScreenshot("craftphone-67-security-end");
        twice("Delete account");
        check.accept(TwoClients.waitFor(ctx, () -> !PhoneOS.get().backend().signedIn(), 200), "Delete account: signed out");
        login(NEW, false, "the account is gone");
        ctx.setScreen(() -> null);
    }

    private boolean signedIn() { return ctx.computeOnClient(c -> PhoneOS.get().backend().signedIn()); }

    private void open() {
        TwoClients.openPhone(ctx, "profile", null);
        check.accept(TwoClients.click(ctx, "Security"), "opened Security");
        ctx.waitTicks(5);
    }

    private void type(String field, String text) {
        check.accept(TwoClients.click(ctx, "input:" + field), "clicked the field " + field);
        ctx.getInput().typeChars(text);
        ctx.waitTicks(2);
    }

    private void twice(String action) {
        for (int i = 0; i < 2; i++) check.accept(TwoClients.click(ctx, "security:" + action), action + ", click " + (i + 1));
    }

    private void login(String password, boolean works, String what) {
        ctx.runOnClient(c -> { if (PhoneOS.get().backend().signedIn()) PhoneOS.get().backend().logout(); });
        ctx.waitTicks(10);
        ctx.runOnClient(c -> PhoneOS.get().backend().login(name, password));
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().backend().state() == BackendClient.State.ONLINE, 100) == works, what);
    }

    /** Files of this PC's newest account folder only: other accounts keep theirs. */
    private static long encFiles() {
        try (var dirs = Files.list(PhoneOS.get().dir().resolve("e2ee"))) {
            Path newest = dirs.max(java.util.Comparator.comparingLong(p -> Long.parseLong(p.getFileName().toString().replaceAll(".*-", "")))).orElse(null);
            if (newest == null) return 0;
            try (var files = Files.list(newest)) { return files.filter(p -> p.toString().endsWith(".enc")).count(); }
        } catch (java.io.IOException e) { return 0; }
    }
}
