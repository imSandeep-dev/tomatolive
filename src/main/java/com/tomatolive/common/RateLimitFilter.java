package com.tomatolive.common;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RateLimitFilter extends OncePerRequestFilter {
    private final StringRedisTemplate redis;

    RateLimitFilter(StringRedisTemplate redis) { this.redis = redis; }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        int limit = limitFor(req);
        if (limit > 0 && !allow(req, limit)) {
            res.setStatus(429);
            res.setHeader("Retry-After", "60");
            res.setContentType("application/json");
            res.getWriter().write("{\"error\":{\"status\":429,\"message\":\"Too many requests\"}}");
            return;
        }
        chain.doFilter(req, res);
    }

    private int limitFor(HttpServletRequest req) {
        if (!"POST".equals(req.getMethod())) return 0;
        return switch (req.getRequestURI()) {
            case "/api/auth/login" -> 30;      // per IP per minute
            case "/api/support/ask" -> 20;
            default -> 0;
        };
    }

    private boolean allow(HttpServletRequest req, int limit) {
        try {
            String fwd = req.getHeader("X-Forwarded-For");
            String ip = fwd != null ? fwd.split(",")[0].trim() : req.getRemoteAddr();
            String key = "rl:" + req.getRequestURI() + ":" + ip + ":" + System.currentTimeMillis() / 60_000;
            Long n = redis.opsForValue().increment(key);
            if (n != null && n == 1) redis.expire(key, Duration.ofSeconds(90));
            return n == null || n <= limit;
        } catch (Exception e) {
            return true; // if Redis is down, do not block users
        }
    }
}