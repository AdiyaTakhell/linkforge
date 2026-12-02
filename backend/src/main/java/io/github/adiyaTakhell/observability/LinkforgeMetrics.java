package io.github.adiyaTakhell.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Central Micrometer metrics instrumentation for HTTP traffic, errors,
 * rate-limit rejections, and URL shortener domain operations.
 */
@Component
public class LinkforgeMetrics {

    private static final Pattern SHORT_CODE_SEGMENT = Pattern.compile("^/[a-zA-Z0-9_-]{1,16}$");
    private static final Set<String> KNOWN_STATIC_ROUTES = Set.of(
            "/api/v1/auth/login",
            "/api/v1/auth/register",
            "/api/v1/public/urls",
            "/api/v1/urls",
            "/api/v1/client/stats",
            "/api/v1/client/urls",
            "/api/v1/admin/stats",
            "/api/v1/admin/urls",
            "/api/v1/admin/users",
            "/actuator",
            "/actuator/health",
            "/actuator/health/liveness",
            "/actuator/health/readiness",
            "/actuator/info",
            "/actuator/metrics",
            "/v3/api-docs",
            "/swagger-ui.html"
    );

    private final MeterRegistry meterRegistry;
    private final AtomicLong totalRequests = new AtomicLong(0L);
    private final AtomicLong errorRequests = new AtomicLong(0L);

