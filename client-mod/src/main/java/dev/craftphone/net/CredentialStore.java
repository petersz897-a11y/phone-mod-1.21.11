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

    /** The store for this operating system, or null when there is none to try. */
    static CredentialStore forThisSystem() {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (os.contains("win")) return new WindowsCredentialStore();
        if (os.contains("mac")) return new CommandCredentialStore.MacKeychain(new CommandCredentialStore.SystemRunner());
        if (os.contains("linux") || os.contains("bsd")) return new CommandCredentialStore.SecretTool(new CommandCredentialStore.SystemRunner());
        return null;
    }
}
