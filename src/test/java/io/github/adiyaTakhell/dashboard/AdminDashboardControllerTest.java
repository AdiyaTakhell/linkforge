package io.github.adiyaTakhell.dashboard;

import io.github.adiyaTakhell.dashboard.dto.UpdateUserRoleRequest;
import io.github.adiyaTakhell.security.BaseSecurityE2ETest;
import io.github.adiyaTakhell.user.Role;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Admin Dashboard Integration Tests")
class AdminDashboardControllerTest extends BaseSecurityE2ETest {

    @Test
    @DisplayName("Client user attempting admin endpoints gets 403 Forbidden")
    void clientAccessAdminEndpoints_returns403() throws Exception {
        String clientToken = registerAndLoginClient("regular.client@example.com", "Password123!");

        mockMvc.perform(get("/api/v1/admin/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Admin can view system stats, all URLs, and user accounts")
    void adminStatsAndCatalog_success() throws Exception {
        String adminToken = registerAndLoginAdmin("admin.master@example.com", "Password123!");
        String clientToken = registerAndLoginClient("client.subject@example.com", "Password123!");

        // Client creates a URL
        performCreateShortUrl(clientToken, "https://example.com/client-url", "code-admin-view", null)
                .andExpect(status().isCreated());

        // Admin checks stats
        mockMvc.perform(get("/api/v1/admin/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUsers", greaterThanOrEqualTo(2)))
                .andExpect(jsonPath("$.totalLinks", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.adminUsers", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.clientUsers", greaterThanOrEqualTo(1)));

        // Admin checks all URLs
        mockMvc.perform(get("/api/v1/admin/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("search", "code-admin-view"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].shortCode", is("code-admin-view")))
                .andExpect(jsonPath("$.content[0].userEmail", is("client.subject@example.com")));

        // Admin checks user accounts list
        mockMvc.perform(get("/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("search", "client.subject"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].email", is("client.subject@example.com")))
                .andExpect(jsonPath("$.content[0].role", is("CLIENT")))
                .andExpect(jsonPath("$.content[0].totalLinks", is(1)));

        // Admin can delete any user's URL
        mockMvc.perform(delete("/api/v1/admin/urls/code-admin-view")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk());

        // Verify URL is now gone
        mockMvc.perform(get("/api/v1/admin/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("search", "code-admin-view"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(0)));
    }

    @Test
    @DisplayName("Admin can update role of another user, but cannot demote or delete self")
    void adminUserGovernanceRules() throws Exception {
        String adminToken = registerAndLoginAdmin("admin.gov@example.com", "Password123!");
        String clientToken = registerAndLoginClient("client.gov@example.com", "Password123!");

        Long clientUserId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = 'client.gov@example.com'", Long.class);
        Long adminUserId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = 'admin.gov@example.com'", Long.class);

        // Promote client to ADMIN
        UpdateUserRoleRequest promoteReq = new UpdateUserRoleRequest(Role.ADMIN);
        mockMvc.perform(patch("/api/v1/admin/users/" + clientUserId + "/role")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(promoteReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role", is("ADMIN")));

        // Admin cannot demote own account -> 400 Bad Request
        UpdateUserRoleRequest selfDemoteReq = new UpdateUserRoleRequest(Role.CLIENT);
        mockMvc.perform(patch("/api/v1/admin/users/" + adminUserId + "/role")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(selfDemoteReq)))
                .andExpect(status().isBadRequest());

        // Admin cannot delete own account -> 400 Bad Request
        mockMvc.perform(delete("/api/v1/admin/users/" + adminUserId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        // Admin can delete client account -> 200 OK
        mockMvc.perform(delete("/api/v1/admin/users/" + clientUserId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Admin URL catalog supports proper pagination and metadata")
    void adminUrlPaginationAndMetadata() throws Exception {
        String adminToken = registerAndLoginAdmin("admin.paging@example.com", "Password123!");

        // Create 3 short URLs
        performCreateShortUrl(adminToken, "https://example.com/p1", "page-1", null)
                .andExpect(status().isCreated());
        performCreateShortUrl(adminToken, "https://example.com/p2", "page-2", null)
                .andExpect(status().isCreated());
        performCreateShortUrl(adminToken, "https://example.com/p3", "page-3", null)
                .andExpect(status().isCreated());

        // Test page=0, size=2
        mockMvc.perform(get("/api/v1/admin/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("page", "0")
                        .param("size", "2")
                        .param("sort", "createdAt,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page", is(0)))
                .andExpect(jsonPath("$.size", is(2)))
                .andExpect(jsonPath("$.numberOfElements", is(2)))
                .andExpect(jsonPath("$.totalElements", is(3)))
                .andExpect(jsonPath("$.totalPages", is(2)))
                .andExpect(jsonPath("$.first", is(true)))
                .andExpect(jsonPath("$.last", is(false)))
                .andExpect(jsonPath("$.hasNext", is(true)))
                .andExpect(jsonPath("$.hasPrevious", is(false)))
                .andExpect(jsonPath("$.empty", is(false)));

        // Test page=1, size=2
        mockMvc.perform(get("/api/v1/admin/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("page", "1")
                        .param("size", "2")
                        .param("sort", "createdAt,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page", is(1)))
                .andExpect(jsonPath("$.size", is(2)))
                .andExpect(jsonPath("$.numberOfElements", is(1)))
                .andExpect(jsonPath("$.first", is(false)))
                .andExpect(jsonPath("$.last", is(true)))
                .andExpect(jsonPath("$.hasNext", is(false)))
                .andExpect(jsonPath("$.hasPrevious", is(true)));
    }

    @Test
    @DisplayName("Admin URL and user search escape LIKE wildcards (% and _)")
    void adminSearch_EscapesLikeWildcards() throws Exception {
        String adminToken = registerAndLoginAdmin("admin.like@example.com", "Password123!");
        registerAndLoginClient("user_underscore@example.com", "Password123!");
        registerAndLoginClient("userplain@example.com", "Password123!");

        performCreateShortUrl(adminToken, "https://example.com/100%25-off", "pct-link", null)
                .andExpect(status().isCreated());
        performCreateShortUrl(adminToken, "https://example.com/regular", "reg_link", null)
                .andExpect(status().isCreated());

        // Searching for '_' must match only entries literally containing '_'
        mockMvc.perform(get("/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("search", "_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].email", is("user_underscore@example.com")));

        // Searching for '%' must not act as a wildcard matching all URLs
        mockMvc.perform(get("/api/v1/admin/urls")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("search", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements", is(1)))
                .andExpect(jsonPath("$.content[0].shortCode", is("pct-link")));
    }
}
