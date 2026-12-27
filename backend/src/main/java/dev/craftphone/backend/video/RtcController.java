package dev.craftphone.backend.video;

import dev.craftphone.backend.calls.CallService;
import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.realtime.Presence;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * WebRTC signalling for video calls and for direct voice (kind "voice"). Media never passes through here: peers exchange offers, answers and ICE
 * candidates through the backend, then send DTLS-SRTP media directly (or via TURN). A signal is relayed only
 * between two users who have both joined the same live call.
 */
@RestController
@RequestMapping("/api/v1/calls")
public class RtcController {
    static final Set<String> KINDS = Set.of("offer", "answer", "candidate", "renegotiate", "state", "voice");
    static final int MAX_PAYLOAD_CHARS = 32 * 1024;

    private final CallService calls;
    private final Presence presence;
    private final RateLimiter limiter;
    private final VideoProps props;
    private final JsonMapper json;

    public RtcController(CallService calls, Presence presence, RateLimiter limiter, VideoProps props, JsonMapper json) {
        this.calls = calls; this.presence = presence; this.limiter = limiter; this.props = props; this.json = json;
    }

    @GetMapping("/ice")
    public Map<String, Object> ice(@RequestAttribute(AuthInterceptor.UID) long uid) {
        limiter.check("ice:" + uid, 30, 60_000);
        return IceServers.forUser(props, uid, System.currentTimeMillis());
    }

    @PostMapping("/{id}/signal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void signal(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id, @RequestBody JsonNode body) {
        limiter.check("rtc:" + uid, 600, 60_000);
        long to = body.path("to").asLong(-1);
        String kind = body.path("kind").asString("");
        JsonNode payload = body.path("payload");
        validate(kind, payload.isObject() ? json.writeValueAsString(payload) : null, uid, to);
        if (!calls.isJoined(id, uid) || !calls.isJoined(id, to)) throw ApiException.forbidden("not_in_call", "Both users must be in this call");
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("callId", id);
        ev.put("from", uid);
        ev.put("kind", kind);
        ev.put("payload", payload);
        presence.send(to, "rtc.signal", ev);
    }

    /** Shape checks that need no call state (unit-tested). */
    static void validate(String kind, String payloadJson, long from, long to) {
        if (!KINDS.contains(kind)) throw ApiException.badRequest("invalid_request", "kind must be one of " + KINDS);
        if (payloadJson == null) throw ApiException.badRequest("invalid_request", "payload must be an object");
        if (payloadJson.length() > MAX_PAYLOAD_CHARS) throw ApiException.badRequest("too_large", "payload too large");
        if (to <= 0 || to == from) throw ApiException.badRequest("invalid_request", "to must be another participant");
    }
}
