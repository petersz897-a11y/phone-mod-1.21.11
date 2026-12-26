package dev.craftphone.net;

/** Picks the {@link CredentialStore} of the computer the game runs on. */
public final class SystemCredentialStore {
    private SystemCredentialStore() {}

    /** The store for this operating system, or null when there is none to try. */
    public static CredentialStore get() {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (os.contains("win")) return new WindowsCredentialStore();
        if (os.contains("mac")) return new CommandCredentialStore.MacKeychain(new CommandCredentialStore.SystemRunner());
        if (os.contains("linux") || os.contains("bsd")) return new CommandCredentialStore.SecretTool(new CommandCredentialStore.SystemRunner());
        return null;
    }
}
