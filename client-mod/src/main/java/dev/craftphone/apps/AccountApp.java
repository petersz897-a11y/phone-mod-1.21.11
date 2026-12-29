package dev.craftphone.apps;

import com.google.gson.JsonObject;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.net.BackendClient;
import dev.craftphone.net.LocalServer;
import dev.craftphone.net.MinecraftLink;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;

/** Sign in, register, edit profile and sign out. The password is sent once over the connection and never stored. */
public final class AccountApp extends PhoneApp {
    private static final String[] STATUSES = {"online", "away", "busy", "invisible"};
    private final TextInput username = new TextInput(20, false).placeholder("Username");
    private final TextInput displayName = new TextInput(32, false).placeholder("Display name");
    private final TextInput password = new TextInput(128, false).masked(true).placeholder("Password (8+ characters)").onSubmit(s -> submit());
    private final TextInput invite = new TextInput(100, false).placeholder("Invite code, if you got one");
    private final TextInput bio = new TextInput(160, false).placeholder("Bio");
    private final TextInput statusMsg = new TextInput(60, false).placeholder("Status message");
    private boolean registering, busy, editing;
    private SecurityPage security; // open while not null
    private String message;

    private void submit() {
        if (busy) return;
        String u = username.get().strip(), p = password.get();
        if (!u.matches("[A-Za-z0-9_]{3,20}")) { message = "Usernames are 3-20 letters, digits or _."; return; }
        if (p.length() < 8) { message = "Passwords need at least 8 characters."; return; }
        busy = true;
        message = null;
        var f = registering ? os.backend().register(u, displayName.get().isBlank() ? u : displayName.get().strip(), p, invite.get()) : os.backend().login(u, p);
        f.whenComplete((r, e) -> {
            busy = false;
            password.clear();
            message = e != null ? BackendClient.message(e) : null;
        });
    }

    private void saveProfile() {
        JsonObject b = new JsonObject();
        b.addProperty("displayName", displayName.get().strip());
        b.addProperty("bio", bio.get().strip());
        b.addProperty("statusMessage", statusMsg.get().strip());
        busy = true;
        os.backend().patch("/api/v1/users/me", b).whenComplete((r, e) -> {
            busy = false;
            if (e != null) { message = BackendClient.message(e); return; }
            os.backend().updateMe(r.getAsJsonObject());
            editing = false;
            message = "Profile saved.";
        });
    }

    private void setStatus(String s) {
        JsonObject b = new JsonObject();
        b.addProperty("status", s);
        os.backend().patch("/api/v1/users/me", b).whenComplete((r, e) -> {
            if (e != null) message = BackendClient.message(e);
            else os.backend().updateMe(r.getAsJsonObject());
        });
    }

