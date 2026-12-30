package dev.craftphone.apps;

import com.google.gson.JsonObject;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.app.Scroll;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;

/** Account > Password & security: change the password, sign out elsewhere, clear this computer, delete the account. */
final class SecurityPage {
    private static final int TO_TOP = 1000;
    private final BackendClient backend = PhoneOS.get().backend();
    private final TextInput current = new TextInput(64, false).placeholder("Current password").masked(true);
    private final TextInput next = new TextInput(64, false).placeholder("New password (8+)").masked(true);
    private final Scroll scroll = new Scroll();
    private String message, asked; // the action that waits for its second click
    private boolean busy, failed;

    Scroll scroll() { return scroll; }

    private void say(String text, Throwable e) {
        busy = false;
        failed = e != null;
        message = failed ? BackendClient.message(e) : text;
        current.clear();
        next.clear();
        scroll.scroll(TO_TOP); // the answer is shown there
    }

    private void changePassword() {
        if (next.get().length() < 8) { failed = true; message = "The new password needs at least 8 characters."; return; }
        JsonObject b = new JsonObject();
        b.addProperty("currentPassword", current.get());
        b.addProperty("newPassword", next.get());
        busy = true;
        backend.post("/api/v1/auth/password", b).whenComplete((r, e) -> say("Password changed. Your other devices are signed out.", e));
    }

    private void signOutOthers() {
        busy = true;
        backend.post("/api/v1/auth/sessions/revoke-others", null).whenComplete((r, e) -> say("Your other devices are signed out.", e));
    }

    private void clearComputer() {
        busy = true;
        backend.eraseAndSignOut().whenComplete((r, e) -> say("Messages and keys are removed from this PC.", e));
    }

    private void deleteAccount() {
        JsonObject b = new JsonObject();
        b.addProperty("password", current.get());
        busy = true;
        backend.delete("/api/v1/auth/account", b).whenComplete((r, e) -> {
            say("Your account is deleted.", e);
            if (e == null) backend.eraseAndSignOut().exceptionally(err -> { backend.logout(); return null; });
        });
    }

    void render(Ui ui, Rect a, Runnable back) {
        Rect body = AppHeader.draw(ui, a, "Security", back, null, null);
        ui.scrollClip(body, scroll);
        int x = body.x() + 8, w = body.w() - 16, y = body.y() - scroll.offset(), top = y;
        if (message != null) y += ui.wrapped(message, x, y, w, failed ? ui.theme.danger() : ui.theme.accent()) + 4;
        ui.input(new Rect(x, y, w, 16), current); y += 19;
        ui.input(new Rect(x, y, w, 16), next); y += 19;
        ui.button(new Rect(x, y, w, 15), busy ? "Please wait..." : "Change password", true, busy ? null : this::changePassword); y += 24;
        y = action(ui, x, y, w, "Sign out other devices", "Ends your sessions everywhere else.", this::signOutOthers);
        y = action(ui, x, y, w, "Clear this PC", "Signs out and erases your messages and keys here. They can't be brought back.", this::clearComputer);
        y = action(ui, x, y, w, "Delete account", "Type your password above first. Everything is gone for good.", this::deleteAccount);
        scroll.measure(y - top, body.h());
        ui.setClip(a);
    }

    /** A button that asks once more before it does something. */
    private int action(Ui ui, int x, int y, int w, String label, String explanation, Runnable run) {
        boolean ask = label.equals(asked);
        ui.button(new Rect(x, y, w, 15), ask ? "Really? Click again" : label, ask, busy ? null : () -> {
            asked = ask ? null : label;
            if (ask) run.run();
        });
        ui.mark("security:" + label, new Rect(x, y, w, 15));
        return y + 18 + ui.wrapped(explanation, x + 2, y + 18, w - 4, ui.theme.muted()) + 7;
    }
}
