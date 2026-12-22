package dev.craftphone.svc;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.VersionParsingException;

/**
 * What CraftPhone knows about Simple Voice Chat, without touching its classes (safe when it is not installed).
 * Client-side connection state is only what the API reported through events; until an event arrives it is unknown.
 */
public final class SvcStatus {
    /** Oldest voice chat API this integration is compiled against and tested with. */
    public static final String MIN_API = "2.6.0";

    private SvcStatus() {}

    /** Simple Voice Chat mod present. */
    public static boolean installed() { return FabricLoader.getInstance().isModLoaded("voicechat"); }

    /** Version of the voice chat API mod ("voicechat_api", since API 2.6.0), or null if absent. */
    public static String apiVersion() {
        return FabricLoader.getInstance().getModContainer("voicechat_api").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse(null);
    }

    public static boolean apiCompatible() { return compatible(apiVersion()); }

    static boolean compatible(String version) {
        if (version == null) return false;
        try {
            SemanticVersion v = SemanticVersion.parse(version), min = SemanticVersion.parse(MIN_API);
            return v.compareTo(min) >= 0;
        } catch (VersionParsingException e) { return false; }
    }

    /** Set when an API call failed at runtime (e.g. an incompatible voice chat version): only this integration is disabled. */
    public static volatile String disabledReason;

    public static boolean usable() { return installed() && apiCompatible() && disabledReason == null; }

    // ---- client state, from the client API's events (null = no event yet = unknown) ----
    public static volatile Boolean clientConnected;
    public static volatile Boolean clientMuted;
    public static volatile Boolean clientDisabled;

    public static String text(Boolean b, String yes, String no) { return b == null ? "unknown" : b ? yes : no; }
}
