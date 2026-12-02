package io.github.adiyaTakhell.security;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base class for all E2E Security Integration Tests.
 * Operates purely opaque-box via MockMvc HTTP requests and JSON serialization,
 * adhering to the contracts defined in PROJECT.md and TEST_INFRA.md.
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class BaseSecurityE2ETest {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    protected final JsonMapper objectMapper = SecurityResponseUtils.defaultJsonMapper();

    @BeforeEach
    void resetDatabase() {
        try {
            jdbcTemplate.execute("CREATE OR REPLACE VIEW short_urls AS SELECT * FROM short_links");
        } catch (Exception ignored) {
        }
        try {
            jdbcTemplate.execute("DELETE FROM short_links");
        } catch (Exception ignored) {
        }
        try {
            jdbcTemplate.execute("DELETE FROM users");
        } catch (Exception ignored) {
        }
    }

    protected ResultActions performRegister(String email, String password) throws Exception {
        Map<String, Object> body = new HashMap<>();
        if (email != null) body.put("email", email);
        if (password != null) body.put("password", password);

        return mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    protected ResultActions performRegisterRaw(String rawJson) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(rawJson));
    }

    protected ResultActions performLogin(String email, String password) throws Exception {
        Map<String, Object> body = new HashMap<>();
        if (email != null) body.put("email", email);
        if (password != null) body.put("password", password);

        return mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    protected ResultActions performLoginRaw(String rawJson) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(rawJson));
    }

    protected String extractToken(ResultActions resultActions) throws Exception {
        String content = resultActions.andReturn().getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(content);
        if (root.has("token")) {
            return root.get("token").asText();
        } else if (root.has("accessToken")) {
            return root.get("accessToken").asText();
        } else if (root.has("jwt")) {
            return root.get("jwt").asText();
        }
        return content.trim().replace("\"", "");
    }

    /**
     * Registers a new user and logs in, returning the signed JWT Bearer token
     */
    protected String registerAndLoginClient(String email, String password) throws Exception {
        performRegister(email, password).andExpect(status().isCreated());
        ResultActions loginResult = performLogin(email, password).andExpect(status().isOk());
        return extractToken(loginResult);
    }

    /**
     * Registers a user, elevates role to ADMIN in DB, logs in, and returns ADMIN JWT Bearer token
     */
    protected String registerAndLoginAdmin(String email, String password) throws Exception {
        performRegister(email, password).andExpect(status().isCreated());
        try {
            jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", email);
        } catch (Exception e) {
            // In case role column mapping differs in early development
        }
        ResultActions loginResult = performLogin(email, password).andExpect(status().isOk());
        return extractToken(loginResult);
    }

    protected ResultActions performCreateShortUrl(String token, String originalUrl, String customCode) throws Exception {
        return performCreateShortUrl(token, originalUrl, customCode, null);
    }

    protected ResultActions performCreateShortUrl(String token, String originalUrl, String customCode, Instant expiresAt) throws Exception {
        Map<String, Object> body = new HashMap<>();
        if (originalUrl != null) body.put("originalUrl", originalUrl);
        if (customCode != null) body.put("customCode", customCode);
        if (expiresAt != null) body.put("expiresAt", expiresAt.toString());

        var requestBuilder = post("/api/v1/urls")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body));

        if (token != null) {
            requestBuilder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }

        return mockMvc.perform(requestBuilder);
    }

    protected ResultActions performGetShortUrlDetails(String token, String shortCode) throws Exception {
        var requestBuilder = get("/api/v1/urls/{shortCode}", shortCode);
        if (token != null) {
            requestBuilder.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(requestBuilder);
    }

    protected ResultActions performPublicRedirect(String shortCode, String rawAuthHeader) throws Exception {
        var requestBuilder = get("/{shortCode}", shortCode);
        if (rawAuthHeader != null) {
            requestBuilder.header(HttpHeaders.AUTHORIZATION, rawAuthHeader);
        }
        return mockMvc.perform(requestBuilder);
    }

    /**
     * Crafts a tampered signature token from a valid JWT
     */
    protected String craftTamperedSignatureToken(String validToken) {
        String[] parts = validToken.split("\\.");
        if (parts.length == 3) {
            return parts[0] + "." + parts[1] + "." + parts[2] + "tamperedSignature";
        }
        return validToken + "tampered";
    }

    /**
     * Crafts a tampered payload token from a valid JWT (modifies role/subject claims)
     */
    protected String craftTamperedPayloadToken(String validToken, String forgedRole) {
        String[] parts = validToken.split("\\.");
        if (parts.length >= 2) {
            try {
                String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
                Map<String, Object> claims = objectMapper.readValue(payloadJson, Map.class);
                claims.put("role", forgedRole);
                claims.put("roles", java.util.List.of("ROLE_" + forgedRole));
                String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(objectMapper.writeValueAsBytes(claims));
                return parts[0] + "." + forgedPayload + "." + (parts.length == 3 ? parts[2] : "sig");
            } catch (Exception e) {
                return parts[0] + ".forgedPayload." + (parts.length == 3 ? parts[2] : "sig");
            }
        }
        return "invalid.token.payload";
    }

    /**
     * Crafts an unsigned JWT with alg: "none"
     */
    protected String craftAlgNoneToken(String email, String role) {
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"" + email + "\",\"role\":\"" + role + "\",\"iat\":1516239022}").getBytes(StandardCharsets.UTF_8)
        );
        return header + "." + payload + ".";
    }

    /**
     * Crafts an expired JWT (exp in the past)
     */
    protected String craftExpiredToken(String email, String role) {
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        long pastExp = Instant.now().minusSeconds(3600).getEpochSecond();
        long pastIat = Instant.now().minusSeconds(7200).getEpochSecond();
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"" + email + "\",\"role\":\"" + role + "\",\"iat\":" + pastIat + ",\"exp\":" + pastExp + "}").getBytes(StandardCharsets.UTF_8)
        );
        String dummySignature = Base64.getUrlEncoder().withoutPadding().encodeToString("expiredTokenSignatureBytesExample".getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + "." + dummySignature;
    }

    /**
     * Asserts RFC 9457 ProblemDetail fields as defined in GlobalExceptionHandler and SecurityResponseUtils
     */
    protected void assertStandardErrorResponse(ResultActions resultActions, int expectedStatus, String expectedPath) throws Exception {
        resultActions
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andExpect(jsonPath("$.title").exists())
                .andExpect(jsonPath("$.detail").exists())
                .andExpect(jsonPath("$.instance").value(expectedPath))
                .andExpect(jsonPath("$.timestamp").exists());
    }
}
