package io.github.adiyaTakhell.ratelimit;

import io.github.adiyaTakhell.observability.LinkforgeMetrics;
import io.github.adiyaTakhell.security.SecurityResponseUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

/**
 * Servlet filter enforcing per-IP rate limiting in the Spring Security filter chain.
 */
@Component
public class RateLimitingFilter extends OncePerRequestFilter {

    private static final Logger logger = LoggerFactory.getLogger(RateLimitingFilter.class);
    static final String HEADER_RATE_LIMIT_LIMIT = "X-RateLimit-Limit";
    static final String HEADER_RATE_LIMIT_REMAINING = "X-RateLimit-Remaining";

    private final RateLimiter rateLimiter;
    private final ClientIpResolver clientIpResolver;
    private final JsonMapper jsonMapper;
    private final boolean enabled;
    private final LinkforgeMetrics linkforgeMetrics;

    public RateLimitingFilter(RateLimiter rateLimiter, ClientIpResolver clientIpResolver, JsonMapper jsonMapper) {
        this(rateLimiter, clientIpResolver, jsonMapper, true, null);
    }

    public RateLimitingFilter(
            RateLimiter rateLimiter,
            ClientIpResolver clientIpResolver,
            JsonMapper jsonMapper,
            boolean enabled) {
        this(rateLimiter, clientIpResolver, jsonMapper, enabled, null);
    }

    @Autowired
    public RateLimitingFilter(
            @Autowired(required = false) RateLimiter rateLimiter,
            @Autowired(required = false) ClientIpResolver clientIpResolver,
            @Autowired(required = false) JsonMapper jsonMapper,
            @Value("${app.rate-limit.enabled:true}") boolean enabled,
            @Autowired(required = false) LinkforgeMetrics linkforgeMetrics
    ) {
        this.rateLimiter = rateLimiter;
        this.clientIpResolver = clientIpResolver != null ? clientIpResolver : new ClientIpResolver();
        this.jsonMapper = jsonMapper != null ? jsonMapper : SecurityResponseUtils.defaultJsonMapper();
        this.enabled = enabled;
        this.linkforgeMetrics = linkforgeMetrics;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!enabled || rateLimiter == null) {
            return true;
        }
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        return path != null && (path.equals("/actuator/health")
                || path.startsWith("/actuator/health/")
                || path.equals("/actuator/info"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String clientIp = clientIpResolver.resolveClientIp(request);
        RateLimitResult result = rateLimiter.tryConsume(clientIp);

        response.setHeader(HEADER_RATE_LIMIT_LIMIT, String.valueOf(rateLimiter.getCapacity()));
        response.setHeader(HEADER_RATE_LIMIT_REMAINING, String.valueOf(result.remainingTokens()));

        if (!result.allowed()) {
            logger.warn("Rate limit exceeded on {} {}", request.getMethod(), request.getRequestURI());
            if (linkforgeMetrics != null) {
                linkforgeMetrics.recordRateLimitRejection(request.getMethod(), request.getRequestURI());
            }
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(result.retryAfterSeconds()));
            SecurityResponseUtils.writeErrorResponse(
                    request,
                    response,
                    jsonMapper,
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Rate limit exceeded. Please try again later."
            );
            return;
        }

        filterChain.doFilter(request, response);
    }
}
