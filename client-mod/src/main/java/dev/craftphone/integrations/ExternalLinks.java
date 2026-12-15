package dev.craftphone.integrations;

import net.minecraft.util.Util;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * Opens pages in the user's own browser (the honest fallback while embedded browsing is not built).
 * Only http/https and a short list of app schemes are allowed, so typed text can never launch a local file or program.
 */
public final class ExternalLinks {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final Set<String> APP_SCHEMES = Set.of("discord");

    private ExternalLinks() {}

    /** Turns what the user typed into a URL: a web address, or a search with the given engine template. */
    public static String resolve(String typed, String searchTemplate) {
        String t = typed.strip();
        if (t.isEmpty()) return null;
        if (t.matches("(?i)^https?://\\S+$")) return t;
        if (!t.contains(" ") && t.matches("^[\\w.-]+\\.[a-zA-Z]{2,}(:\\d+)?(/\\S*)?$")) return "https://" + t;
        return searchTemplate.replace("{q}", encode(t));
    }

    public static String encode(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    /** Returns null on success, or a user-facing reason it was refused. */
    public static String open(String url) {
        URI uri;
        try { uri = new URI(url); } catch (Exception e) { return "That is not a valid address."; }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean web = (scheme.equals("https") || scheme.equals("http")) && uri.getHost() != null;
        if (!web && !APP_SCHEMES.contains(scheme)) return "Only web addresses can be opened.";
        try {
            Util.getOperatingSystem().open(uri);
            return null;
        } catch (Exception e) {
            LOG.warn("[CraftPhone] Could not open {}", url, e);
            return "Your system could not open the link.";
        }
    }
}
