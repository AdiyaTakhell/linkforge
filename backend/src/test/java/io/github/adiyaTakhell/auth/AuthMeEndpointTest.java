package io.github.adiyaTakhell.auth;

import io.github.adiyaTakhell.dashboard.dto.UpdateUserRoleRequest;
import io.github.adiyaTakhell.security.BaseSecurityE2ETest;
import io.github.adiyaTakhell.user.Role;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("GET /api/v1/auth/me Session Check Tests")
class AuthMeEndpointTest extends BaseSecurityE2ETest {

    @Test
    @DisplayName("Unauthenticated request to /api/v1/auth/me returns 401 Unauthorized")
    void meWithoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)));
    }

    @Test
    @DisplayName("Invalid bearer token on /api/v1/auth/me returns 401 Unauthorized")
    void meWithInvalidToken_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)));
    }

    @Test
    @DisplayName("Valid CLIENT token returns current user email and CLIENT role")
    void meWithClientToken_returnsCurrentUser() throws Exception {
        String token = registerAndLoginClient("me.client@example.com", "Password123!");

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email", is("me.client@example.com")))
                .andExpect(jsonPath("$.role", is("CLIENT")));
    }

    @Test
    @DisplayName("Valid ADMIN token returns current user email and ADMIN role")
    void meWithAdminToken_returnsCurrentUser() throws Exception {
        String token = registerAndLoginAdmin("me.admin@example.com", "Password123!");

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email", is("me.admin@example.com")))
                .andExpect(jsonPath("$.role", is("ADMIN")));
    }

    @Test
    @DisplayName("/api/v1/auth/me reflects updated role and rejects deleted user tokens")
    void meReflectsRoleChangesAndUserDeletion() throws Exception {
        String adminToken = registerAndLoginAdmin("me.superadmin@example.com", "Password123!");
        String clientToken = registerAndLoginClient("me.target@example.com", "Password123!");

        Long targetId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = 'me.target@example.com'", Long.class);

        mockMvc.perform(patch("/api/v1/admin/users/" + targetId + "/role")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateUserRoleRequest(Role.ADMIN))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email", is("me.target@example.com")))
                .andExpect(jsonPath("$.role", is("ADMIN")));

        mockMvc.perform(delete("/api/v1/admin/users/" + targetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + clientToken))
                .andExpect(status().isUnauthorized());
    }
}
