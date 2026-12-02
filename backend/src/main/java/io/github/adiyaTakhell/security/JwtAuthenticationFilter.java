package io.github.adiyaTakhell.security;

import io.github.adiyaTakhell.user.Role;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger logger = LoggerFactory.getLogger(JwtAuthenticationFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";

    private static final long DEFAULT_JWT_EXPIRATION_MS = 86_400_000L;

    private final JwtTokenProvider jwtTokenProvider;
    private final UserSecurityStateService userSecurityStateService;

    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider) {
        this(jwtTokenProvider, null, DEFAULT_JWT_EXPIRATION_MS);
    }

    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider,
                                   UserSecurityStateService userSecurityStateService) {
        this(jwtTokenProvider, userSecurityStateService, DEFAULT_JWT_EXPIRATION_MS);
    }

    @Autowired
    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider,
                                   @Autowired(required = false) UserSecurityStateService userSecurityStateService,
                                   @Value("${jwt.expiration-ms:86400000}") long jwtExpirationMs) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.userSecurityStateService = userSecurityStateService != null
                ? userSecurityStateService
                : new UserSecurityStateService(null, jwtExpirationMs);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            String jwt = extractJwtFromRequest(request);
            Optional<Claims> parsedClaims = StringUtils.hasText(jwt)
                    ? jwtTokenProvider.parseClaimsIfValid(jwt)
                    : Optional.empty();
            if (parsedClaims.isPresent()) {
                Claims claims = parsedClaims.get();

                String email = claims.getSubject();
                if (!StringUtils.hasText(email)) {
                    SecurityContextHolder.clearContext();
                    filterChain.doFilter(request, response);
                    return;
                }

                Object userIdObj = claims.get("userId");
                if (userIdObj == null || !(userIdObj instanceof Number number)) {
                    SecurityContextHolder.clearContext();
                    filterChain.doFilter(request, response);
                    return;
                }
                Long userId = number.longValue();

                Object roleObj = claims.get("role");
                if (!(roleObj instanceof String roleStr) || (!"ADMIN".equals(roleStr) && !"CLIENT".equals(roleStr))) {
                    SecurityContextHolder.clearContext();
                    filterChain.doFilter(request, response);
                    return;
                }

                Role tokenRole = Role.valueOf(roleStr);
                Role activeRole = userSecurityStateService.getActiveRole(userId, tokenRole);
                if (activeRole == null) {
                    logger.debug("User {} security state revoked or deleted; clearing security context", userId);
                    SecurityContextHolder.clearContext();
                    filterChain.doFilter(request, response);
                    return;
                }

                UserPrincipal userDetails = new UserPrincipal(userId, email, activeRole);

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        } catch (Exception ex) {
            logger.debug("Failed to set user authentication in security context: {}", ex.getMessage());
            SecurityContextHolder.clearContext();
        }

        filterChain.doFilter(request, response);
    }

    private String extractJwtFromRequest(HttpServletRequest request) {
        String bearerToken = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (StringUtils.hasText(bearerToken) && bearerToken.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String token = bearerToken.substring(BEARER_PREFIX.length()).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }
}
