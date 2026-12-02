package io.github.adiyaTakhell.observability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import io.github.adiyaTakhell.security.BaseSecurityE2ETest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = {
        "app.rate-limit.enabled=true",
        "app.rate-limit.capacity=3",
        "app.rate-limit.refill-rate=0",
        "app.rate-limit.trust-proxy-headers=true"
})
@DisplayName("Observability E2E Integration Tests (Logging, Health, Metrics, Actuator Security)")
class ObservabilityIntegrationTest extends BaseSecurityE2ETest {

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    @DisplayName("Secures Actuator endpoints: restricts health details and metrics to ADMIN while allowing safe probes")
    void actuatorSecurityAndHealthChecks() throws Exception {
        String clientToken = registerAndLoginClientWithIp("obs.client@example.com", "Password123!", "198.51.100.10");
        String adminToken = registerAndLoginAdminWithIp("obs.admin@example.com", "Password123!", "198.51.100.15");
        String clientIp = "198.51.100.11";
        String adminIp = "198.51.100.12";
        String anonIp = "198.51.100.13";
        String adminProbeIp = "198.51.100.14";

        // Unauthenticated /actuator/health returns status only without details/components
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist());

        // Liveness and readiness probes are accessible unauthenticated without exposing details
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        // Non-admin CLIENT sees status only on /actuator/health and is denied component/metrics endpoints
        mockMvc.perform(get("/actuator/health")
                        .header("X-Forwarded-For", clientIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());

        mockMvc.perform(get("/actuator/health/db")
                        .header("X-Forwarded-For", clientIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/metrics")
                        .header("X-Forwarded-For", clientIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden());

        // Unauthenticated access to component health or metrics is rejected with 401
        mockMvc.perform(get("/actuator/health/db")
                        .header("X-Forwarded-For", anonIp))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/metrics")
                        .header("X-Forwarded-For", anonIp))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/env")
                        .header("X-Forwarded-For", anonIp))
                .andExpect(status().isUnauthorized());

        // /actuator/info exposes non-sensitive application metadata
        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.app.name").value("linkforge"))
                .andExpect(jsonPath("$.app.version").isNotEmpty());

        // ADMIN receives detailed application, db, and redis health components
        mockMvc.perform(get("/actuator/health")
                        .header("X-Forwarded-For", adminIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.application.status").value("UP"))
                .andExpect(jsonPath("$.components.application.details.service").value("linkforge"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.redis.status").value("UP"));

        mockMvc.perform(get("/actuator/health/db")
                        .header("X-Forwarded-For", adminProbeIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/redis")
                        .header("X-Forwarded-For", adminProbeIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        // Unexposed sensitive management endpoints remain unavailable even to ADMIN
        mockMvc.perform(get("/actuator/env")
                        .header("X-Forwarded-For", adminProbeIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Emits structured JSON request logs without secrets and exposes custom Micrometer metrics")
    void structuredLoggingAndCustomMetrics(CapturedOutput capturedOutput) throws Exception {
        String adminToken = registerAndLoginAdminWithIp("obs.metrics.admin@example.com", "Password123!", "198.51.100.249");
        String clientIp = "198.51.100.250";
        String metricsQueryIp = "198.51.100.251";

        // 1. Create a public short URL (consumes token 1)
        MvcResult createResult = mockMvc.perform(post("/api/v1/public/urls")
                        .header("X-Forwarded-For", clientIp)
                        .header(ObservabilityConstants.HEADER_REQUEST_ID, "obs-create-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalUrl\":\"https://example.com/observability\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string(ObservabilityConstants.HEADER_REQUEST_ID, "obs-create-001"))
                .andReturn();

        String shortCode = jsonMapper.readTree(createResult.getResponse().getContentAsString())
                .get("shortCode").asText();

        // 2. Perform a cached redirect (consumes token 2)
        mockMvc.perform(get("/{shortCode}", shortCode)
                        .header("X-Forwarded-For", clientIp)
                        .header(ObservabilityConstants.HEADER_REQUEST_ID, "obs-redirect-002"))
                .andExpect(status().isFound())
                .andExpect(header().string(ObservabilityConstants.HEADER_REQUEST_ID, "obs-redirect-002"));

        // 3. Trigger a 404 error (consumes token 3)
        mockMvc.perform(get("/{shortCode}", "doesnotexist99")
                        .header("X-Forwarded-For", clientIp)
                        .header(ObservabilityConstants.HEADER_REQUEST_ID, "obs-notfound-003"))
                .andExpect(status().isNotFound())
                .andExpect(header().string(ObservabilityConstants.HEADER_REQUEST_ID, "obs-notfound-003"));

        // 4. Exhaust rate limit -> HTTP 429
        mockMvc.perform(post("/api/v1/public/urls")
                        .header("X-Forwarded-For", clientIp)
                        .header(ObservabilityConstants.HEADER_REQUEST_ID, "obs-ratelimit-004")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalUrl\":\"https://example.com/blocked\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(ObservabilityConstants.HEADER_REQUEST_ID, "obs-ratelimit-004"));

        // Verify custom metrics via /actuator/metrics as ADMIN (from dedicated non-exhausted IP)
        mockMvc.perform(get("/actuator/metrics")
                        .header("X-Forwarded-For", metricsQueryIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.names").isArray());

        assertMetricGreaterThanZero(adminToken, "198.51.100.252", ObservabilityConstants.METRIC_HTTP_REQUESTS);
        assertMetricGreaterThanZero(adminToken, "198.51.100.252", ObservabilityConstants.METRIC_HTTP_REQUEST_DURATION);
        assertMetricGreaterThanZero(adminToken, "198.51.100.253", ObservabilityConstants.METRIC_HTTP_ERRORS);
        assertMetricGreaterThanZero(adminToken, "198.51.100.253", ObservabilityConstants.METRIC_HTTP_ERROR_RATE);
        assertMetricGreaterThanZero(adminToken, "198.51.100.254", ObservabilityConstants.METRIC_RATE_LIMIT_REJECTIONS);
        assertMetricGreaterThanZero(adminToken, "198.51.100.254", ObservabilityConstants.METRIC_URLS_CREATED);
        assertMetricGreaterThanZero(adminToken, "198.51.100.255", ObservabilityConstants.METRIC_URLS_REDIRECTS);

        // Verify structured JSON console log output for our correlated requests
        List<JsonNode> requestLogs = extractRequestLogs(capturedOutput.getAll());
        assertThat(requestLogs)
                .anySatisfy(node -> {
                    assertThat(node.get("timestamp").asText()).isNotBlank();
                    assertThat(node.get("level").asText()).isEqualTo("INFO");
                    assertThat(node.get("service").asText()).isEqualTo("linkforge");
                    assertThat(node.get("requestId").asText()).isEqualTo("obs-create-001");
                    assertThat(node.get("httpMethod").asText()).isEqualTo("POST");
                    assertThat(node.get("endpoint").asText()).isEqualTo("/api/v1/public/urls");
                    assertThat(node.get("statusCode").asInt()).isEqualTo(201);
                    assertThat(node.get("responseTimeMs").asLong()).isGreaterThanOrEqualTo(0L);
                })
                .anySatisfy(node -> {
                    assertThat(node.get("level").asText()).isEqualTo("WARN");
                    assertThat(node.get("requestId").asText()).isEqualTo("obs-ratelimit-004");
                    assertThat(node.get("httpMethod").asText()).isEqualTo("POST");
                    assertThat(node.get("endpoint").asText()).isEqualTo("/api/v1/public/urls");
                    assertThat(node.get("statusCode").asInt()).isEqualTo(429);
                });

        // Passwords and JWT tokens must never appear in logs
        assertThat(capturedOutput.getAll())
                .doesNotContain("Password123!")
                .doesNotContain(adminToken);
    }

    private void assertMetricGreaterThanZero(String adminToken, String clientIp, String metricName) throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/metrics/{metricName}", metricName)
                        .header("X-Forwarded-For", clientIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(metricName))
                .andReturn();

        JsonNode root = jsonMapper.readTree(result.getResponse().getContentAsString());
        double value = root.get("measurements").get(0).get("value").asDouble();
        assertThat(value).as("Metric %s should be > 0", metricName).isGreaterThan(0.0);
    }

    private String registerAndLoginClientWithIp(String email, String password, String ip) throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .header("X-Forwarded-For", ip)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isCreated());
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .header("X-Forwarded-For", ip)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return jsonMapper.readTree(loginResult.getResponse().getContentAsString()).get("token").asText();
    }

    private String registerAndLoginAdminWithIp(String email, String password, String ip) throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .header("X-Forwarded-For", ip)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isCreated());
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", email);
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .header("X-Forwarded-For", ip)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return jsonMapper.readTree(loginResult.getResponse().getContentAsString()).get("token").asText();
    }

    private List<JsonNode> extractRequestLogs(String consoleOutput) {
        List<JsonNode> nodes = new ArrayList<>();
        for (String line : consoleOutput.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
                continue;
            }
            try {
                JsonNode node = jsonMapper.readTree(trimmed);
                if (node.has("requestId") && node.has("statusCode") && node.has("responseTimeMs")) {
                    nodes.add(node);
                }
            } catch (Exception ignored) {
            }
        }
        return nodes;
    }
}
