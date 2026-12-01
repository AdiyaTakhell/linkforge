package io.github.adiyaTakhell.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Resolves the client IP address from an incoming HTTP request.
 * Defaults to {@link HttpServletRequest#getRemoteAddr()} to prevent header spoofing;
 * proxy headers ({@code X-Forwarded-For}, {@code X-Real-IP}) are honored only when
 * explicitly enabled via {@code app.rate-limit.trust-proxy-headers}.
 */
@Component
public class ClientIpResolver {

    private static final String HEADER_X_FORWARDED_FOR = "X-Forwarded-For";
    private static final String HEADER_X_REAL_IP = "X-Real-IP";
    private static final String UNKNOWN_IP = "unknown";

    private final boolean trustProxyHeaders;

    public ClientIpResolver() {
        this(false);
    }

    @Autowired
    public ClientIpResolver(@Value("${app.rate-limit.trust-proxy-headers:false}") boolean trustProxyHeaders) {
        this.trustProxyHeaders = trustProxyHeaders;
    }

    /**
     * Resolves the normalized client IP address for rate limiting.
     *
     * @param request incoming HTTP request
     * @return non-blank client IP string
     */
    public String resolveClientIp(HttpServletRequest request) {
        if (request == null) {
            return UNKNOWN_IP;
        }

        if (trustProxyHeaders) {
            String forwardedFor = request.getHeader(HEADER_X_FORWARDED_FOR);
            if (StringUtils.hasText(forwardedFor)) {
                String firstHop = forwardedFor.split(",")[0].trim();
                if (StringUtils.hasText(firstHop) && !UNKNOWN_IP.equalsIgnoreCase(firstHop)) {
                    return normalizeIp(firstHop);
                }
            }

            String realIp = request.getHeader(HEADER_X_REAL_IP);
            if (StringUtils.hasText(realIp) && !UNKNOWN_IP.equalsIgnoreCase(realIp.trim())) {
                return normalizeIp(realIp);
            }
        }

        String remoteAddr = request.getRemoteAddr();
        return StringUtils.hasText(remoteAddr) ? normalizeIp(remoteAddr) : UNKNOWN_IP;
    }

    private static String normalizeIp(String ip) {
        String trimmed = ip.trim();
        if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length() > 2) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }
}
