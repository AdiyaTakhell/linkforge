package io.github.adiyaTakhell.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Tier 4: Real-World Security Scenarios & User Journeys")
class Tier4RealWorldScenariosSecurityE2ETest extends BaseSecurityE2ETest {

    @Test
    @DisplayName("Scenario 1: Client Lifecycle (Register -> Login -> Create Links -> Retrieve Details -> Public Redirect)")
    void testScenario1_ClientFullLifecycle() throws Exception {
        String clientEmail = "lifecycle.client@company.com";
        String clientPass = "UltraSecure#2026";

        performRegister(clientEmail, clientPass)
                .andExpect(status().isCreated());

        ResultActions loginResult = performLogin(clientEmail, clientPass)
                .andExpect(status().isOk());
        String jwtToken = extractToken(loginResult);
        assertThat(jwtToken).isNotBlank();

        String customCode = "spring-summit";
        String targetUrl = "https://spring.io/events/summit";
        performCreateShortUrl(jwtToken, targetUrl, customCode)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shortCode").value(customCode))
                .andExpect(jsonPath("$.originalUrl").value(targetUrl));

        ResultActions autoGenResult = performCreateShortUrl(jwtToken, "https://docs.spring.io/release-notes", null)
                .andExpect(status().isCreated());
        String generatedCode = objectMapper.readTree(autoGenResult.andReturn().getResponse().getContentAsString())
                .get("shortCode").asText();
        assertThat(generatedCode).isNotBlank();

        performGetShortUrlDetails(jwtToken, customCode)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(customCode))
                .andExpect(jsonPath("$.originalUrl").value(targetUrl));

