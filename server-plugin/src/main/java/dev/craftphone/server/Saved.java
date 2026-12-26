package dev.craftphone.server;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What must survive a restart: messages on their way in either direction, and who may write to whom.
 * shortcut: one small JSON file, rewritten on every change; use a database when thousands of messages wait at once.
 */
final class Saved {
    /** A message to a phone. It keeps its text until the relay has it, and stays without it until the phone does. {@code from} is null for the plugin's own notes. */
    static final class Out {
        String clientId = UUID.randomUUID().toString();
        UUID from;
        long to, at, seq;
        String toName, text;
    }

    /** Something a player has not seen yet: a phone's message, or the news that theirs failed ({@code contact} null). */
    record In(long message, UUID to, String contact, String text, long at) {}

    record Person(UUID id, String name) {}

    /** One phone's chat with this server. */
    static final class Talk {
        long read; // the last message handled here
        String partner; // who an answer without a name is for; "" when several players wrote, so it must be said
    }

    Map<String, Person> players = new HashMap<>(); // by lower-case name
    Map<UUID, Set<Long>> blocked = new HashMap<>();
    Map<UUID, String> lastContact = new HashMap<>();
    Map<Long, Talk> talks = new HashMap<>(); // by the phone's account
    List<Out> outbox = new ArrayList<>();
    List<In> inbox = new ArrayList<>();

    static Saved load(Path file) throws IOException {
        if (!Files.exists(file)) return new Saved();
        try {
            Saved s = new Gson().fromJson(Files.readString(file), Saved.class);
            if (s != null) return s;
        } catch (JsonParseException ignored) { } // set aside below
        Files.move(file, file.resolveSibling(file.getFileName() + ".damaged-" + UUID.randomUUID()), StandardCopyOption.ATOMIC_MOVE);
        return new Saved();
    }

    void save(Path file) throws IOException { KeyFile.writePrivately(file, new Gson().toJson(this)); }

    Talk talk(long phone) { return talks.computeIfAbsent(phone, k -> new Talk()); }
    boolean blocks(UUID player, long phone) { return blocked.getOrDefault(player, new HashSet<>()).contains(phone); }
}