    @Override public void render(Ui ui, Rect a) {
        BackendClient b = os.backend();
        if (!b.signedIn()) { security = null; renderSignIn(ui, a); return; }
        if (security != null) { security.render(ui, a, this::back); return; }
        JsonObject me = b.me();
        Rect body = AppHeader.draw(ui, a, "Account", null, editing ? "Save" : "Edit", editing ? this::saveProfile : () -> {
            editing = true;
            displayName.set(str(me, "displayName"));
            bio.set(str(me, "bio"));
            statusMsg.set(str(me, "statusMessage"));
        });
        int x = body.x() + 8, w = body.w() - 16, y = body.y();
        if (editing) {
            ui.input(new Rect(x, y, w, 16), displayName); y += 19;
            ui.input(new Rect(x, y, w, 16), bio); y += 19;
            ui.input(new Rect(x, y, w, 16), statusMsg); y += 19;
            ui.button(new Rect(x, y, w, 15), "Cancel", () -> editing = false); y += 19;
        } else {
            ui.scaled(ui.trim(str(me, "displayName"), w / 2), x, y, 1.5f, ui.theme.text()); y += 15;
            ui.muted("@" + str(me, "username"), x, y); y += 12;
            if (!str(me, "bio").isEmpty()) y += ui.wrapped(str(me, "bio"), x, y, w, ui.theme.text()) + 3;
            String state = switch (b.state()) { case ONLINE -> "Connected"; case CONNECTING -> LocalServer.starting() ? "Starting the server..." : "Connecting..."; default -> "Offline - " + (b.lastError() == null ? "retrying" : b.lastError()); };
            ui.fit(state, x, y, w, ui.theme.muted()); y += 14;
            ui.muted("Status", x, y); y += 10;
            int sw = (w - 9) / 4;
            String cur = str(me, "status");
            for (int i = 0; i < 4; i++) {
                String s = STATUSES[i];
                ui.button(new Rect(x + i * (sw + 3), y, sw, 14), s.substring(0, 1).toUpperCase() + s.substring(1), s.equals(cur), () -> setStatus(s));
            }
            y += 20;
        }
        if (!b.sessionSaved() && b.sessionProblem() != null) // no secure store: say so instead of writing the token to a file
            y += ui.wrapped(b.sessionProblem() + ", so you will need to sign in again after restarting Minecraft.", x, y, w, ui.theme.danger()) + 3;
        boolean mc = me.has("minecraftVerified") && me.get("minecraftVerified").getAsBoolean();
        if (mc) { ui.fit("Minecraft: " + str(me, "minecraftName") + " \u2714", x, y, w, ui.theme.muted()); y += 12; }
        else { // without the link, players on servers without the mod can't see each other's phones
            ui.button(new Rect(x, y, w, 15), "Link Minecraft account", true, () -> {
                message = "Asking Mojang to confirm...";
                MinecraftLink.link().whenComplete((r, e) -> message = e != null ? BackendClient.message(e) : "Linked and verified.");
            });
            y += 18;
            if (message != null) y += ui.wrapped(message, x, y, w, ui.theme.accent()) + 3;
            else { ui.fit("Players then see your phone", x, y, w, ui.theme.muted()); y += 12; }
        }
        int half = (w - 3) / 2;
        ui.button(new Rect(x, y, half, 15), "Discover", () -> os.open("discover"));
        ui.button(new Rect(x + half + 3, y, half, 15), "Friends", () -> os.open("friends")); y += 18;
        ui.button(new Rect(x, y, half, 15), "Privacy", () -> os.open("settings", "privacy"));
        ui.button(new Rect(x + half + 3, y, half, 15), "Security", () -> security = new SecurityPage()); y += 18;
        ui.button(new Rect(x, y, w, 15), "Server: " + os.settings().backendUrl, () -> os.open("settings", "account")); y += 18;
        ui.button(new Rect(x, y, w, 15), "Sign out", () -> { b.logout(); message = "Signed out."; });
        y += 20;
        if (mc && message != null) ui.wrapped(message, x, y, w, ui.theme.accent());
    }

    private void renderSignIn(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, registering ? "Create account" : "Sign in", null, null, null);
        int x = body.x() + 8, w = body.w() - 16, y = body.y();
        y += ui.wrapped("Separate from your Microsoft account. Never use that password here.", x, y, w, ui.theme.muted()) + 6;
        ui.input(new Rect(x, y, w, 16), username); y += 19;
        if (registering) { ui.input(new Rect(x, y, w, 16), displayName); y += 19; }
        if (registering) { ui.input(new Rect(x, y, w, 16), invite); y += 19; }
        ui.input(new Rect(x, y, w, 16), password); y += 21;
        ui.button(new Rect(x, y, w, 17), LocalServer.starting() ? "Starting the server..." : busy ? "Please wait..." : registering ? "Create account" : "Sign in", true, this::submit); y += 21;
        ui.button(new Rect(x, y, w, 15), registering ? "I have an account" : "Create an account", () -> { registering = !registering; message = null; }); y += 19;
        ui.fit("Server: " + os.settings().backendUrl, x, y, w, ui.theme.muted());
        ui.onClick(new Rect(x, y - 2, w, 11), () -> os.open("settings", "account"));
        y += 13;
        if (message != null) ui.wrapped(message, x, y, w, ui.theme.danger());
    }

    @Override public boolean back() {
        if (security == null) return false;
        security = null;
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (security == null) return false;
        security.scroll().scroll(amount);
        return true;
    }

    static String str(JsonObject o, String k) { return o != null && o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : ""; }
}
