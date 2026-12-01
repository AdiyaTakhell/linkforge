package io.github.adiyaTakhell.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class LinkforgeMetricsTest {

    @Test
    @DisplayName("Records request counts, response times, error counts, error rate, and rate-limit rejections")
    void recordsHttpAndDomainMetricsAccurately() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        LinkforgeMetrics metrics = new LinkforgeMetrics(registry);

        assertThat(registry.get(ObservabilityConstants.METRIC_HTTP_ERROR_RATE).gauge().value()).isZero();

        metrics.recordHttpRequest("GET", "/{shortCode:[a-zA-Z0-9_-]{1,16}}", 302, TimeUnit.MILLISECONDS.toNanos(5));
        metrics.recordHttpRequest("POST", "/api/v1/public/urls", 201, TimeUnit.MILLISECONDS.toNanos(15));
        metrics.recordHttpRequest("GET", "/missing-code", 404, TimeUnit.MILLISECONDS.toNanos(4));
        metrics.recordHttpRequest("POST", "/api/v1/public/urls", 429, TimeUnit.MILLISECONDS.toNanos(2));
        metrics.recordRateLimitRejection("POST", "/api/v1/public/urls");
        metrics.recordUrlCreated(false, false);
        metrics.recordUrlRedirect("hit");

        assertThat(registry.get(ObservabilityConstants.METRIC_HTTP_REQUESTS)
                .tag("endpoint", "/{shortCode}")
                .tag("status", "302")
                .counter()
                .count()).isEqualTo(1.0);

        assertThat(registry.get(ObservabilityConstants.METRIC_HTTP_REQUEST_DURATION)
                .tag("endpoint", "/api/v1/public/urls")
                .tag("status", "201")
                .timer()
                .count()).isEqualTo(1L);

        assertThat(registry.get(ObservabilityConstants.METRIC_HTTP_ERRORS)
                .tag("error.type", "client_error")
                .counters()
                .stream()
                .mapToDouble(c -> c.count())
                .sum()).isEqualTo(2.0);

        assertThat(registry.get(ObservabilityConstants.METRIC_HTTP_ERROR_RATE).gauge().value())
                .isCloseTo(0.5, within(0.0001));

        assertThat(registry.get(ObservabilityConstants.METRIC_RATE_LIMIT_REJECTIONS)
                .tag("method", "POST")
                .tag("endpoint", "/api/v1/public/urls")
                .counter()
                .count()).isEqualTo(1.0);

        assertThat(registry.get(ObservabilityConstants.METRIC_URLS_CREATED)
                .tag("type", "random")
                .tag("authenticated", "false")
                .counter()
                .count()).isEqualTo(1.0);

        assertThat(registry.get(ObservabilityConstants.METRIC_URLS_REDIRECTS)
                .tag("outcome", "hit")
                .counter()
                .count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Normalizes dynamic paths to bounded-cardinality endpoint templates")
    void normalizeEndpoint_PreventsHighCardinality() {
        assertThat(LinkforgeMetrics.normalizeEndpoint("/{shortCode:[a-zA-Z0-9_-]{1,16}}")).isEqualTo("/{shortCode}");
        assertThat(LinkforgeMetrics.normalizeEndpoint("/abc1234")).isEqualTo("/{shortCode}");
        assertThat(LinkforgeMetrics.normalizeEndpoint("/api/v1/urls/abc1234")).isEqualTo("/api/v1/urls/{shortCode}");
        assertThat(LinkforgeMetrics.normalizeEndpoint("/api/v1/urls/abc1234/clicks")).isEqualTo("/api/v1/urls/{shortCode}/clicks");
        assertThat(LinkforgeMetrics.normalizeEndpoint("/api/v1/admin/users/42/role")).isEqualTo("/api/v1/admin/users/{userId}/role");
        assertThat(LinkforgeMetrics.normalizeEndpoint("/wp-admin/random/path")).isEqualTo("UNMAPPED");
    }
}
