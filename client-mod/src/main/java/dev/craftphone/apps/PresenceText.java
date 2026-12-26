package dev.craftphone.apps;

import com.google.gson.JsonObject;
import dev.craftphone.net.ServerChat;

/**
 * Presence wording. CraftPhone presence (account connected) and Minecraft presence (actually in a game, as the
 * player's own client reports it) are always described separately; missing fields mean "hidden", never "yes".
 */
public final class PresenceText {
    private PresenceText() {}

    private static boolean flag(JsonObject u, String k) { return u.has(k) && !u.get(k).isJsonNull() && u.get(k).getAsBoolean(); }

    /** "Online", "Away", "Busy" or "Offline" (offline also covers invisible and hidden statuses). */
    public static String status(JsonObject u) {
        if (!flag(u, "online")) return "Offline";
        String s = AccountApp.str(u, "status");
        return s.equals("away") ? "Away" : s.equals("busy") ? "Busy" : "Online";
    }

    /** Minecraft line, or null if the user hides it or is offline. */
    public static String minecraft(JsonObject u) {
        if (!flag(u, "online") || !u.has("inMinecraft")) return null;
        if (!flag(u, "inMinecraft")) return "Not in a game";
        String server = AccountApp.str(u, "server");
        return server.isEmpty() ? "In Minecraft" : "In Minecraft on " + server;
    }

    /** One line for lists: "Online - In Minecraft - Using CraftPhone". */
    public static String brief(JsonObject u) {
        if (ServerChat.isServer(u)) return "Minecraft server - " + status(u);
        StringBuilder b = new StringBuilder(status(u));
        String mc = minecraft(u);
        if (mc != null && flag(u, "inMinecraft")) b.append(" - ").append(mc);
        if (flag(u, "usingCraftPhone")) b.append(" - On phone");
        return b.toString();
    }
}
