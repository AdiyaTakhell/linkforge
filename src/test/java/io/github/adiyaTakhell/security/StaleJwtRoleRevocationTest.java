package io.github.adiyaTakhell.security;

import io.github.adiyaTakhell.dashboard.dto.UpdateUserRoleRequest;
import io.github.adiyaTakhell.user.Role;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Stale JWT Role Revocation & Immediate Invalidation Tests (Option A)")
class StaleJwtRoleRevocationTest extends BaseSecurityE2ETest {

    @Test
    @DisplayName("Demoted admin's existing JWT is immediately denied admin access (403 Forbidden)")
    void demotedAdminExistingJwtDeniedAdminEndpoints() throws Exception {
        // 1. Setup super admin and target admin
        String superAdminToken = registerAndLoginAdmin("super.admin@example.com", "Password123!");
        String targetAdminToken = registerAndLoginAdmin("target.admin@example.com", "Password123!");

        Long targetAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = 'target.admin@example.com'", Long.class);

        // 2. Target admin can initially access admin endpoints
        mockMvc.perform(get("/api/v1/admin/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + targetAdminToken))
                .andExpect(status().isOk());

        // 3. Super admin demotes target admin to CLIENT
        UpdateUserRoleRequest demoteReq = new UpdateUserRoleRequest(Role.CLIENT);
        mockMvc.perform(patch("/api/v1/admin/users/" + targetAdminId + "/role")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(demoteReq)))
                .andExpect(status().isOk());

        // 4. Target admin attempts to reuse existing token for admin endpoint -> 403 Forbidden
        mockMvc.perform(get("/api/v1/admin/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + targetAdminToken))
                .andExpect(status().isForbidden());

        // 5. Target admin can still access client endpoints with their updated active CLIENT role
        mockMvc.perform(get("/api/v1/client/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + targetAdminToken))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Deleted user's existing JWT is immediately rejected (401 Unauthorized)")
    void deletedUserExistingJwtImmediatelyUnauthorized() throws Exception {
        // 1. Setup admin and client
        String adminToken = registerAndLoginAdmin("admin.cleaner@example.com", "Password123!");
        String clientToken = registerAndLoginClient("client.departed@example.com", "Password123!");

        Long clientUserId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = 'client.departed@example.com'", Long.class);

        // 2. Client can initially access client stats
        mockMvc.perform(get("/api/v1/client/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk());

        // 3. Admin deletes client
        mockMvc.perform(delete("/api/v1/admin/users/" + clientUserId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk());

        // 4. Deleted client attempts to reuse existing token -> 401 Unauthorized
        mockMvc.perform(get("/api/v1/client/stats")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isUnauthorized());
    }
}
