package dev.craftphone.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chats with a Minecraft server that runs the CraftPhone plugin. All its players write from the server's one account
 * and the plugin puts "[Player@Server] " in front, so the player's name is what that server says, not proven.
 */
public final class ServerChat {
    private static final Pattern AUTHOR = Pattern.compile("^\\[([^@\\]]{1,32}@[^\\]]{1,32})] ");
    private ServerChat() {}

    public static boolean isServer(JsonObject user) { return user != null && user.has("bridge") && user.get("bridge").getAsBoolean(); }

    /** The server in this chat, or null in a chat between phones. */
    public static JsonObject server(JsonObject conversation) {
        for (JsonElement m : conversation.has("members") ? conversation.getAsJsonArray("members") : new JsonArray()) if (isServer(m.getAsJsonObject())) return m.getAsJsonObject();
        return null;
    }

    /** "Steve@SomeSMP" for a message a player wrote, or null. */
    public static String author(JsonObject message) {
        if (!isServer(message.getAsJsonObject("sender")) || message.has("unreadable")) return null;
        Matcher m = AUTHOR.matcher(message.get("body").getAsString());
        return m.find() ? m.group(1) : null;
    }

    public static boolean muted(List<String> muted, JsonObject message) {
        String who = author(message);
        return who != null && muted.contains(key(who));
    }

    public static String key(String author) { return author.toLowerCase(Locale.ROOT); }

    /** What this phone can confirm to a server as received, or 0: the chat's last message, once it could be read here. */
    static long arrived(JsonObject conversation, long me) {
        if (server(conversation) == null || !conversation.has("lastMessage") || !conversation.get("lastMessage").isJsonObject()) return 0;
        JsonObject last = conversation.getAsJsonObject("lastMessage");
        long seq = last.get("seq").getAsLong();
        for (JsonElement e : conversation.getAsJsonArray("members")) {
            JsonObject m = e.getAsJsonObject();
            if (m.get("id").getAsLong() == me && m.has("deliveredSeq") && m.get("deliveredSeq").getAsLong() >= seq) return 0;
        }
        return last.has("unreadable") ? 0 : seq;
    }
}
