package dev.craftphone.net;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ServerChatTest {
    private static JsonObject json(String s) { return JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject(); }
    private static JsonObject message(boolean server, String body) { return json("{'seq':7,'sender':{'id':9" + (server ? ",'bridge':true" : "") + "},'body':'" + body + "'}"); }

    @Test void onlyAServerNamesPlayers() {
        assertEquals("Steve@OneSMP", ServerChat.author(message(true, "[Steve@OneSMP] hi")));
        assertNull(ServerChat.author(message(true, "Steve is not here")));
        assertNull(ServerChat.author(message(false, "[Steve@OneSMP] pretending")));
    }

    @Test void mutesOnePlayerOnly() {
        List<String> muted = List.of(ServerChat.key("Steve@OneSMP"));
        assertTrue(ServerChat.muted(muted, message(true, "[STEVE@OneSMP] hi")));
        assertFalse(ServerChat.muted(muted, message(true, "[Bob@OneSMP] hi")));
        assertFalse(ServerChat.muted(muted, message(false, "[Steve@OneSMP] hi")));
    }

    @Test void confirmsOnlyWhatCanBeReadAndIsNews() {
        String members = "{'members':[{'id':1,'deliveredSeq':%d},{'id':9%s}],'lastMessage':{'seq':7%s}}";
        assertEquals(7, ServerChat.arrived(json(members.formatted(3, ",'bridge':true", "")), 1));
        assertEquals(0, ServerChat.arrived(json(members.formatted(7, ",'bridge':true", "")), 1), "already confirmed");
        assertEquals(0, ServerChat.arrived(json(members.formatted(3, ",'bridge':true", ",'unreadable':true")), 1));
        assertEquals(7, ServerChat.arrived(json(members.formatted(3, "", "")), 1), "friends too; the server hides it for invisible players");
        assertEquals(0, ServerChat.arrived(json("{'members':[{'id':9,'bridge':true}],'lastMessage':null}"), 1));
    }
}
