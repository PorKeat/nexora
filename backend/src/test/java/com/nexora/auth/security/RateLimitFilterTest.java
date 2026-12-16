package com.nexora.auth.security;

import com.nexora.common.config.AppProperties;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimitFilterTest {

    @Test
    void limitsAuthAttemptsPerIp() throws Exception {
        AppProperties properties = new AppProperties();
        properties.getRateLimit().setAuthPer5Minutes(3);
        RateLimitFilter filter = new RateLimitFilter(properties, new SecurityErrorWriter(new ObjectMapper()));
        AtomicInteger passed = new AtomicInteger();
        FilterChain chain = (request, response) -> passed.incrementAndGet();

        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest request = request("/api/v1/auth/login", "203.0.113.10");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            assertEquals(200, response.getStatus());
        }
        MockHttpServletRequest blockedRequest = request("/api/v1/auth/login", "203.0.113.10");
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(blockedRequest, blocked, chain);
        assertEquals(429, blocked.getStatus());
        assertTrue(blocked.getContentAsString().contains("RATE_LIMITED"));
        assertTrue(blocked.getHeader("Retry-After") != null);
        assertEquals(3, passed.get());

        // A different client IP has an independent bucket.
        MockHttpServletRequest other = request("/api/v1/auth/login", "203.0.113.11");
        MockHttpServletResponse otherResponse = new MockHttpServletResponse();
        filter.doFilter(other, otherResponse, chain);
        assertEquals(200, otherResponse.getStatus());
        assertEquals(4, passed.get());
    }

    @Test
    void ignoresLeftmostForwardedForEntriesWhenBehindInternalProxy() throws Exception {
        AppProperties properties = new AppProperties();
        properties.getRateLimit().setAuthPer5Minutes(2);
        RateLimitFilter filter = new RateLimitFilter(properties, new SecurityErrorWriter(new ObjectMapper()));
        AtomicInteger passed = new AtomicInteger();
        FilterChain chain = (request, response) -> passed.incrementAndGet();

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest request = proxiedRequest("172.18.0.5", "203.0.113." + (i + 1) + ", 198.51.100.20");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            assertEquals(200, response.getStatus());
        }
        // Rotating the client-supplied leftmost entry must not escape the real client bucket.
        MockHttpServletRequest spoofed = proxiedRequest("172.18.0.5", "203.0.113.99, 198.51.100.20");
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(spoofed, blocked, chain);
        assertEquals(429, blocked.getStatus());
        assertEquals(2, passed.get());

        // A different nearest-proxy address is an independent client.
        MockHttpServletRequest other = proxiedRequest("172.18.0.5", "203.0.113.99, 198.51.100.21");
        MockHttpServletResponse otherResponse = new MockHttpServletResponse();
        filter.doFilter(other, otherResponse, chain);
        assertEquals(200, otherResponse.getStatus());
        assertEquals(3, passed.get());

        // A public direct peer cannot spoof its address with X-Forwarded-For at all.
        RateLimitFilter direct = new RateLimitFilter(properties, new SecurityErrorWriter(new ObjectMapper()));
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest request = request("/api/v1/auth/login", "203.0.113.40");
            request.addHeader("X-Forwarded-For", "198.51.100." + (i + 10));
            MockHttpServletResponse response = new MockHttpServletResponse();
            direct.doFilter(request, response, chain);
            assertEquals(200, response.getStatus());
        }
        MockHttpServletRequest directBlocked = request("/api/v1/auth/login", "203.0.113.40");
        directBlocked.addHeader("X-Forwarded-For", "198.51.100.77");
        MockHttpServletResponse directBlockedResponse = new MockHttpServletResponse();
        direct.doFilter(directBlocked, directBlockedResponse, chain);
        assertEquals(429, directBlockedResponse.getStatus());
        assertEquals(5, passed.get());
    }

    private static MockHttpServletRequest request(String path, String remoteAddress) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(remoteAddress);
        return request;
    }

    private static MockHttpServletRequest proxiedRequest(String proxyAddress, String forwardedFor) {
        MockHttpServletRequest request = request("/api/v1/auth/login", proxyAddress);
        request.addHeader("X-Forwarded-For", forwardedFor);
        return request;
    }
}
