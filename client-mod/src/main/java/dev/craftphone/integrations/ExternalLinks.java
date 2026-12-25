package dev.craftphone.integrations;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Web addresses from what a player types. Nothing here, or anywhere in CraftPhone, opens a page outside the game. */
public final class ExternalLinks {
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
}
