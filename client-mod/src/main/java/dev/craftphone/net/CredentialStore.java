package dev.craftphone.net;

/**
 * An operating-system secret store (Windows Credential Manager, macOS Keychain, Secret Service on Linux).
 * Implementations never log secrets. Every method may throw when the store is missing or refuses.
 */
public interface CredentialStore {
    String name();
    void write(String target, String secret) throws Exception;
    /** The secret, or null when there is none under this target. */
    String read(String target) throws Exception;
    void delete(String target) throws Exception;
}
