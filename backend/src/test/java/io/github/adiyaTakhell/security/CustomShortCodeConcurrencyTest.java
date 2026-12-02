package io.github.adiyaTakhell.security;

import io.github.adiyaTakhell.url.dto.CreateShortUrlRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@DisplayName("Custom Short Code Concurrency & Unique Constraint Conversion Tests")
class CustomShortCodeConcurrencyTest extends BaseSecurityE2ETest {

    @Test
    @DisplayName("Concurrent creation of identical custom short code deterministically yields 1x 201 and Nx 409 Conflict")
    void concurrentCustomShortCodeCreation_returnsClean409Conflict() throws Exception {
        String clientToken = registerAndLoginClient("concurrency.client@example.com", "Password123!");

        int threadCount = 8;
        String raceCustomCode = "promo-race-409";
        CreateShortUrlRequest request = new CreateShortUrlRequest("https://example.com/target", raceCustomCode);
        String requestJson = objectMapper.writeValueAsString(request);

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        List<Callable<MvcResult>> tasks = new ArrayList<>();

        for (int i = 0; i < threadCount; i++) {
            tasks.add(() -> mockMvc.perform(post("/api/v1/urls")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(requestJson))
                    .andReturn());
        }

        List<Future<MvcResult>> futures = executor.invokeAll(tasks);
        executor.shutdown();

        int createdCount = 0;
        int conflictCount = 0;
        int otherStatusCount = 0;
        List<String> conflictBodies = new ArrayList<>();

        for (Future<MvcResult> future : futures) {
            MvcResult result = future.get();
            int status = result.getResponse().getStatus();
            if (status == 201) {
                createdCount++;
            } else if (status == 409) {
                conflictCount++;
                conflictBodies.add(result.getResponse().getContentAsString());
            } else {
                otherStatusCount++;
            }
        }

        assertThat(createdCount).as("Exactly one concurrent thread succeeds in creating the custom short code").isEqualTo(1);
        assertThat(conflictCount).as("All other threads receive HTTP 409 Conflict").isEqualTo(threadCount - 1);
        assertThat(otherStatusCount).as("Zero unexpected status codes (e.g. 500 internal errors)").isEqualTo(0);

        for (String body : conflictBodies) {
            assertThat(body).contains("already in use");
        }
    }
}
