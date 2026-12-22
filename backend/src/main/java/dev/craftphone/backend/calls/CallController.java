package dev.craftphone.backend.calls;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.RateLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/calls")
public class CallController {
    private final CallService calls;
    private final RateLimiter limiter;
    private final dev.craftphone.backend.video.VideoProps video;
    private final dev.craftphone.backend.common.Props props;

    public CallController(CallService calls, RateLimiter limiter, dev.craftphone.backend.video.VideoProps video, dev.craftphone.backend.common.Props props) {
        this.calls = calls;
        this.limiter = limiter;
        this.video = video;
        this.props = props;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> start(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        limiter.check("call:" + uid, 10, 60_000);
        if (!(body.get("conversationId") instanceof Number n)) throw ApiException.badRequest("invalid_request", "conversationId is required");
        boolean v = Boolean.TRUE.equals(body.get("video"));
        return calls.start(uid, n.longValue(), v, v ? Math.min(video.maxParticipants(), props.maxCallParticipants()) : props.maxCallParticipants());
    }

    @GetMapping
    public List<Map<String, Object>> history(@RequestAttribute(AuthInterceptor.UID) long uid) { return calls.history(uid); }

    @GetMapping("/active")
    public List<Map<String, Object>> active(@RequestAttribute(AuthInterceptor.UID) long uid) { return calls.active(uid); }

    @PostMapping("/{id}/join")
    public Map<String, Object> join(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) { return calls.join(uid, id); }

    @PostMapping("/{id}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decline(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) { calls.decline(uid, id); }

    @PostMapping("/{id}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) { calls.leave(uid, id); }

    @GetMapping("/{id}/route-key")
    public Map<String, Object> routeKey(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) { return calls.routeKey(uid, id); }

    @PostMapping("/{id}/mute")
    public Map<String, Object> mute(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        if (!(body.get("muted") instanceof Boolean m)) throw ApiException.badRequest("invalid_request", "muted is required");
        return calls.setMuted(uid, id, m);
    }
}
