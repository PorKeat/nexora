package com.nexora.auth.security;

import com.nexora.common.config.AppProperties;
import com.nexora.common.web.RequestMeta;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded in-memory token buckets. Limits are per replica; a distributed adapter can replace this bean at scale.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final int MAX_BUCKETS = 20_000;

    private final AppProperties properties;
    private final SecurityErrorWriter errorWriter;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(AppProperties properties, SecurityErrorWriter errorWriter) {
        this.properties = properties;
        this.errorWriter = errorWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!properties.getRateLimit().isEnabled()) {
            chain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        if (!path.startsWith("/api/")) {
            chain.doFilter(request, response);
            return;
        }
        String method = request.getMethod();
        boolean safe = SAFE_METHODS.contains(method);
        String ip = RequestMeta.clientIp(request);
        AppProperties.RateLimit cfg = properties.getRateLimit();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        AuthPrincipal principal = authentication != null && authentication.getPrincipal() instanceof AuthPrincipal p ? p : null;

        String key;
        int capacity;
        long windowSeconds;
        if (path.equals("/api/v1/auth/login") || path.equals("/api/v1/auth/register")
                || path.equals("/api/v1/auth/cli/login")) {
            key = "auth:" + ip;
            capacity = cfg.getAuthPer5Minutes();
            windowSeconds = 300;
        } else if (path.equals("/api/v1/auth/forgot-password") || path.equals("/api/v1/auth/reset-password")) {
            key = "reset:" + ip;
            capacity = cfg.getPasswordResetPer15Minutes();
            windowSeconds = 900;
        } else if (principal != null) {
            if (!safe && path.startsWith("/api/v1/sync/")) {
                key = "sync:" + principal.userId() + ":" + (principal.tokenId() != null ? principal.tokenId() : principal.sessionId());
                capacity = cfg.getSyncMutationsPerMinute();
                windowSeconds = 60;
            } else if (!safe) {
                key = "mut:" + principal.userId();
                capacity = cfg.getMutationsPerMinute();
                windowSeconds = 60;
            } else {
                key = "read:" + principal.userId();
                capacity = cfg.getReadsPerMinute();
                windowSeconds = 60;
            }
        } else {
            key = "anon:" + ip;
            capacity = Math.max(30, cfg.getReadsPerMinute() / 4);
            windowSeconds = 60;
        }

        Retry retry = tryConsume(key, capacity, windowSeconds);
        if (!retry.allowed()) {
            response.setHeader("Retry-After", String.valueOf(retry.retryAfterSeconds));
            errorWriter.write(response, 429, "RATE_LIMITED", "Too many requests. Please slow down and try again shortly.");
            return;
        }
        chain.doFilter(request, response);
    }

    private Retry tryConsume(String key, int capacity, long windowSeconds) {
        long now = System.nanoTime();
        if (buckets.size() > MAX_BUCKETS) {
            long staleBefore = now - windowSeconds * 2_000_000_000L;
            buckets.entrySet().removeIf(e -> e.getValue().lastRefillNanos < staleBefore);
            if (buckets.size() > MAX_BUCKETS) {
                buckets.clear();
            }
        }
        double refillPerNano = (double) capacity / (windowSeconds * 1_000_000_000d);
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(capacity, now));
        synchronized (bucket) {
            long elapsed = Math.max(0, now - bucket.lastRefillNanos);
            bucket.tokens = Math.min(capacity, bucket.tokens + elapsed * refillPerNano);
            bucket.lastRefillNanos = now;
            if (bucket.tokens >= 1d) {
                bucket.tokens -= 1d;
                return new Retry(true, 0);
            }
            double deficit = 1d - bucket.tokens;
            long waitSeconds = Math.max(1, (long) Math.ceil(deficit / (refillPerNano * 1_000_000_000d)));
            return new Retry(false, waitSeconds);
        }
    }

    private record Retry(boolean allowed, long retryAfterSeconds) {
    }

    private static final class Bucket {
        double tokens;
        long lastRefillNanos;

        Bucket(double tokens, long lastRefillNanos) {
            this.tokens = tokens;
            this.lastRefillNanos = lastRefillNanos;
        }
    }
}
