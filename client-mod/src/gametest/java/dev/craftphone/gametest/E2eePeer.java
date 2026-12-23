package dev.craftphone.gametest;

import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import dev.craftphone.e2ee.E2ee;
import dev.craftphone.net.BackendClient.ApiException;
import dev.craftphone.net.CredentialStore;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** The encryption of a scripted peer: the mod's own {@link E2ee} over plain HTTP, with its file key in memory only. */
final class E2eePeer {
    private E2eePeer() {}

    static E2ee open(HttpClient http, String base, String token, long id) throws Exception {
        Map<String, String> kept = new ConcurrentHashMap<>();
        CredentialStore memory = new CredentialStore() {
            public String name() { return "test memory"; }
            public void write(String target, String secret) { kept.put(target, secret); }
            public String read(String target) { return kept.get(target); }
            public void delete(String target) { kept.remove(target); }
        };
        E2ee e = new E2ee(id, Files.createTempDirectory("craftphone-peer"), memory, "peer", (method, path, body) -> {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString());
            var json = r.body().isBlank() ? JsonNull.INSTANCE : JsonParser.parseString(r.body());
            if (r.statusCode() < 400) return json;
            var error = json.getAsJsonObject();
            throw new ApiException(r.statusCode(), error.has("code") ? error.get("code").getAsString() : "error", r.body());
        }, conv -> { });
        e.start().get(20, TimeUnit.SECONDS);
        return e;
    }
}
