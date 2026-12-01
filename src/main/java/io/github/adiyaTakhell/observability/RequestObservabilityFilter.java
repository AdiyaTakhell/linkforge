package io.github.adiyaTakhell.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Centralized servlet filter for request correlation (X-Request-Id + MDC),
 * sanitized request/response logging, and HTTP Micrometer metrics.
 * Runs ahead of the Spring Security filter chain so 401/403/429 responses are also observed.
 */
@Component
public class RequestObservabilityFilter extends OncePerRequestFilter implements Ordered {

    private static final Logger logger = LoggerFactory.getLogger(RequestObservabilityFilter.class);
    private static final Pattern SAFE_REQUEST_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{1,64}$");

    private final LinkforgeMetrics linkforgeMetrics;

    public RequestObservabilityFilter() {
        this(null);
    }

    @Autowired
    public RequestObservabilityFilter(@Autowired(required = false) LinkforgeMetrics linkforgeMetrics) {
        this.linkforgeMetrics = linkforgeMetrics;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String requestId = resolveOrGenerateRequestId(request.getHeader(ObservabilityConstants.HEADER_REQUEST_ID));
        String method = sanitizeControlChars(request.getMethod());
        String endpointPath = sanitizeEndpointPath(request.getRequestURI());

        // Set correlation header before downstream filters/handlers can flush the response buffer.
        response.setHeader(ObservabilityConstants.HEADER_REQUEST_ID, requestId);

        MDC.put(ObservabilityConstants.MDC_REQUEST_ID, requestId);
        MDC.put(ObservabilityConstants.MDC_HTTP_METHOD, method);
        MDC.put(ObservabilityConstants.MDC_ENDPOINT, endpointPath);

        long startNanos = System.nanoTime();
        boolean unhandledException = false;
        try {
            filterChain.doFilter(request, response);
        } catch (Throwable ex) {
            unhandledException = true;
            throw ex;
        } finally {
            try {
                long durationNanos = Math.max(0L, System.nanoTime() - startNanos);
                long responseTimeMs = TimeUnit.NANOSECONDS.toMillis(durationNanos);
                int statusCode = resolveStatusCode(response, unhandledException);

                MDC.put(ObservabilityConstants.MDC_STATUS_CODE, String.valueOf(statusCode));
                MDC.put(ObservabilityConstants.MDC_RESPONSE_TIME_MS, String.valueOf(responseTimeMs));

                logRequestCompletion(statusCode, unhandledException);

                if (linkforgeMetrics != null) {
                    String metricEndpoint = resolveMetricEndpoint(request, endpointPath);
                    linkforgeMetrics.recordHttpRequest(method, metricEndpoint, statusCode, durationNanos);
                }
            } finally {
                clearObservabilityMdc();
            }
        }
    }

    private void logRequestCompletion(int statusCode, boolean unhandledException) {
        if (unhandledException || statusCode >= HttpServletResponse.SC_INTERNAL_SERVER_ERROR) {
            logger.error("HTTP request failed");
        } else if (statusCode >= HttpServletResponse.SC_BAD_REQUEST) {
            logger.warn("HTTP request completed with client error");
        } else {
            logger.info("HTTP request completed");
        }
    }

    private static String resolveMetricEndpoint(HttpServletRequest request, String fallbackPath) {
        Object bestPattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (bestPattern != null) {
            String patternStr = bestPattern.toString();
            if (!patternStr.isBlank()) {
                return patternStr;
            }
        }
        return fallbackPath;
    }

    private static int resolveStatusCode(HttpServletResponse response, boolean unhandledException) {
        int status = response.getStatus();
        if (unhandledException && status < HttpServletResponse.SC_BAD_REQUEST) {
            return HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        }
        return status;
    }

    static String resolveOrGenerateRequestId(String headerValue) {
        if (headerValue != null) {
            String trimmed = headerValue.trim();
            if (SAFE_REQUEST_ID_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return UUID.randomUUID().toString();
    }

    private static String sanitizeEndpointPath(String requestUri) {
        if (requestUri == null || requestUri.isBlank()) {
            return "/";
        }
        return sanitizeControlChars(requestUri);
    }

    private static String sanitizeControlChars(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\r', '_').replace('\n', '_').replace('\t', '_');
    }

    private static void clearObservabilityMdc() {
        MDC.remove(ObservabilityConstants.MDC_REQUEST_ID);
        MDC.remove(ObservabilityConstants.MDC_HTTP_METHOD);
        MDC.remove(ObservabilityConstants.MDC_ENDPOINT);
        MDC.remove(ObservabilityConstants.MDC_STATUS_CODE);
        MDC.remove(ObservabilityConstants.MDC_RESPONSE_TIME_MS);
    }
}
