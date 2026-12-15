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
    private final TokenService tokens;

    public AuthInterceptor(TokenService tokens) { this.tokens = tokens; }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        String h = req.getHeader("Authorization");
        if (h == null || !h.startsWith("Bearer ")) throw ApiException.unauthorized("Sign in required");
        TokenService.Session s = tokens.resolveAccess(h.substring(7).trim())
                .orElseThrow(() -> ApiException.unauthorized("Session expired"));
        req.setAttribute(UID, s.userId());
        req.setAttribute(SID, s.id());
        return true;
    }
}
