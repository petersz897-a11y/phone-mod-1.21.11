package dev.craftphone.svc;

import java.util.Set;
import java.util.UUID;

/** What the call router needs from a voice chat server. Implemented by {@link SvcServerBridge} with Simple Voice Chat's API. */
public interface VoiceGroups {
    /** Connected to the voice chat with a compatible client, and voice chat not disabled by the player. */
    boolean eligible(UUID player);

    /**
     * Puts these players into the private group for this call (creating it), remembering each one's previous group.
     * Returns true only if, read back from the voice chat afterwards, every member is in that group.
     */
    boolean group(String callKey, Set<UUID> members);

    /** Takes the player out of any call group and back into their previous group if it still exists. */
    void release(UUID player);

    /** Players whose microphone audio must be dropped (CraftPhone mute in a voice chat group). */
    void setMuted(Set<UUID> muted);
}
