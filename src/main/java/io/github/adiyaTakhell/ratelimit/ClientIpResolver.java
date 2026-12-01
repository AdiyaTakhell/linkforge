package io.github.adiyaTakhell.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves the client IP address from an incoming HTTP request.
 * Defaults to {@link HttpServletRequest#getRemoteAddr()} to prevent header spoofing;
 * proxy headers ({@code X-Forwarded-For}, {@code X-Real-IP}) are honored only when
 * explicitly enabled via {@code app.rate-limit.trust-proxy-headers} AND the immediate
 * peer {@code remoteAddr} is a trusted proxy (loopback/private/link-local/CGNAT).
 * When parsing {@code X-Forwarded-For}, hops are evaluated from right to left so a
 * client-injected leftmost value cannot bypass per-IP rate limiting.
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

        String rawRemoteAddr = request.getRemoteAddr();
        String remoteIp = parseValidIpOrNull(rawRemoteAddr);
        String fallbackRemote = remoteIp != null ? remoteIp
                : (StringUtils.hasText(rawRemoteAddr) ? normalizeIp(rawRemoteAddr) : UNKNOWN_IP);

        if (trustProxyHeaders && (remoteIp == null || isTrustedProxyIp(remoteIp))) {
            String forwardedClientIp = resolveFromForwardedFor(request.getHeader(HEADER_X_FORWARDED_FOR));
            if (forwardedClientIp != null) {
                return forwardedClientIp;
            }

            String realIp = parseValidIpOrNull(request.getHeader(HEADER_X_REAL_IP));
            if (realIp != null) {
                return realIp;
            }
        }

        return fallbackRemote;
    }

    private static String resolveFromForwardedFor(String forwardedFor) {
        if (!StringUtils.hasText(forwardedFor)) {
            return null;
        }
        String[] parts = forwardedFor.split(",");
        List<String> validHops = new ArrayList<>(parts.length);
        for (String part : parts) {
            String candidate = parseValidIpOrNull(part);
            if (candidate != null) {
                validHops.add(candidate);
            }
        }
        if (validHops.isEmpty()) {
            return null;
        }
        // Walk from right to left: reverse proxies append the peer IP to the right,
        // so the rightmost non-proxy hop is the true client IP (resistant to leftmost spoofing).
        for (int i = validHops.size() - 1; i >= 0; i--) {
            String hop = validHops.get(i);
            if (!isTrustedProxyIp(hop)) {
                return hop;
            }
        }
        // All hops are internal/trusted proxies; use the earliest hop in the internal chain.
        return validHops.getFirst();
    }

    private static String parseValidIpOrNull(String rawIp) {
        if (!StringUtils.hasText(rawIp)) {
            return null;
        }
        String normalized = normalizeIp(rawIp);
        if (!StringUtils.hasText(normalized) || UNKNOWN_IP.equalsIgnoreCase(normalized)) {
            return null;
        }
        try {
            InetAddress.ofLiteral(normalized);
            return normalized;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean isTrustedProxyIp(String ip) {
        try {
            InetAddress address = InetAddress.ofLiteral(ip);
            if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()) {
                return true;
            }
            byte[] bytes = address.getAddress();
            if (address instanceof Inet4Address && bytes.length == 4) {
                int first = bytes[0] & 0xFF;
                int second = bytes[1] & 0xFF;
                // CGNAT 100.64.0.0/10
                return first == 100 && (second & 0xC0) == 64;
            }
            if (address instanceof Inet6Address && bytes.length == 16) {
                // IPv6 Unique Local Address fc00::/7
                return (bytes[0] & 0xFE) == 0xFC;
            }
            return false;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static String normalizeIp(String ip) {
        String trimmed = ip.trim();
        if (trimmed.startsWith("[")) {
            int closeIdx = trimmed.indexOf(']');
            if (closeIdx > 1) {
                return trimmed.substring(1, closeIdx);
            }
        }
        // Strip optional :port from IPv4 literals (e.g. 203.0.113.10:54321)
        int firstColon = trimmed.indexOf(':');
        if (firstColon > 0 && trimmed.indexOf(':', firstColon + 1) == -1) {
            return trimmed.substring(0, firstColon);
        }
        return trimmed;
    }
}
