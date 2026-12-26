package dev.craftphone.server;

import java.net.URI;

/** What config.yml says, checked. */
record Settings(String url, String name, String secret, int perMinute, int maxLength, int incomingPerMinute, int keepTryingHours) {
    Settings {
        url = url == null ? "" : url.strip().replaceAll("/+$", "");
        URI u;
        try { u = URI.create(url); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("relay.url is not a valid address"); }
        if (u.getHost() == null || u.getHost().endsWith("example.com")) throw new IllegalArgumentException("relay.url is not set yet");
        boolean here = u.getHost().equals("localhost") || u.getHost().equals("127.0.0.1") || u.getHost().equals("[::1]");
        if (!"https".equals(u.getScheme()) && !(here && "http".equals(u.getScheme()))) throw new IllegalArgumentException("relay.url must start with https://, or the secret could be read on the way");
        if (name == null || !name.matches("[A-Za-z0-9_]{3,20}")) throw new IllegalArgumentException("relay.name must be 3-20 letters, digits or _");
        if (secret == null || secret.length() < 24) throw new IllegalArgumentException("relay.secret is not set yet");
        if (perMinute < 1 || incomingPerMinute < 1 || keepTryingHours < 1 || maxLength < 1 || maxLength > 2000) throw new IllegalArgumentException("a number under limits is out of range");
    }

    @Override public String toString() { return "Settings[" + name + " at " + url + "]"; } // never the secret
}
