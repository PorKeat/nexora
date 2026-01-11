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

    private static MockHttpServletRequest request(String path, String remoteAddress) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(remoteAddress);
        return request;
    }
}
