package dev.craftphone.apps;

import com.google.gson.JsonObject;
import dev.craftphone.net.BackendClient;
import dev.craftphone.net.MinecraftLink;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.function.Consumer;

/** Settings > Privacy & status: who can find you and what they see. Stored on the CraftPhone server. */
final class PrivacySection {
    private PrivacySection() {}

    static int render(Ui ui, Rect col, Consumer<String> say) {
        PhoneOS os = PhoneOS.get();
        int x = col.x(), w = col.w(), y = col.y();
        if (!os.backend().signedIn()) {
            y += ui.wrapped("Sign in (Account app) to choose who can find you and what they see.", x, y, w, ui.theme.muted());
            return y + 4;
        }
        JsonObject me = os.backend().me();
        JsonObject p = me != null && me.has("privacy") ? me.getAsJsonObject("privacy") : new JsonObject();
        y = choice(ui, x, y, w, "Who can find me", p, "discoverable",
                new String[]{"everyone", "friends_of_friends", "nobody"}, new String[]{"Anyone", "Friends of friends", "Only friends"}, say);
        y = choice(ui, x, y, w, "Who sees my status", p, "showStatus",
                new String[]{"everyone", "friends", "nobody"}, new String[]{"Anyone", "Friends", "Nobody"}, say);
        y = choice(ui, x, y, w, "Who sees my Minecraft server", p, "shareServer",
                new String[]{"nobody", "friends", "everyone"}, new String[]{"Nobody", "Friends", "Anyone"}, say);
        y = toggle(ui, x, y, w, "Show 'In Minecraft' / 'On phone'", p, "showActivity", say);
        y = toggle(ui, x, y, w, "Show mutual friends", p, "showMutuals", say);
        y = toggle(ui, x, y, w, "Appear in 'Recently met'", p, "allowEncounters", say);
        y = toggle(ui, x, y, w, "Others see the phone in my hand", p, "showHeldPhone", say);
        y = toggle(ui, x, y, w, "Accept friend requests", p, "allowRequests", say);
        y += ui.wrapped("'Invisible' (Account app) always looks offline. Your server address is only sent if you share it.",
                x, y, w, ui.theme.muted()) + 6;

        ui.muted("Minecraft account", x, y); y += 11;
        boolean linked = me.has("minecraftVerified") && me.get("minecraftVerified").getAsBoolean();
        if (linked) {
            ui.text(ui.trim(AccountApp.str(me, "minecraftName") + "  ✔ verified by Mojang", w), x, y, ui.theme.success()); y += 12;
            ui.button(new Rect(x, y, w, 15), "Unlink", () -> MinecraftLink.unlink().whenComplete((r, e) -> say.accept(e != null ? BackendClient.message(e) : "Unlinked.")));
            y += 19;
        } else {
            y += ui.wrapped("Link to show your Minecraft name and skin, be found by it, and see friends' phones on servers without the companion.",
                    x, y, w, ui.theme.muted()) + 2;
            ui.button(new Rect(x, y, w, 15), "Link this Minecraft account", true, () -> {
                say.accept("Asking Mojang to confirm...");
                MinecraftLink.link().whenComplete((r, e) -> say.accept(e != null ? BackendClient.message(e) : "Linked and verified."));
            });
            y += 19;
            y += ui.wrapped("Uses this game's own sign-in with Mojang, like joining a server. CraftPhone never sees your password or login token.",
                    x, y, w, ui.theme.muted()) + 4;
        }
        return y;
    }

    private static int choice(Ui ui, int x, int y, int w, String label, JsonObject p, String key, String[] values, String[] labels, Consumer<String> say) {
        ui.muted(label, x, y);
        y += 10;
        String cur = AccountApp.str(p, key);
        int bw = (w - 2 * (values.length - 1)) / values.length;
        for (int i = 0; i < values.length; i++) {
            String v = values[i];
            ui.button(new Rect(x + i * (bw + 2), y, bw, 14), ui.trim(labels[i], bw - 4), v.equals(cur), () -> save(key, v, say));
        }
        return y + 18;
    }

    private static int toggle(Ui ui, int x, int y, int w, String label, JsonObject p, String key, Consumer<String> say) {
        boolean on = p.has(key) && p.get(key).getAsBoolean();
        ui.toggle(new Rect(x, y, w, 18), label, on, () -> save(key, !on, say));
        return y + 21;
    }

    private static void save(String key, Object value, Consumer<String> say) {
        PhoneOS os = PhoneOS.get();
        JsonObject b = new JsonObject();
        if (value instanceof Boolean v) b.addProperty(key, v); else b.addProperty(key, (String) value);
        if (key.equals("shareServer")) { os.settings().shareServerAddress = !"nobody".equals(value); os.saveSettings(); }
        os.backend().patch("/api/v1/users/me", b).whenComplete((r, e) -> {
            if (e != null) say.accept(BackendClient.message(e));
            else os.backend().updateMe(r.getAsJsonObject());
        });
    }
}
