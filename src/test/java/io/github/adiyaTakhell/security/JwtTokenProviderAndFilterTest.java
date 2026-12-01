package io.github.adiyaTakhell.security;

import io.github.adiyaTakhell.user.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class JwtTokenProviderAndFilterTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Rejects Base64-encoded secret shorter than 32 decoded bytes even if Base64 text >= 32 chars")
    void init_RejectsWeakBase64SecretWithoutUtf8Fallback() {
        // 24 zero bytes -> 32 Base64 chars (< 256 bits decoded)
        String weak24ByteBase64 = Base64.getEncoder().encodeToString(new byte[24]);
        assertThat(weak24ByteBase64).hasSize(32);

        assertThatThrownBy(() -> new JwtTokenProvider(weak24ByteBase64, 60_000L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Base64-decoded jwt.secret must be at least 32 bytes");
    }

    @Test
    @DisplayName("Rejects raw UTF-8 secret shorter than 32 bytes")
    void init_RejectsShortRawSecret() {
        assertThatThrownBy(() -> new JwtTokenProvider("short-raw-secret!", 60_000L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    @Test
    @DisplayName("Accepts valid >= 32-byte raw secret and >= 32-byte Base64 secret")
    void init_AcceptsStrongRawAndBase64Secrets() {
        JwtTokenProvider rawProvider = new JwtTokenProvider("strong-raw-passphrase-with-32-plus-bytes!", 60_000L);
        String rawToken = rawProvider.generateToken("raw@example.com", 1L, "CLIENT");
        assertThat(rawProvider.parseClaimsIfValid(rawToken)).isPresent();

        String strongBase64 = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
        JwtTokenProvider b64Provider = new JwtTokenProvider(strongBase64, 60_000L);
        String b64Token = b64Provider.generateToken("b64@example.com", 2L, "ADMIN");
        assertThat(b64Provider.parseClaimsIfValid(b64Token)).isPresent();
    }

    @Test
    @DisplayName("JwtAuthenticationFilter parses JWT in a single pass instead of double parsing")
    void doFilterInternal_ParsesJwtOncePerRequest() throws Exception {
        String strongBase64 = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
        JwtTokenProvider provider = spy(new JwtTokenProvider(strongBase64, 60_000L));
        String token = provider.generateToken("singlepass@example.com", 42L, Role.CLIENT.name());

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(provider);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/client/stats");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        verify(provider, times(1)).parseClaimsIfValid(token);
        verify(provider, never()).validateToken(token);
        verify(provider, never()).extractAllClaims(token);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("singlepass@example.com");
    }
}
