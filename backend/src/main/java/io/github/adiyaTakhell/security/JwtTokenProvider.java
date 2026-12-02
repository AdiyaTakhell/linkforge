package io.github.adiyaTakhell.security;

import io.github.adiyaTakhell.user.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.DecodingException;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SecurityException;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Optional;

@Component
public class JwtTokenProvider {

    private static final Logger logger = LoggerFactory.getLogger(JwtTokenProvider.class);
    private static final int MIN_HMAC_KEY_BYTES = 32;

    @Value("${jwt.secret}")
    private String jwtSecret;

    @Value("${jwt.expiration-ms:86400000}")
    private long jwtExpirationMs;

    private SecretKey secretKey;

    public JwtTokenProvider() {
    }

    JwtTokenProvider(String jwtSecret, long jwtExpirationMs) {
        this.jwtSecret = jwtSecret;
        this.jwtExpirationMs = jwtExpirationMs;
        init();
    }

    @PostConstruct
    public void init() {
        if (!StringUtils.hasText(jwtSecret)) {
            throw new IllegalStateException("jwt.secret (JWT_SECRET) must be configured and non-blank");
        }
        String trimmedSecret = jwtSecret.trim();
        byte[] keyBytes;
        try {
            keyBytes = Decoders.BASE64.decode(trimmedSecret);
            if (keyBytes.length < MIN_HMAC_KEY_BYTES) {
                throw new IllegalStateException(
                        "Base64-decoded jwt.secret must be at least " + MIN_HMAC_KEY_BYTES
                                + " bytes (256 bits), got " + keyBytes.length + " bytes");
            }
        } catch (DecodingException e) {
            keyBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
            if (keyBytes.length < MIN_HMAC_KEY_BYTES) {
                throw new IllegalStateException(
                        "jwt.secret must be at least " + MIN_HMAC_KEY_BYTES
                                + " bytes (256 bits) for HS256, got " + keyBytes.length + " bytes");
            }
        }
        this.secretKey = Keys.hmacShaKeyFor(keyBytes);
    }

    public String generateToken(Authentication authentication) {
        Object principal = authentication.getPrincipal();
        if (principal instanceof UserPrincipal userPrincipal) {
            return generateToken(userPrincipal.getUsername(), userPrincipal.getId(), userPrincipal.getRole().name());
        } else if (principal instanceof UserDetails userDetails) {
            String role = userDetails.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .filter(a -> a.startsWith("ROLE_"))
                    .findFirst()
                    .map(a -> a.substring(5))
                    .orElse("CLIENT");
            return generateToken(userDetails.getUsername(), null, role);
        }
        return generateToken(authentication.getName(), null, "CLIENT");
    }

    public String generateToken(User user) {
        return generateToken(user.getEmail(), user.getId(), user.getRole().name());
    }

    public String generateToken(String email, Long userId, String role) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + jwtExpirationMs);

        var builder = Jwts.builder()
                .subject(email)
                .claim("role", role)
                .claim("roles", List.of("ROLE_" + role))
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(secretKey, Jwts.SIG.HS256);

        if (userId != null) {
            builder.claim("userId", userId);
        }

        return builder.compact();
    }

    public boolean validateToken(String token) {
        return parseClaimsIfValid(token).isPresent();
    }

    /**
     * Parses and cryptographically verifies a JWT in a single pass, returning its claims if valid
     * or {@link Optional#empty()} if missing, expired, malformed, or failing signature verification.
     */
    public Optional<Claims> parseClaimsIfValid(String token) {
        if (!StringUtils.hasText(token)) {
            return Optional.empty();
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return Optional.of(claims);
        } catch (SecurityException | MalformedJwtException e) {
            logger.warn("Invalid JWT signature or malformed token: {}", e.getMessage());
        } catch (ExpiredJwtException e) {
            logger.warn("Expired JWT token: {}", e.getMessage());
        } catch (UnsupportedJwtException e) {
            logger.warn("Unsupported JWT token: {}", e.getMessage());
        } catch (IllegalArgumentException e) {
            logger.warn("JWT claims string is empty or invalid: {}", e.getMessage());
        }
        return Optional.empty();
    }

    public Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public String getEmailFromToken(String token) {
        return extractAllClaims(token).getSubject();
    }

    public Long getUserIdFromToken(String token) {
        Claims claims = extractAllClaims(token);
        Object userIdObj = claims.get("userId");
        if (userIdObj instanceof Number number) {
            return number.longValue();
        }
        return null;
    }

    public String getRoleFromToken(String token) {
        Claims claims = extractAllClaims(token);
        return claims.get("role", String.class);
    }

    public Date getExpirationDateFromToken(String token) {
        return extractAllClaims(token).getExpiration();
    }
}
