package io.github.adiyaTakhell.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Tier 3: Pairwise Combinatorial Security Testing")
class Tier3PairwiseCombinationsSecurityE2ETest extends BaseSecurityE2ETest {

    @Test
    @DisplayName("P1: Full Cartesian matrix of User Roles x Resource Types")
    void testPairwise_UserRoleXResourceOwnershipMatrix() throws Exception {
        String ownerToken = registerAndLoginClient("owner.client@example.com", "Pass12345");
        String nonOwnerToken = registerAndLoginClient("nonowner.client@example.com", "Pass12345");
        String adminToken = registerAndLoginAdmin("admin.matrix@example.com", "AdminPass123");

        performCreateShortUrl(ownerToken, "https://client-resource.example.com", "res-client")
                .andExpect(status().isCreated());

        performCreateShortUrl(adminToken, "https://admin-resource.example.com", "res-admin")
                .andExpect(status().isCreated());

        jdbcTemplate.update(
                "INSERT INTO short_links (id, short_code, original_url, user_id, created_at) VALUES (?, ?, ?, NULL, ?)",
                654321L, "res-legacy", "https://legacy-resource.example.com", Instant.now()
        );

        performGetShortUrlDetails(ownerToken, "res-client").andExpect(status().isOk());
        performGetShortUrlDetails(nonOwnerToken, "res-client").andExpect(status().isForbidden());
        performGetShortUrlDetails(adminToken, "res-client").andExpect(status().isOk());
        performGetShortUrlDetails(null, "res-client").andExpect(status().isUnauthorized());

        performGetShortUrlDetails(adminToken, "res-admin").andExpect(status().isOk());
        performGetShortUrlDetails(ownerToken, "res-admin").andExpect(status().isForbidden());
        performGetShortUrlDetails(nonOwnerToken, "res-admin").andExpect(status().isForbidden());
        performGetShortUrlDetails(null, "res-admin").andExpect(status().isUnauthorized());

        performGetShortUrlDetails(adminToken, "res-legacy").andExpect(status().isOk());
        performGetShortUrlDetails(ownerToken, "res-legacy").andExpect(status().isForbidden());
        performGetShortUrlDetails(nonOwnerToken, "res-legacy").andExpect(status().isForbidden());
        performGetShortUrlDetails(null, "res-legacy").andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("P2: Pairwise Token States x Protected Operations Matrix")
    void testPairwise_TokenStateXProtectedEndpointsMatrix() throws Exception {
        String validToken = registerAndLoginClient("token.matrix.user@example.com", "Pass12345");
        performCreateShortUrl(validToken, "https://valid-target.example.com", "valid-target")
                .andExpect(status().isCreated());

        String tamperedSigToken = craftTamperedSignatureToken(validToken);
        String tamperedClaimsToken = craftTamperedPayloadToken(validToken, "ADMIN");
        String expiredToken = craftExpiredToken("expired@example.com", "CLIENT");
        String algNoneToken = craftAlgNoneToken("none@example.com", "CLIENT");

        List<String> invalidTokens = List.of(
                tamperedSigToken,
                tamperedClaimsToken,
                expiredToken,
                algNoneToken,
                "malformed.jwt.token",
                ""
        );

        for (String invalidToken : invalidTokens) {
            var req = performCreateShortUrl(invalidToken.isEmpty() ? null : invalidToken, "https://example.com", "fail-code");
            req.andExpect(status().isUnauthorized());
        }

        for (String invalidToken : invalidTokens) {
            var req = performGetShortUrlDetails(invalidToken.isEmpty() ? null : invalidToken, "valid-target");
            req.andExpect(status().isUnauthorized());
        }
    }

    @Test
    @DisplayName("P3: Pairwise Public Redirection x Token States Matrix")
    void testPairwise_PublicEndpointXTokenStateMatrix() throws Exception {
        String creatorToken = registerAndLoginClient("pub.matrix.creator@example.com", "Pass12345");
        performCreateShortUrl(creatorToken, "https://public-redirect-matrix.example.com", "matrix-pub-code")
                .andExpect(status().isCreated());

        String validToken = creatorToken;
        String tamperedToken = craftTamperedSignatureToken(validToken);
        String expiredToken = craftExpiredToken("exp@example.com", "CLIENT");
        String randomGarbage = "random-nonsense-header";

        List<String> authHeaders = List.of(
                "Bearer " + validToken,
                "Bearer " + tamperedToken,
                "Bearer " + expiredToken,
                "Bearer " + randomGarbage,
                "Basic dXNlcjpwYXNz",
                "" // unauthenticated
        );

        for (String authHeader : authHeaders) {
            performPublicRedirect("matrix-pub-code", authHeader.isEmpty() ? null : authHeader)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://public-redirect-matrix.example.com"));
        }
    }

    @Test
    @DisplayName("P4: Multi-tenant cross-isolation triad (3 tenants x 3 resources = 9 access paths)")
    void testPairwise_MultiClientCrossTenantTriad() throws Exception {
        String tokenA = registerAndLoginClient("tenant.a@example.com", "PassA123");
        String tokenB = registerAndLoginClient("tenant.b@example.com", "PassB123");
        String tokenC = registerAndLoginClient("tenant.c@example.com", "PassC123");

        performCreateShortUrl(tokenA, "https://a.example.com", "code-a").andExpect(status().isCreated());
        performCreateShortUrl(tokenB, "https://b.example.com", "code-b").andExpect(status().isCreated());
        performCreateShortUrl(tokenC, "https://c.example.com", "code-c").andExpect(status().isCreated());

        performGetShortUrlDetails(tokenA, "code-a").andExpect(status().isOk());
        performGetShortUrlDetails(tokenA, "code-b").andExpect(status().isForbidden());
        performGetShortUrlDetails(tokenA, "code-c").andExpect(status().isForbidden());

        performGetShortUrlDetails(tokenB, "code-a").andExpect(status().isForbidden());
        performGetShortUrlDetails(tokenB, "code-b").andExpect(status().isOk());
        performGetShortUrlDetails(tokenB, "code-c").andExpect(status().isForbidden());

        performGetShortUrlDetails(tokenC, "code-a").andExpect(status().isForbidden());
        performGetShortUrlDetails(tokenC, "code-b").andExpect(status().isForbidden());
        performGetShortUrlDetails(tokenC, "code-c").andExpect(status().isOk());
    }

    @Test
    @DisplayName("P5: Registration to Authentication to Authorization lifecycle verification")
    void testPairwise_RegistrationToAuthenticationLifecycle() throws Exception {
        String email = "lifecycle.pairwise@example.com";
        String password = "StrongPassword456!";

        performRegister(email, password).andExpect(status().isCreated());

        Map<String, Object> user = jdbcTemplate.queryForMap("SELECT role, password_hash FROM users WHERE email = ?", email);
        assertThat(user.get("role")).isEqualTo("CLIENT");
        assertThat((String) user.get("password_hash")).startsWith("$2");

        String token = extractToken(performLogin(email, password).andExpect(status().isOk()));

        performCreateShortUrl(token, "https://lifecycle-dest.example.com", "lifecycle-code")
                .andExpect(status().isCreated());

        performGetShortUrlDetails(token, "lifecycle-code")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value("lifecycle-code"));

        performPublicRedirect("lifecycle-code", null)
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "https://lifecycle-dest.example.com"));
    }

    @Test
    @DisplayName("P6: Admin promotion and privilege shift across security boundaries")
    void testPairwise_AdminPromotionAndPrivilegeShift() throws Exception {
        String clientAToken = registerAndLoginClient("target.client@example.com", "ClientPass1");
        performCreateShortUrl(clientAToken, "https://target-data.example.com", "target-data-link")
                .andExpect(status().isCreated());

        String promotedUserEmail = "promote.me@example.com";
        String promotedUserPass = "PromotePass123";

        String beforePromotionToken = registerAndLoginClient(promotedUserEmail, promotedUserPass);
        performGetShortUrlDetails(beforePromotionToken, "target-data-link")
                .andExpect(status().isForbidden());

        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", promotedUserEmail);

        String afterPromotionToken = extractToken(performLogin(promotedUserEmail, promotedUserPass).andExpect(status().isOk()));
        performGetShortUrlDetails(afterPromotionToken, "target-data-link")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.originalUrl").value("https://target-data.example.com"));
    }

    @Test
    @DisplayName("P7: Forged role elevation in client token signature is cryptographically rejected")
    void testPairwise_ForgedRoleClaimsInClientToken() throws Exception {
        String legitClientToken = registerAndLoginClient("attacker.client@example.com", "Pass12345");
        String victimToken = registerAndLoginClient("victim.client@example.com", "Pass12345");

        performCreateShortUrl(victimToken, "https://victim-secrets.example.com", "victim-link")
                .andExpect(status().isCreated());

        // Attacker modifies their JWT payload to claim ADMIN role while keeping client signature
        String forgedAdminToken = craftTamperedPayloadToken(legitClientToken, "ADMIN");

        // Server must detect signature mismatch and return 401 Unauthorized
        mockMvc.perform(get("/api/v1/urls/{shortCode}", "victim-link")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + forgedAdminToken))
                .andExpect(status().isUnauthorized());
    }
}
