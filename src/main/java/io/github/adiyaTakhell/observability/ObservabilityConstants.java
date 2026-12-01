package io.github.adiyaTakhell.observability;

/**
 * Shared constants for structured logging, MDC correlation keys, HTTP headers,
 * and Micrometer metric names across LinkForge.
 */
public final class ObservabilityConstants {

    public static final String HEADER_REQUEST_ID = "X-Request-Id";

    public static final String MDC_REQUEST_ID = "requestId";
    public static final String MDC_HTTP_METHOD = "httpMethod";
    public static final String MDC_ENDPOINT = "endpoint";
    public static final String MDC_STATUS_CODE = "statusCode";
    public static final String MDC_RESPONSE_TIME_MS = "responseTimeMs";

    public static final String METRIC_HTTP_REQUESTS = "linkforge.http.requests";
    public static final String METRIC_HTTP_REQUEST_DURATION = "linkforge.http.request.duration";
    public static final String METRIC_HTTP_ERRORS = "linkforge.http.errors";
    public static final String METRIC_HTTP_ERROR_RATE = "linkforge.http.error.rate";
    public static final String METRIC_RATE_LIMIT_REJECTIONS = "linkforge.rate_limit.rejections";
    public static final String METRIC_URLS_CREATED = "linkforge.urls.created";
    public static final String METRIC_URLS_REDIRECTS = "linkforge.urls.redirects";

    private ObservabilityConstants() {
    }
}