    public LinkforgeMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        Gauge.builder(ObservabilityConstants.METRIC_HTTP_ERROR_RATE, this, LinkforgeMetrics::computeErrorRate)
                .description("Ratio of HTTP 4xx/5xx error responses to total HTTP requests")
                .register(meterRegistry);
    }

    public void recordHttpRequest(String method, String endpointPattern, int statusCode, long durationNanos) {
        String safeMethod = normalizeMethod(method);
        String safeEndpoint = normalizeEndpoint(endpointPattern);
        String statusTag = String.valueOf(statusCode);
        String outcomeTag = resolveOutcome(statusCode);

        Counter.builder(ObservabilityConstants.METRIC_HTTP_REQUESTS)
                .description("Total number of HTTP requests processed")
                .tag("method", safeMethod)
                .tag("endpoint", safeEndpoint)
                .tag("status", statusTag)
                .tag("outcome", outcomeTag)
                .register(meterRegistry)
                .increment();

        Timer.builder(ObservabilityConstants.METRIC_HTTP_REQUEST_DURATION)
                .description("HTTP request processing latency")
                .tag("method", safeMethod)
                .tag("endpoint", safeEndpoint)
                .tag("status", statusTag)
                .tag("outcome", outcomeTag)
                .register(meterRegistry)
                .record(Math.max(0L, durationNanos), TimeUnit.NANOSECONDS);

        totalRequests.incrementAndGet();

        if (statusCode >= 400) {
            errorRequests.incrementAndGet();
            String errorType = statusCode >= 500 ? "server_error" : "client_error";
            Counter.builder(ObservabilityConstants.METRIC_HTTP_ERRORS)
                    .description("Total number of HTTP 4xx and 5xx error responses")
                    .tag("method", safeMethod)
                    .tag("endpoint", safeEndpoint)
                    .tag("status", statusTag)
                    .tag("error.type", errorType)
                    .register(meterRegistry)
                    .increment();
        }
    }

    public void recordRateLimitRejection(String method, String endpointPath) {
        Counter.builder(ObservabilityConstants.METRIC_RATE_LIMIT_REJECTIONS)
                .description("Total number of requests rejected with HTTP 429 due to rate limiting")
                .tag("method", normalizeMethod(method))
                .tag("endpoint", normalizeEndpoint(endpointPath))
                .register(meterRegistry)
                .increment();
    }

    public void recordUrlCreated(boolean customCode, boolean authenticated) {
        Counter.builder(ObservabilityConstants.METRIC_URLS_CREATED)
                .description("Total number of shortened URLs created")
                .tag("type", customCode ? "custom" : "random")
                .tag("authenticated", String.valueOf(authenticated))
                .register(meterRegistry)
                .increment();
    }

    public void recordUrlRedirect(String outcome) {
        Counter.builder(ObservabilityConstants.METRIC_URLS_REDIRECTS)
                .description("Total number of short URL redirect lookups by outcome")
                .tag("outcome", outcome != null && !outcome.isBlank() ? outcome : "unknown")
                .register(meterRegistry)
                .increment();
    }

    public double computeErrorRate() {
        long total = totalRequests.get();
        if (total == 0L) {
            return 0.0d;
        }
        return (double) errorRequests.get() / (double) total;
    }

    /**
     * Normalizes an MVC pattern or raw URI path into a bounded-cardinality route template
     * so path parameters (such as short codes or user IDs) do not explode metric cardinality.
     */
    public static String normalizeEndpoint(String patternOrPath) {
        if (patternOrPath == null || patternOrPath.isBlank()) {
            return "UNKNOWN";
        }
        String trimmed = patternOrPath.trim();
        if (trimmed.contains("{")) {
            return stripPathVariableRegex(trimmed);
        }
        if (KNOWN_STATIC_ROUTES.contains(trimmed)) {
            return trimmed;
        }
        if (trimmed.startsWith("/api/v1/urls/")) {
            return trimmed.endsWith("/clicks")
                    ? "/api/v1/urls/{shortCode}/clicks"
                    : "/api/v1/urls/{shortCode}";
        }
        if (trimmed.startsWith("/api/v1/public/urls/") && trimmed.endsWith("/clicks")) {
            return "/api/v1/public/urls/{shortCode}/clicks";
        }
        if (trimmed.startsWith("/api/v1/client/urls/")) {
            return "/api/v1/client/urls/{shortCode}";
        }
        if (trimmed.startsWith("/api/v1/admin/urls/")) {
            return "/api/v1/admin/urls/{shortCode}";
        }
        if (trimmed.startsWith("/api/v1/admin/users/")) {
            return trimmed.endsWith("/role")
                    ? "/api/v1/admin/users/{userId}/role"
                    : "/api/v1/admin/users/{userId}";
        }
        if (trimmed.startsWith("/actuator/metrics/")) {
            return "/actuator/metrics/{requiredMetricName}";
        }
        if (trimmed.startsWith("/actuator/health/")) {
            return "/actuator/health/{component}";
        }
        if (trimmed.startsWith("/v3/api-docs/")) {
            return "/v3/api-docs/{group}";
        }
        if (trimmed.startsWith("/swagger-ui/")) {
            return "/swagger-ui/**";
        }
        if (SHORT_CODE_SEGMENT.matcher(trimmed).matches()) {
            return "/{shortCode}";
        }
        return "UNMAPPED";
    }

    private static String stripPathVariableRegex(String pattern) {
        StringBuilder sb = new StringBuilder(pattern.length());
        int i = 0;
        while (i < pattern.length()) {
            char c = pattern.charAt(i);
            if (c != '{') {
                sb.append(c);
                i++;
                continue;
            }
            int depth = 1;
            int colonIdx = -1;
            int j = i + 1;
            while (j < pattern.length() && depth > 0) {
                char inner = pattern.charAt(j);
                if (inner == '{') {
                    depth++;
                } else if (inner == '}') {
                    depth--;
                } else if (inner == ':' && depth == 1 && colonIdx == -1) {
                    colonIdx = j;
                }
                j++;
            }
            if (depth == 0 && colonIdx > i) {
                sb.append(pattern, i, colonIdx).append('}');
            } else {
                sb.append(pattern, i, j);
            }
            i = j;
        }
        return sb.toString();
    }

    private static String normalizeMethod(String method) {
        return (method == null || method.isBlank()) ? "UNKNOWN" : method.trim().toUpperCase();
    }

    private static String resolveOutcome(int statusCode) {
        if (statusCode >= 200 && statusCode < 300) {
            return "SUCCESS";
        }
        if (statusCode >= 300 && statusCode < 400) {
            return "REDIRECTION";
        }
        if (statusCode >= 400 && statusCode < 500) {
            return "CLIENT_ERROR";
        }
        if (statusCode >= 500) {
            return "SERVER_ERROR";
        }
        return "INFORMATIONAL";
    }
}
