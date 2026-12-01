package io.github.adiyaTakhell.ratelimit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest(properties = {
        "app.rate-limit.enabled=true",
        "app.rate-limit.capacity=3",
        "app.rate-limit.refill-rate=1",
        "app.rate-limit.trust-proxy-headers=true"
})
@AutoConfigureMockMvc
@DisplayName("Rate Limiting Spring Security E2E Integration Tests")
class RateLimitingSecurityIntegrationTest {

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Returns HTTP 429 after exhausting per-IP bucket while permitting distinct IPs and refill")
    void rateLimitingFilter_EnforcesPerIpLimitAndRefill() throws Exception {
        String ipOne = "203.0.113.101";
        String ipTwo = "203.0.113.102";

        // 3 permitted requests for ipOne
        for (int i = 0; i < 3; i++) {
            int expectedRemaining = 2 - i;
            mockMvc.perform(post("/api/v1/public/urls")
                            .header("X-Forwarded-For", ipOne)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"originalUrl\":\"https://example.com/rl-" + i + "\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(header().string("X-RateLimit-Limit", "3"))
                    .andExpect(header().string("X-RateLimit-Remaining", String.valueOf(expectedRemaining)));
        }

        // 4th request from ipOne -> 429 Too Many Requests
        mockMvc.perform(post("/api/v1/public/urls")
                        .header("X-Forwarded-For", ipOne)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalUrl\":\"https://example.com/rl-blocked\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("X-RateLimit-Limit", "3"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"))
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.title").value("Too Many Requests"))
                .andExpect(jsonPath("$.detail").value("Rate limit exceeded. Please try again later."));

        // Different IP is unaffected
        mockMvc.perform(post("/api/v1/public/urls")
                        .header("X-Forwarded-For", ipTwo)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalUrl\":\"https://example.com/rl-other-ip\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-RateLimit-Remaining", "2"));

        // Actuator health probe bypasses rate limiting even from exhausted ipOne
        mockMvc.perform(get("/actuator/health")
                        .header("X-Forwarded-For", ipOne))
                .andExpect(status().isOk());

        // Wait ~1.1s for 1 token refill (refill-rate = 1 token/sec)
        Thread.sleep(1150L);

        mockMvc.perform(post("/api/v1/public/urls")
                        .header("X-Forwarded-For", ipOne)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalUrl\":\"https://example.com/rl-refilled\"}"))
                .andExpect(status().isCreated());
    }
}
