package dev.craftphone.e2ee;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.craftphone.net.BackendClient.ApiException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The backend's encryption rules in memory (the real ones are tested in the backend and in the live game tests). Everything it receives is kept in {@link #seen}. */
final class FakeServer {
    static final class Dev { String id; long user; String key, last; final List<String> packages = new ArrayList<>(); boolean signedIn = true; }

    final Map<String, Dev> devices = new LinkedHashMap<>();
    final Set<Long> members = new LinkedHashSet<>();
    final List<JsonObject> log = new ArrayList<>();
    final Map<String, Long> since = new LinkedHashMap<>();
    final Map<String, JsonObject> messages = new LinkedHashMap<>();
    final StringBuilder seen = new StringBuilder();
    long generation, epoch;
    int requests;
    Runnable beforeNextPost; // lets a test slip something in between a client's check and its request
    boolean loseNextReply;
    boolean cutOff; // promises more after every page and then fails

    /** One signed-in session of a user. */
    E2ee.Http session(long user) {
        String[] device = new String[1];
        return (method, path, body) -> {
            synchronized (this) {
                requests++;
                if (body != null) seen.append(body).append('\n');
                if (path.equals("/api/v1/e2ee/device")) { device[0] = body.get("deviceId").getAsString(); return register(user, body); }
                if (beforeNextPost != null && method.equals("POST")) { Runnable r = beforeNextPost; beforeNextPost = null; r.run(); }
                if (!members.contains(user)) throw new ApiException(404, "not_found", "Conversation not found");
                JsonElement r = path.contains("/messages") ? message(method, user, device[0], body, path)
                        : path.endsWith("/commits") ? commit(user, device[0], body)
                        : path.endsWith("/key-packages") ? claim(body)
                        : state(device[0], Long.parseLong(path.substring(path.indexOf("after=") + 6)));
                if (loseNextReply && method.equals("POST")) { loseNextReply = false; throw new ApiException(0, "network", "Cannot reach the CraftPhone server"); }
                return r;
            }
        };
    }

    private JsonObject register(long user, JsonObject b) {
        Dev d = devices.computeIfAbsent(b.get("deviceId").getAsString(), k -> new Dev());
        d.id = b.get("deviceId").getAsString(); d.user = user; d.key = b.get("signatureKey").getAsString(); d.last = b.get("lastResort").getAsString();
        b.getAsJsonArray("keyPackages").forEach(p -> d.packages.add(p.getAsString()));
        JsonObject r = new JsonObject();
        r.addProperty("keyPackages", d.packages.size());
        return r;
    }

    private List<Dev> active() { return devices.values().stream().filter(d -> d.signedIn && members.contains(d.user)).toList(); }

    private JsonObject state(String device, long after) {
        JsonObject s = new JsonObject();
        s.addProperty("generation", generation);
        s.addProperty("epoch", epoch);
        JsonArray ds = new JsonArray();
        for (Dev d : active()) { JsonObject o = new JsonObject(); o.addProperty("id", d.id); o.addProperty("userId", d.user); o.addProperty("signatureKey", d.key); ds.add(o); }
        s.add("devices", ds);
        s.add("since", since.containsKey(device) ? new com.google.gson.JsonPrimitive(since.get(device)) : JsonNull.INSTANCE);
        JsonArray es = new JsonArray();
        List<JsonObject> page = log.stream().filter(e -> e.get("id").getAsLong() > after).limit(5).toList();
        if (cutOff && page.isEmpty()) throw new ApiException(0, "network", "Cannot reach the CraftPhone server");
        page.forEach(es::add);
        s.add("entries", es);
        s.addProperty("more", cutOff || page.size() == 5);
        s.add("afterAt", log.stream().filter(e -> e.get("id").getAsLong() == after).findFirst().map(e -> e.get("at")).orElse(JsonNull.INSTANCE));
        return s;
    }

    private JsonArray claim(JsonObject b) {
        JsonArray out = new JsonArray();
        for (JsonElement e : b.getAsJsonArray("devices")) {
            Dev d = devices.get(e.getAsString());
            JsonObject o = new JsonObject();
            o.addProperty("deviceId", d.id);
            o.addProperty("userId", d.user);
            o.addProperty("keyPackage", d.packages.isEmpty() ? d.last : d.packages.removeFirst());
            out.add(o);
        }
        return out;
    }

    private JsonObject commit(long user, String device, JsonObject b) {
        boolean fresh = !b.has("commit");
        if (b.get("generation").getAsLong() != generation || !fresh && (b.get("epoch").getAsLong() != epoch || !since.containsKey(device))) throw new ApiException(409, "stale_epoch", "");
        List<String> roster = b.getAsJsonArray("devices").asList().stream().map(JsonElement::getAsString).toList(), ok = active().stream().map(d -> d.id).toList();
        if (!ok.containsAll(roster)) throw new ApiException(409, "members_changed", "");
        if (fresh) { generation++; epoch = 1; since.clear(); } else epoch++;
        JsonObject e = entry(fresh ? "welcome" : "commit", user, device);
        e.addProperty("epoch", epoch);
        if (!fresh) e.add("data", b.get("commit"));
        if (b.has("welcome")) e.add("welcome", b.get("welcome"));
        since.keySet().retainAll(roster);
        roster.forEach(d -> since.putIfAbsent(d, e.get("id").getAsLong()));
        return e;
    }

    JsonObject entry(String kind, long user, String device) {
        JsonObject e = new JsonObject();
        e.addProperty("id", log.isEmpty() ? 1 : log.getLast().get("id").getAsLong() + 1);
        e.addProperty("at", System.nanoTime());
        e.addProperty("kind", kind);
        e.addProperty("generation", generation);
        e.addProperty("epoch", epoch);
        e.addProperty("senderId", user);
        e.addProperty("deviceId", device);
        log.add(e);
        return e;
    }

    private JsonObject message(String method, long user, String device, JsonObject b, String path) {
        String cid = b.get("clientId").getAsString();
        if (messages.containsKey(cid)) return messages.get(cid).deepCopy();
        if (!b.has("e2ee")) throw new ApiException(409, "encryption_required", "");
        JsonObject c = b.getAsJsonObject("e2ee");
        if (c.get("generation").getAsLong() != generation || c.get("epoch").getAsLong() != epoch || !since.containsKey(device)) throw new ApiException(409, "stale_epoch", "");
        if (!active().stream().map(d -> d.id).toList().containsAll(since.keySet())) throw new ApiException(409, "members_changed", "");
        long id = method.equals("PATCH") ? Long.parseLong(path.substring(path.lastIndexOf('/') + 1)) : 100 + messages.size();
        JsonObject e = entry(method.equals("PATCH") ? "edit" : "message", user, device);
        e.addProperty("clientId", cid);
        e.addProperty("messageId", id);
        e.add("replyToId", b.has("replyToId") ? b.get("replyToId") : JsonNull.INSTANCE);
        e.add("data", c.get("data"));
        JsonObject m = new JsonObject();
        m.addProperty("id", id);
        m.addProperty("conversationId", 7);
        m.addProperty("body", "");
        m.addProperty("encrypted", true);
        m.addProperty("deleted", false);
        if (method.equals("POST")) messages.put(cid, m);
        return m.deepCopy();
    }
}
