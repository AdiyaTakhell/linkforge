package io.github.adiyaTakhell.dashboard;

import io.github.adiyaTakhell.security.BaseSecurityE2ETest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Client Dashboard Integration Tests")
class ClientDashboardControllerTest extends BaseSecurityE2ETest {

    @Test
    @DisplayName("Unauthenticated user accessing client stats gets 401 Unauthorized")
    void unauthenticatedStats_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/client/stats"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Client user gets their own dashboard stats and URLs")
    void clientUser_canViewStatsAndUrls() throws Exception {
        String clientToken = registerAndLoginClient("client.stats@example.com", "Password123!");

        // Initially stats are 0
        mockMvc.perform(get("/api/v1/client/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLinks", is(0)))
                .andExpect(jsonPath("$.totalClicks", is(0)))
                .andExpect(jsonPath("$.activeLinks", is(0)))
                .andExpect(jsonPath("$.expiredLinks", is(0)));

        // Create short URLs: 1 active, 1 expired
        performCreateShortUrl(clientToken, "https://example.com/active", "client-active", null)
                .andExpect(status().isCreated());

        performCreateShortUrl(clientToken, "https://example.com/expired", "client-expired", null)
                .andExpect(status().isCreated());
        jdbcTemplate.update("UPDATE short_links SET expires_at = ? WHERE short_code = 'client-expired'",
                java.sql.Timestamp.from(Instant.now().minus(2, ChronoUnit.HOURS)));

        // Check stats now: 2 total, 1 active, 1 expired
        mockMvc.perform(get("/api/v1/client/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLinks", is(2)))
                .andExpect(jsonPath("$.activeLinks", is(1)))
                .andExpect(jsonPath("$.expiredLinks", is(1)));

        // Fetch client URLs with pagination
        mockMvc.perform(get("/api/v1/client/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken)
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page", is(0)))
                .andExpect(jsonPath("$.size", is(10)))
                .andExpect(jsonPath("$.totalElements", is(2)))
                .andExpect(jsonPath("$.totalPages", is(1)))
                .andExpect(jsonPath("$.numberOfElements", is(2)))
                .andExpect(jsonPath("$.first", is(true)))
                .andExpect(jsonPath("$.last", is(true)))
                .andExpect(jsonPath("$.hasNext", is(false)))
                .andExpect(jsonPath("$.hasPrevious", is(false)))
                .andExpect(jsonPath("$.empty", is(false)))
                .andExpect(jsonPath("$.content", hasSize(2)));

        // Search client URLs
        mockMvc.perform(get("/api/v1/client/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken)
                        .param("search", "active"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].shortCode", is("client-active")));
    }

    @Test
    @DisplayName("Client cannot view or delete another user's short URL")
    void clientCannotDeleteOtherUsersUrl() throws Exception {
        String userA = registerAndLoginClient("user.a@example.com", "Password123!");
        String userB = registerAndLoginClient("user.b@example.com", "Password123!");

        // User A creates a link
        performCreateShortUrl(userA, "https://example.com/usera", "code-a", null)
                .andExpect(status().isCreated());

        // User B tries to delete code-a -> 403 Forbidden
        mockMvc.perform(delete("/api/v1/client/urls/code-a")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB))
                .andExpect(status().isForbidden());

        // User A can successfully delete code-a -> 200 OK
        mockMvc.perform(delete("/api/v1/client/urls/code-a")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").exists());

        // Now code-a is deleted; deleting again -> 404 Not Found
        mockMvc.perform(delete("/api/v1/client/urls/code-a")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userA))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Client URL search escapes LIKE wildcards (% and _)")
    void clientSearch_EscapesLikeWildcards() throws Exception {
        String token = registerAndLoginClient("client.like@example.com", "Password123!");

        performCreateShortUrl(token, "https://example.com/plain", "plain1", null)
                .andExpect(status().isCreated());
        performCreateShortUrl(token, "https://example.com/with_underscore", "under_1", null)
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/client/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("search", "_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].shortCode", is("under_1")));

        mockMvc.perform(get("/api/v1/client/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("search", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(0)));
    }
}
