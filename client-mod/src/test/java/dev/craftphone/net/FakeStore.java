package dev.craftphone.net;

import java.util.HashMap;
import java.util.Map;

/** In-memory credential store that can be told to fail. */
final class FakeStore implements CredentialStore {
    final Map<String, String> data = new HashMap<>();
    boolean failWrite, failRead, corruptRead;

    @Override public String name() { return "Fake store"; }
    @Override public void write(String target, String secret) { if (failWrite) throw new IllegalStateException("denied"); data.put(target, secret); }
    @Override public String read(String target) {
        if (failRead) throw new IllegalStateException("locked");
        String v = data.get(target);
        return corruptRead && v != null ? v + "x" : v;
    }
    @Override public void delete(String target) { data.remove(target); }
}
