package io.github.adiyaTakhell.ratelimit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=59999",
        "spring.data.redis.timeout=200ms",
        "app.rate-limit.enabled=true",
        "app.rate-limit.capacity=1",
        "app.rate-limit.refill-rate=0"
})
@AutoConfigureMockMvc
@DisplayName("Rate Limiting Graceful Redis Failure Integration Test")
class RateLimitingRedisFailureIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Fails open gracefully without HTTP 500 when Redis is unreachable")
    void rateLimitingFilter_RedisUnreachable_FailsOpen() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/v1/public/urls")
                            .with(req -> {
                                req.setRemoteAddr("198.51.100.77");
                                return req;
                            })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"originalUrl\":\"https://example.com/fail-open-" + i + "\"}"))
                    .andExpect(status().isCreated());
        }
    }
}
