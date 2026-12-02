package io.github.adiyaTakhell.observability;

import io.github.adiyaTakhell.security.BaseSecurityE2ETest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Actuator Health Edge-Case Tests (Redis Disabled vs Redis Down)")
class ObservabilityHealthEdgeCasesIntegrationTest {

    @Nested
    @SpringBootTest(properties = {
            "management.health.redis.enabled=false"
    })
    @DisplayName("When Redis health indicator is disabled")
    class RedisHealthDisabledTest extends BaseSecurityE2ETest {

        @Test
        @DisplayName("Reports UP with application and database components when Redis health is disabled")
        void healthIsUpWithoutRedis() throws Exception {
            String adminToken = registerAndLoginAdmin("health.noredis.admin@example.com", "Password123!");

            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));

            mockMvc.perform(get("/actuator/health")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"))
                    .andExpect(jsonPath("$.components.application.status").value("UP"))
                    .andExpect(jsonPath("$.components.db.status").value("UP"))
                    .andExpect(jsonPath("$.components.redis").doesNotExist());
        }
    }

    @Nested
    @SpringBootTest(properties = {
            "spring.data.redis.host=127.0.0.1",
            "spring.data.redis.port=59999",
            "spring.data.redis.timeout=200ms",
            "management.health.redis.enabled=true"
    })
    @DisplayName("When Redis is configured but unreachable")
    class RedisUnreachableHealthTest extends BaseSecurityE2ETest {

        @Test
        @DisplayName("Reports 503 DOWN and exposes component breakdown only to ADMIN")
        void healthReportsDownWhenRedisIsUnreachable() throws Exception {
            String adminToken = registerAndLoginAdmin("health.down.admin@example.com", "Password123!");

            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.status").value("DOWN"))
                    .andExpect(jsonPath("$.components").doesNotExist());

            mockMvc.perform(get("/actuator/health")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.status").value("DOWN"))
                    .andExpect(jsonPath("$.components.application.status").value("UP"))
                    .andExpect(jsonPath("$.components.db.status").value("UP"))
                    .andExpect(jsonPath("$.components.redis.status").value("DOWN"));
        }
    }
}
