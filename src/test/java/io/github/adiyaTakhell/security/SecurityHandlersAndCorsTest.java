package io.github.adiyaTakhell.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

class SecurityHandlersAndCorsTest {

    private final JsonMapper objectMapper = SecurityResponseUtils.defaultJsonMapper();

    @Test
    @DisplayName("CORS disables allowCredentials when wildcard origin or empty origins are configured")
    void corsConfigurationSource_WildcardDisablesAllowCredentials() {
        SecurityConfig wildcardConfig = new SecurityConfig(
                mock(JwtAuthenticationFilter.class),
                new JwtAuthenticationEntryPoint(),
                new CustomAccessDeniedHandler(),
                mock(CustomUserDetailsService.class),
                "*"
        );
        CorsConfigurationSource wildcardSource = wildcardConfig.corsConfigurationSource();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/urls");
        CorsConfiguration wildcardCors = wildcardSource.getCorsConfiguration(request);

        assertThat(wildcardCors).isNotNull();
        assertThat(wildcardCors.getAllowedOrigins()).containsExactly("*");
        assertThat(wildcardCors.getAllowCredentials()).isFalse();
        assertThatCode(() -> wildcardCors.checkOrigin("https://example.com")).doesNotThrowAnyException();

        SecurityConfig explicitConfig = new SecurityConfig(
                mock(JwtAuthenticationFilter.class),
                new JwtAuthenticationEntryPoint(),
                new CustomAccessDeniedHandler(),
                mock(CustomUserDetailsService.class),
                "https://app.example.com"
        );
        CorsConfiguration explicitCors = explicitConfig.corsConfigurationSource().getCorsConfiguration(request);
        assertThat(explicitCors).isNotNull();
        assertThat(explicitCors.getAllowCredentials()).isTrue();
    }

    @Test
    @DisplayName("Entry point and access denied handler sanitize internal exception messages")
    void securityHandlers_SanitizeExceptionMessages() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/admin/stats");

        MockHttpServletResponse unauthResponse = new MockHttpServletResponse();
        new JwtAuthenticationEntryPoint().commence(request, unauthResponse, new BadCredentialsException("Internal stack detail"));
        assertThat(unauthResponse.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        JsonNode unauthJson = objectMapper.readTree(unauthResponse.getContentAsString());
        assertThat(unauthJson.get("detail").asText()).isEqualTo("Full authentication is required to access this resource");

        MockHttpServletResponse deniedResponse = new MockHttpServletResponse();
        new CustomAccessDeniedHandler().handle(request, deniedResponse, new AccessDeniedException("Internal policy expression details"));
        assertThat(deniedResponse.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        JsonNode deniedJson = objectMapper.readTree(deniedResponse.getContentAsString());
        assertThat(deniedJson.get("detail").asText()).isEqualTo("Access is denied");
    }
}