        performGetShortUrlDetails(jwtToken, generatedCode)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(generatedCode));

        performPublicRedirect(customCode, null)
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, targetUrl));

        performPublicRedirect(generatedCode, null)
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "https://docs.spring.io/release-notes"));
    }

    @Test
    @DisplayName("Scenario 2: Multi-Tenant Client Isolation (Alpha creates sensitive link; Beta tries to inspect -> 403 Forbidden)")
    void testScenario2_MultiTenantClientIsolation() throws Exception {
        String alphaEmail = "corp.alpha@example.com";
        String alphaToken = registerAndLoginClient(alphaEmail, "AlphaPass123!");
        String confidentialUrl = "https://alpha.internal.net/strategy-2026.pdf";
        String alphaShortCode = "alpha-confid";

        performCreateShortUrl(alphaToken, confidentialUrl, alphaShortCode)
                .andExpect(status().isCreated());

        String betaEmail = "corp.beta@example.com";
        String betaToken = registerAndLoginClient(betaEmail, "BetaPass456!");
        String betaShortCode = "beta-marketing";

        performCreateShortUrl(betaToken, "https://beta.com/marketing", betaShortCode)
                .andExpect(status().isCreated());

        ResultActions betaSnoopAttempt = performGetShortUrlDetails(betaToken, alphaShortCode);
        assertStandardErrorResponse(betaSnoopAttempt, 403, "/api/v1/urls/" + alphaShortCode);

        performGetShortUrlDetails(alphaToken, alphaShortCode)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.originalUrl").value(confidentialUrl));

        ResultActions alphaSnoopAttempt = performGetShortUrlDetails(alphaToken, betaShortCode);
        assertStandardErrorResponse(alphaSnoopAttempt, 403, "/api/v1/urls/" + betaShortCode);

        performGetShortUrlDetails(betaToken, betaShortCode)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(betaShortCode));
    }

    @Test
    @DisplayName("Scenario 3: Admin Supervision & Governance (Client creates link; Admin retrieves details -> 200 OK)")
    void testScenario3_AdminSupervisionAndGovernance() throws Exception {
        String clientEmail = "user.client@example.com";
        String clientToken = registerAndLoginClient(clientEmail, "UserPass123!");
        String clientLinkCode = "client-proj-plan";
        performCreateShortUrl(clientToken, "https://client.internal/plan", clientLinkCode)
                .andExpect(status().isCreated());

        String adminEmail = "security.admin@example.com";
        String adminToken = registerAndLoginAdmin(adminEmail, "AdminMasterPass1!");

        performGetShortUrlDetails(adminToken, clientLinkCode)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(clientLinkCode))
                .andExpect(jsonPath("$.originalUrl").value("https://client.internal/plan"));

        String adminLinkCode = "admin-audit";
        performCreateShortUrl(adminToken, "https://audit.corp.internal/log", adminLinkCode)
                .andExpect(status().isCreated());

        ResultActions clientAttemptOnAdmin = performGetShortUrlDetails(clientToken, adminLinkCode);
        assertStandardErrorResponse(clientAttemptOnAdmin, 403, "/api/v1/urls/" + adminLinkCode);

        assertStandardErrorResponse(performGetShortUrlDetails(adminToken, "ghost-code"), 404, "/api/v1/urls/ghost-code");
    }

    @Test
    @DisplayName("Scenario 4: Anonymous User Experience & Boundary Enforcement (Public redirect -> 302, protected -> 401, then registers)")
    void testScenario4_AnonymousUserExperienceAndSecurityBoundaries() throws Exception {
        String existingToken = registerAndLoginClient("creator@example.com", "CreatorPass1!");
        String activeCode = "welcome-portal";
        performCreateShortUrl(existingToken, "https://welcome.example.com", activeCode)
                .andExpect(status().isCreated());

        performPublicRedirect(activeCode, null)
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, "https://welcome.example.com"));

        ResultActions unauthCreate = performCreateShortUrl(null, "https://attempt.example.com", "anon-code");
        assertStandardErrorResponse(unauthCreate, 401, "/api/v1/urls");

        ResultActions unauthDetails = performGetShortUrlDetails(null, activeCode);
        assertStandardErrorResponse(unauthDetails, 401, "/api/v1/urls/" + activeCode);

        String newEmail = "converted.user@example.com";
        String newPass = "ConvertedUserPass1!";
        performRegister(newEmail, newPass).andExpect(status().isCreated());

        String userToken = extractToken(performLogin(newEmail, newPass).andExpect(status().isOk()));

        performCreateShortUrl(userToken, "https://attempt.example.com", "converted-code")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shortCode").value("converted-code"));

        performGetShortUrlDetails(userToken, "converted-code")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value("converted-code"));
    }

    @Test
    @DisplayName("Scenario 5: Token Expiration, Tampering & Cryptographic Integrity Flow")
    void testScenario5_TokenTamperingAndCryptographicIntegrity() throws Exception {
        String clientEmail = "crypto.target@example.com";
        String clientPass = "StrongCryptoPass1!";
        String validToken = registerAndLoginClient(clientEmail, clientPass);

        String testCode = "crypto-resource";
        performCreateShortUrl(validToken, "https://crypto.example.com", testCode)
                .andExpect(status().isCreated());

        String tamperedSigToken = craftTamperedSignatureToken(validToken);
        mockMvc.perform(get("/api/v1/urls/{shortCode}", testCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedSigToken))
                .andExpect(status().isUnauthorized());

        String tamperedClaimsToken = craftTamperedPayloadToken(validToken, "ADMIN");
        mockMvc.perform(get("/api/v1/urls/{shortCode}", testCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedClaimsToken))
                .andExpect(status().isUnauthorized());

        String algNoneToken = craftAlgNoneToken(clientEmail, "CLIENT");
        mockMvc.perform(get("/api/v1/urls/{shortCode}", testCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + algNoneToken))
                .andExpect(status().isUnauthorized());

        String expiredToken = craftExpiredToken(clientEmail, "CLIENT");
        mockMvc.perform(get("/api/v1/urls/{shortCode}", testCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());

        String truncatedToken = validToken.substring(0, validToken.length() - 8);
        mockMvc.perform(get("/api/v1/urls/{shortCode}", testCode)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + truncatedToken))
                .andExpect(status().isUnauthorized());

        performGetShortUrlDetails(validToken, testCode)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortCode").value(testCode))
                .andExpect(jsonPath("$.originalUrl").value("https://crypto.example.com"));
    }
}
