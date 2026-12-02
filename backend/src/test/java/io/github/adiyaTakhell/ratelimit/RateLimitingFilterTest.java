package io.github.adiyaTakhell.ratelimit;

import io.github.adiyaTakhell.observability.LinkforgeMetrics;
import io.github.adiyaTakhell.observability.ObservabilityConstants;
import io.github.adiyaTakhell.security.SecurityResponseUtils;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RateLimitingFilterTest {

    private final JsonMapper objectMapper = SecurityResponseUtils.defaultJsonMapper();

    @Test
    @DisplayName("Permitted request proceeds down filter chain with X-RateLimit headers")
    void doFilter_Permitted_PassesThroughWithHeaders() throws Exception {
        RateLimiter rateLimiter = mock(RateLimiter.class);
        when(rateLimiter.getCapacity()).thenReturn(10L);
        when(rateLimiter.tryConsume("10.1.1.1")).thenReturn(RateLimitResult.permit(9L));

        RateLimitingFilter filter = new RateLimitingFilter(rateLimiter, new ClientIpResolver(false), objectMapper, true);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/public/urls/abc/clicks");
        request.setRemoteAddr("10.1.1.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        assertThat(response.getHeader(RateLimitingFilter.HEADER_RATE_LIMIT_LIMIT)).isEqualTo("10");
        assertThat(response.getHeader(RateLimitingFilter.HEADER_RATE_LIMIT_REMAINING)).isEqualTo("9");
    }

    @Test
    @DisplayName("Rejected request returns HTTP 429 JSON error with Retry-After and does not invoke chain")
    void doFilter_Rejected_Returns429WithErrorPayload() throws Exception {
        RateLimiter rateLimiter = mock(RateLimiter.class);
        when(rateLimiter.getCapacity()).thenReturn(5L);
        when(rateLimiter.tryConsume("10.1.1.2")).thenReturn(RateLimitResult.reject(0L, 1500L));

        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        LinkforgeMetrics metrics = new LinkforgeMetrics(meterRegistry);
        RateLimitingFilter filter = new RateLimitingFilter(rateLimiter, new ClientIpResolver(false), objectMapper, true, metrics);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/public/urls");
        request.setRemoteAddr("10.1.1.2");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(response.getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
        assertThat(response.getHeader(RateLimitingFilter.HEADER_RATE_LIMIT_LIMIT)).isEqualTo("5");
        assertThat(response.getHeader(RateLimitingFilter.HEADER_RATE_LIMIT_REMAINING)).isEqualTo("0");
        assertThat(meterRegistry.get(ObservabilityConstants.METRIC_RATE_LIMIT_REJECTIONS)
                .tag("method", "POST")
                .tag("endpoint", "/api/v1/public/urls")
                .counter()
                .count()).isEqualTo(1.0);

        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.get("status").asInt()).isEqualTo(429);
        assertThat(json.get("title").asText()).isEqualTo("Too Many Requests");
        assertThat(json.get("instance").asText()).isEqualTo("/api/v1/public/urls");
        assertThat(json.get("detail").asText()).contains("Rate limit exceeded");
    }

    @Test
    @DisplayName("Skips rate limiting for actuator health, OPTIONS preflights, and when disabled")
    void doFilter_SkipsExcludedRequests() throws Exception {
        RateLimiter rateLimiter = mock(RateLimiter.class);

        RateLimitingFilter disabledFilter = new RateLimitingFilter(rateLimiter, new ClientIpResolver(false), objectMapper, false);
        disabledFilter.doFilter(new MockHttpServletRequest("GET", "/abc"), new MockHttpServletResponse(), new MockFilterChain());

        RateLimitingFilter enabledFilter = new RateLimitingFilter(rateLimiter, new ClientIpResolver(false), objectMapper, true);
        enabledFilter.doFilter(new MockHttpServletRequest("GET", "/actuator/health"), new MockHttpServletResponse(), new MockFilterChain());
        enabledFilter.doFilter(new MockHttpServletRequest("OPTIONS", "/api/v1/urls"), new MockHttpServletResponse(), new MockFilterChain());

        verifyNoInteractions(rateLimiter);
    }
}
