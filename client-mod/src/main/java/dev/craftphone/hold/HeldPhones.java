package dev.craftphone.hold;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which other players are holding a CraftPhone, as told by the server companion (same server, authoritative) or by
 * the backend's mutual-sighting check (linked accounts on servers without the companion). Cleared on disconnect.
 */
public final class HeldPhones {
    private HeldPhones() {}

    public record Remote(boolean screenOn, String source) {}

    private static final Map<UUID, Remote> REMOTE = new ConcurrentHashMap<>();

    public static void set(UUID player, boolean held, boolean screenOn, String source) {
        if (held) REMOTE.put(player, new Remote(screenOn, source));
        else REMOTE.remove(player);
    }

    /** Backend answers replace earlier backend answers but never override the companion. */
    public static void replaceFromBackend(Map<UUID, Boolean> holding) {
        REMOTE.entrySet().removeIf(e -> e.getValue().source().equals("backend") && !holding.getOrDefault(e.getKey(), false));
        holding.forEach((id, held) -> { if (held) REMOTE.putIfAbsent(id, new Remote(true, "backend")); });
    }

    public static Remote get(UUID player) { return REMOTE.get(player); }

    public static void clear() { REMOTE.clear(); }
}
