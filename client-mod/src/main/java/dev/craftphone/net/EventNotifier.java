package dev.craftphone.net;

import com.google.gson.JsonObject;
import dev.craftphone.apps.MessagesApp;
import dev.craftphone.apps.games.GamesApp;
import dev.craftphone.apps.games.OnlineGame;
import dev.craftphone.os.PhoneOS;

/** Turns live server events into phone notifications, unless the user is already looking at them. */
final class EventNotifier {
    private EventNotifier() {}

    static void handle(PhoneOS os, BackendClient backend, JsonObject ev) {
        String type = ev.get("type").getAsString();
        JsonObject d = ev.has("data") && ev.get("data").isJsonObject() ? ev.getAsJsonObject("data") : new JsonObject();
        switch (type) {
            case "message.new" -> {
                long sender = d.getAsJsonObject("sender").get("id").getAsLong();
                if (sender == backend.myId()) return;
                String conv = d.get("conversationId").getAsString();
                if (MessagesApp.isViewing(conv) || ServerChat.muted(os.settings().mutedServerPlayers, d)) return;
                String who = d.getAsJsonObject("sender").get("displayName").getAsString();
                String body = os.settings().privatePreviews ? "New message" : d.get("body").getAsString();
                boolean encrypted = d.has("encrypted") && d.get("encrypted").getAsBoolean();
                os.notify("messages", !encrypted ? who + " (not encrypted)" : d.has("unknownKey") ? who + " (new safety number)" : who, body, conv);
            }
            case "friend.request" -> os.notify("friends", "Friend request",
                    d.getAsJsonObject("from").get("displayName").getAsString() + " wants to be friends", null);
            case "friend.accepted" -> os.notify("friends", "Friend added",
                    d.getAsJsonObject("user").get("displayName").getAsString() + " accepted your request", null);
            case "friend.rejected" -> os.notify("friends", "Friend request declined",
                    d.getAsJsonObject("user").get("displayName").getAsString() + " declined your request", null);
            case "gift.received" -> os.notify("gifts", "You received a gift",
                    d.getAsJsonObject("from").get("displayName").getAsString() + " sent you " + d.get("giftName").getAsString(), null);
            case "game.invited", "game.updated" -> {
                OnlineGame g = OnlineGame.of(d, backend.myId());
                String news = g.news();
                if (news != null && !GamesApp.isViewing(g.id())) os.notify("games", OnlineGame.name(g.type()), g.other() + " " + news, String.valueOf(g.id()));
            }
            default -> { }
        }
    }
}
