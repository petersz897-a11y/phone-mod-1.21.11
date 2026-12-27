package dev.craftphone.backend.common;

import dev.craftphone.backend.auth.TokenService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** Resolves "Authorization: Bearer <access token>" to a user id stored in the request attribute "uid". */
@Component
public class AuthInterceptor implements HandlerInterceptor {
    public static final String UID = "uid";
    public static final String SID = "sid";
    private static final int REQUESTS_PER_MINUTE = 1200; // far above what a phone needs; stops a runaway or hostile client
    private final TokenService tokens;
    private final RateLimiter limiter;

    public AuthInterceptor(TokenService tokens, RateLimiter limiter) { this.tokens = tokens; this.limiter = limiter; }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        String h = req.getHeader("Authorization");
        if (h == null || !h.startsWith("Bearer ")) throw ApiException.unauthorized("Sign in required");
        TokenService.Session s = tokens.resolveAccess(h.substring(7).trim())
                .orElseThrow(() -> ApiException.unauthorized("Session expired"));
        limiter.check("api:" + s.userId(), REQUESTS_PER_MINUTE, 60_000);
        req.setAttribute(UID, s.userId());
        req.setAttribute(SID, s.id());
        return true;
    }
}
