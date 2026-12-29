package dev.craftphone.apps.games;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** A game between two friends as the server describes it, seen from this player. */
public record OnlineGame(long id, String type, String status, String reason, boolean invitedMe, boolean first, long otherId, String other, List<String> moves, long winner, long me) {
    public static OnlineGame of(JsonObject g, long me) {
        JsonObject a = g.getAsJsonObject("first"), b = g.getAsJsonObject("second");
        boolean first = a.get("id").getAsLong() == me;
        JsonObject other = first ? b : a;
        List<String> moves = new ArrayList<>();
        for (JsonElement m : g.getAsJsonArray("moves")) moves.add(m.getAsString());
        boolean won = g.has("winnerId") && !g.get("winnerId").isJsonNull();
        return new OnlineGame(g.get("id").getAsLong(), g.get("type").getAsString(), g.get("status").getAsString(), g.has("reason") && !g.get("reason").isJsonNull() ? g.get("reason").getAsString() : "",
                g.get("inviterId").getAsLong() != me, first, other.get("id").getAsLong(), other.get("displayName").getAsString(), List.copyOf(moves), won ? g.get("winnerId").getAsLong() : 0, me);
    }

    public static String name(String type) { return type.equals("chess") ? "Chess" : "Tic-tac-toe"; }

    public boolean active() { return status.equals("active"); }
    public boolean invited() { return status.equals("invited"); }
    public boolean finished() { return status.equals("finished"); }
    public boolean myTurn() { return active() && (moves.size() % 2 == 0) == first; }

    public String state() {
        return switch (status) {
            case "invited" -> invitedMe ? other + " wants to play" : "Waiting for " + other;
            case "active" -> myTurn() ? "Your turn" : other + "'s turn";
            case "declined" -> invitedMe ? "You declined" : other + " declined";
            case "cancelled" -> "Invitation taken back";
            default -> (winner == 0 ? "Draw" : winner == me ? "You won" : other + " won") + (reason.isEmpty() ? "" : " - " + reason);
        };
    }

    /** What the other player has just done, for a notification; null when it was this player or nothing worth telling. */
    public String news() {
        if (invited()) return invitedMe ? "wants to play " + name(type).toLowerCase() : null;
        if (status.equals("declined")) return invitedMe ? null : "doesn't want to play now";
        if (active()) return moves.isEmpty() ? (invitedMe ? null : "accepted your " + name(type).toLowerCase() + " game") : myTurn() ? "made a move. Your turn!" : null;
        if (!finished()) return null;
        boolean otherActed = reason.equals("resigned") ? winner == me : (moves.size() % 2 == 1) != first;
        return !otherActed ? null : winner == 0 ? "ended the game in a draw" : winner == me ? "gave up. You won!" : "won the game";
    }
}
