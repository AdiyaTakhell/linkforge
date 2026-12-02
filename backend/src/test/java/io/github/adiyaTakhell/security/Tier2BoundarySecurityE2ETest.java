package io.github.adiyaTakhell.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Tier 2: Boundary & Corner Cases Security Coverage")
class Tier2BoundarySecurityE2ETest extends BaseSecurityE2ETest {

    @Nested
    @DisplayName("Feature 1: User Registration Boundaries (Tier 2)")
    class UserRegistrationBoundaries {

        @Test
        @DisplayName("B1-01: Duplicate email registration returns HTTP 409 Conflict")
        void testRegister_DuplicateEmail_ReturnsConflict() throws Exception {
            performRegister("duplicate@example.com", "FirstPassword123")
                    .andExpect(status().isCreated());

            ResultActions duplicateAttempt = performRegister("duplicate@example.com", "SecondPassword456");
            duplicateAttempt.andExpect(status().isConflict());
        }

        @Test
        @DisplayName("B1-02: Invalid email format returns HTTP 400 Bad Request with validation errors")
        void testRegister_InvalidEmailFormat_Returns400() throws Exception {
            performRegister("not-a-valid-email", "SecurePass123")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.validationErrors.email").exists());
        }

        @Test
        @DisplayName("B1-03: Blank email returns HTTP 400 Bad Request")
        void testRegister_BlankEmail_Returns400() throws Exception {
            performRegister("   ", "SecurePass123")
                    .andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("B1-04: Blank password returns HTTP 400 Bad Request")
        void testRegister_BlankPassword_Returns400() throws Exception {
            performRegister("valid.user@example.com", "   ")
                    .andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("B1-05: Empty JSON body returns HTTP 400 Bad Request")
        void testRegister_EmptyJsonBody_Returns400() throws Exception {
            performRegisterRaw("{}")
                    .andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("B1-06: Malformed JSON syntax returns HTTP 400 Bad Request")
        void testRegister_MalformedJsonSyntax_Returns400() throws Exception {
            performRegisterRaw("{\"email\": \"broken\", \"password\":")
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("Feature 2: User Authentication Boundaries (Tier 2)")
    class UserAuthenticationBoundaries {

        @Test
        @DisplayName("B2-01: Authentication with unregistered email returns HTTP 401 Unauthorized")
        void testLogin_NonExistentEmail_Returns401() throws Exception {
            ResultActions result = performLogin("nonexistent@example.com", "AnyPassword123");
            assertStandardErrorResponse(result, 401, "/api/v1/auth/login");
        }

        @Test
        @DisplayName("B2-02: Authentication with existing email but incorrect password returns HTTP 401 Unauthorized")
        void testLogin_WrongPassword_Returns401() throws Exception {
            performRegister("target.user@example.com", "CorrectPassword123")
                    .andExpect(status().isCreated());

            ResultActions result = performLogin("target.user@example.com", "WrongPassword999");
            assertStandardErrorResponse(result, 401, "/api/v1/auth/login");
        }

        @Test
        @DisplayName("B2-03: Authentication with blank email rejected with HTTP 400 or 401")
        void testLogin_BlankEmail_Rejected() throws Exception {
            ResultActions result = performLogin("   ", "SomePassword123");
            int code = result.andReturn().getResponse().getStatus();
            assertThat(code).isIn(400, 401);
        }

        @Test
        @DisplayName("B2-04: Authentication with blank password rejected with HTTP 400 or 401")
        void testLogin_BlankPassword_Rejected() throws Exception {
            performRegister("blank.pwd@example.com", "CorrectPass123").andExpect(status().isCreated());

            ResultActions result = performLogin("blank.pwd@example.com", "   ");
            int code = result.andReturn().getResponse().getStatus();
            assertThat(code).isIn(400, 401);
        }

        @Test
        @DisplayName("B2-05: Email normalization: registration with mixed case allows lowercase login")
        void testLogin_EmailCaseInsensitivity_Succeeds() throws Exception {
            performRegister("MixedCaseUser@Example.Com", "Password123")
                    .andExpect(status().isCreated());

            performLogin("mixedcaseuser@example.com", "Password123")
                    .andExpect(status().isOk());
        }
    }

    @Nested
    @DisplayName("Feature 3: Stateless JWT Bearer Token Boundaries (Tier 2)")
    class StatelessJwtTokenBoundaries {

        @Test
        @DisplayName("B3-01: Missing Authorization header on POST /api/v1/urls returns HTTP 401 Unauthorized")
        void testBearerToken_MissingHeaderOnCreate_Returns401() throws Exception {
            ResultActions result = performCreateShortUrl(null, "https://example.com", "no-auth-code");
            assertStandardErrorResponse(result, 401, "/api/v1/urls");
        }

        @Test
        @DisplayName("B3-02: Missing Authorization header on GET /api/v1/urls/{code} returns HTTP 401 Unauthorized")
        void testBearerToken_MissingHeaderOnDetails_Returns401() throws Exception {
            ResultActions result = performGetShortUrlDetails(null, "any-code");
            assertStandardErrorResponse(result, 401, "/api/v1/urls/any-code");
        }

        @Test
        @DisplayName("B3-03: Malformed prefix (Basic/Token instead of Bearer) returns HTTP 401 Unauthorized")
        void testBearerToken_MalformedPrefix_Returns401() throws Exception {
            mockMvc.perform(get("/api/v1/urls/{shortCode}", "any-code")
                            .header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz"))
                    .andExpect(status().isUnauthorized());

            mockMvc.perform(get("/api/v1/urls/{shortCode}", "any-code")
                            .header(HttpHeaders.AUTHORIZATION, "Token some-opaque-token"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("B3-04: Empty Bearer header without token returns HTTP 401 Unauthorized")
        void testBearerToken_EmptyBearer_Returns401() throws Exception {
            mockMvc.perform(get("/api/v1/urls/{shortCode}", "any-code")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer "))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("B3-05: Truncated or syntactically invalid JWT returns HTTP 401 Unauthorized")
        void testBearerToken_TruncatedToken_Returns401() throws Exception {
            mockMvc.perform(get("/api/v1/urls/{shortCode}", "any-code")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer eyJhbGciOiJIUzI1NiJ9.incomplete"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("B3-06: JWT with tampered signature returns HTTP 401 Unauthorized")
        void testBearerToken_TamperedSignature_Returns401() throws Exception {
            String validToken = registerAndLoginClient("client.tamper.sig@example.com", "Pass12345");
            String tamperedToken = craftTamperedSignatureToken(validToken);

            mockMvc.perform(get("/api/v1/urls/{shortCode}", "any-code")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedToken))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("B3-07: JWT with tampered claims payload returns HTTP 401 Unauthorized")
        void testBearerToken_TamperedClaims_Returns401() throws Exception {
            String validToken = registerAndLoginClient("client.tamper.claims@example.com", "Pass12345");
            String forgedToken = craftTamperedPayloadToken(validToken, "ADMIN");

            mockMvc.perform(get("/api/v1/urls/{shortCode}", "any-code")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + forgedToken))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("B3-08: Expired JWT token returns HTTP 401 Unauthorized")
        void testBearerToken_ExpiredToken_Returns401() throws Exception {
            String expiredToken = craftExpiredToken("expired.user@example.com", "CLIENT");

            ResultActions result = mockMvc.perform(get("/api/v1/urls/{shortCode}", "any-code")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken));

            assertStandardErrorResponse(result, 401, "/api/v1/urls/any-code");
        }

        @Test
        @DisplayName("B3-09: Unsigned JWT with alg: none returns HTTP 401 Unauthorized")
        void testBearerToken_AlgNone_Returns401() throws Exception {
            String algNoneToken = craftAlgNoneToken("attacker@example.com", "ADMIN");

            ResultActions result = mockMvc.perform(get("/api/v1/urls/{shortCode}", "any-code")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + algNoneToken));

            assertStandardErrorResponse(result, 401, "/api/v1/urls/any-code");
        }
    }

    @Nested
    @DisplayName("Feature 4: Public URL Redirection Boundaries (Tier 2)")
    class PublicUrlRedirectionBoundaries {

        @Test
        @DisplayName("B4-01: Non-existent shortCode returns HTTP 404 Not Found without requiring auth")
        void testPublicRedirect_NonExistentCode_Returns404() throws Exception {
            performPublicRedirect("non-existent-xyz", null)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404));
        }

        @Test
        @DisplayName("B4-02: Expired shortCode returns HTTP 410 Gone without requiring auth")
        void testPublicRedirect_ExpiredCode_Returns410() throws Exception {
            String token = registerAndLoginClient("client.exp.red@example.com", "Pass12345");
            Instant pastTime = Instant.now().minusSeconds(3600);

            jdbcTemplate.update(
                    "INSERT INTO short_links (id, short_code, original_url, expires_at, created_at) VALUES (?, ?, ?, ?, ?)",
                    888888L, "expired-red", "https://expired.example.com", pastTime, Instant.now().minusSeconds(7200)
            );

            performPublicRedirect("expired-red", null)
                    .andExpect(status().isGone())
                    .andExpect(jsonPath("$.status").value(410));
        }

        @Test
        @DisplayName("B4-03: Minimum length shortCode (1 character) redirects successfully")
        void testPublicRedirect_BoundaryLength_1Char_Returns302() throws Exception {
            String token = registerAndLoginClient("client.min.len@example.com", "Pass12345");
            performCreateShortUrl(token, "https://min-len.example.com", "a")
                    .andExpect(status().isCreated());

            performPublicRedirect("a", null)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://min-len.example.com"));
        }

        @Test
        @DisplayName("B4-04: Maximum length shortCode (16 characters) redirects successfully")
        void testPublicRedirect_BoundaryLength_16Chars_Returns302() throws Exception {
            String token = registerAndLoginClient("client.max.len@example.com", "Pass12345");
            String maxCode = "1234567890abcdef"; // 16 chars
            performCreateShortUrl(token, "https://max-len.example.com", maxCode)
                    .andExpect(status().isCreated());

            performPublicRedirect(maxCode, null)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://max-len.example.com"));
        }

        @Test
        @DisplayName("B4-05: ShortCode containing hyphens and underscores redirects successfully")
        void testPublicRedirect_AllowedSpecialChars_Returns302() throws Exception {
            String token = registerAndLoginClient("client.spec.chars@example.com", "Pass12345");
            performCreateShortUrl(token, "https://special-chars.example.com", "my_special-code")
                    .andExpect(status().isCreated());

            performPublicRedirect("my_special-code", null)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://special-chars.example.com"));
        }
    }

    @Nested
    @DisplayName("Feature 5: Authenticated URL Creation Boundaries (Tier 2)")
    class AuthenticatedUrlCreationBoundaries {

        @Test
        @DisplayName("B5-01: Unauthenticated request to POST /api/v1/urls returns HTTP 401 Unauthorized")
        void testCreateUrl_Unauthenticated_Returns401() throws Exception {
            ResultActions result = performCreateShortUrl(null, "https://example.com", "no-auth-url");
            assertStandardErrorResponse(result, 401, "/api/v1/urls");
        }

        @Test
        @DisplayName("B5-02: Creation with invalid URL format returns HTTP 400 Bad Request")
        void testCreateUrl_InvalidUrlFormat_Returns400() throws Exception {
            String token = registerAndLoginClient("client.bad.url@example.com", "Pass12345");

            performCreateShortUrl(token, "htp:/invalid-url", "bad-url-code")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.validationErrors.originalUrl").exists());
        }

        @Test
        @DisplayName("B5-03: Creation with blank originalUrl returns HTTP 400 Bad Request")
        void testCreateUrl_BlankUrl_Returns400() throws Exception {
            String token = registerAndLoginClient("client.blank.url@example.com", "Pass12345");

            performCreateShortUrl(token, "   ", "blank-url-code")
                    .andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("B5-04: Creation with already existing custom shortCode returns HTTP 409 Conflict")
        void testCreateUrl_DuplicateCustomCode_Returns409() throws Exception {
            String token1 = registerAndLoginClient("client.dup1@example.com", "Pass12345");
            String token2 = registerAndLoginClient("client.dup2@example.com", "Pass12345");

            performCreateShortUrl(token1, "https://first.example.com", "same-custom-code")
                    .andExpect(status().isCreated());

            performCreateShortUrl(token2, "https://second.example.com", "same-custom-code")
                    .andExpect(status().isConflict());
        }

        @Test
        @DisplayName("B5-05: Creation with customCode exceeding 16 characters returns HTTP 400 Bad Request")
        void testCreateUrl_CustomCodeExceeds16Chars_Returns400() throws Exception {
            String token = registerAndLoginClient("client.overflow@example.com", "Pass12345");
            String tooLongCode = "12345678901234567"; // 17 chars

            performCreateShortUrl(token, "https://example.com", tooLongCode)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.validationErrors.customCode").exists());
        }

        @Test
        @DisplayName("B5-06: Creation with invalid characters in customCode returns HTTP 400 Bad Request")
        void testCreateUrl_CustomCodeWithInvalidChars_Returns400() throws Exception {
            String token = registerAndLoginClient("client.invalid.chars@example.com", "Pass12345");

            performCreateShortUrl(token, "https://example.com", "invalid@custom#code")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.validationErrors.customCode").exists());
        }
    }

    @Nested
    @DisplayName("Feature 6: CLIENT URL Ownership Boundaries (Tier 2)")
    class ClientOwnershipBoundaries {

        @Test
        @DisplayName("B6-01: Non-owner 403 Forbidden response does not leak destination URL or metadata")
        void testClientOwnership_NonOwnerCannotSeeMetadata() throws Exception {
            String tokenA = registerAndLoginClient("client.secret.a@example.com", "Pass12345");
            String tokenB = registerAndLoginClient("client.snoop.b@example.com", "Pass12345");

            String secretDestination = "https://confidential-financial-report-internal.example.com";
            performCreateShortUrl(tokenA, secretDestination, "secret-report")
                    .andExpect(status().isCreated());

            ResultActions result = performGetShortUrlDetails(tokenB, "secret-report")
                    .andExpect(status().isForbidden());

            String body = result.andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain(secretDestination);
        }

        @Test
        @DisplayName("B6-02: Strict multi-tenant cross-isolation between multiple users and multiple URLs")
        void testClientOwnership_MultipleOwners_StrictCrossIsolation() throws Exception {
            String token1 = registerAndLoginClient("client.tenant1@example.com", "Pass12345");
            String token2 = registerAndLoginClient("client.tenant2@example.com", "Pass12345");

            performCreateShortUrl(token1, "https://t1-link1.example.com", "t1-code1").andExpect(status().isCreated());
            performCreateShortUrl(token1, "https://t1-link2.example.com", "t1-code2").andExpect(status().isCreated());
            performCreateShortUrl(token2, "https://t2-link1.example.com", "t2-code1").andExpect(status().isCreated());
            performCreateShortUrl(token2, "https://t2-link2.example.com", "t2-code2").andExpect(status().isCreated());

            performGetShortUrlDetails(token2, "t1-code1").andExpect(status().isForbidden());
            performGetShortUrlDetails(token2, "t1-code2").andExpect(status().isForbidden());

            performGetShortUrlDetails(token1, "t2-code1").andExpect(status().isForbidden());
            performGetShortUrlDetails(token1, "t2-code2").andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("B6-03: Non-owner accessing another's expired URL receives HTTP 403 Forbidden")
        void testClientOwnership_NonOwnerOnExpiredUrl_Returns403() throws Exception {
            String tokenOwner = registerAndLoginClient("client.owner.exp@example.com", "Pass12345");
            String tokenIntruder = registerAndLoginClient("client.intruder.exp@example.com", "Pass12345");

            Long ownerId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, "client.owner.exp@example.com");
            Instant past = Instant.now().minusSeconds(100);

            jdbcTemplate.update(
                    "INSERT INTO short_links (id, short_code, original_url, user_id, expires_at, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    777777L, "owner-exp-code", "https://expired-private.example.com", ownerId, past, Instant.now().minusSeconds(200)
            );

            // Intruder must be denied with 403 Forbidden (ownership check takes precedence)
            performGetShortUrlDetails(tokenIntruder, "owner-exp-code")
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("B6-04: Authenticated client accessing non-existent shortCode returns HTTP 404 Not Found")
        void testClientOwnership_NonExistentUrl_Returns404() throws Exception {
            String token = registerAndLoginClient("client.notfound@example.com", "Pass12345");

            ResultActions result = performGetShortUrlDetails(token, "completely-imaginary-code");
            assertStandardErrorResponse(result, 404, "/api/v1/urls/completely-imaginary-code");
        }
    }

    @Nested
    @DisplayName("Feature 7: ADMIN Global Privilege Boundaries (Tier 2)")
    class AdminGlobalPrivilegeBoundaries {

        @Test
        @DisplayName("B7-01: ADMIN accessing non-existent URL receives HTTP 404 Not Found (not 403 Forbidden)")
        void testAdmin_NonExistentUrl_Returns404Not403() throws Exception {
            String adminToken = registerAndLoginAdmin("admin.nonexistent@example.com", "AdminPass123");

            ResultActions result = performGetShortUrlDetails(adminToken, "non-existent-admin-lookup");
            assertStandardErrorResponse(result, 404, "/api/v1/urls/non-existent-admin-lookup");
        }

        @Test
        @DisplayName("B7-02: Normal CLIENT attempting to access link created by ADMIN receives HTTP 403 Forbidden")
        void testAdmin_ClientCannotAccessAdminUrl() throws Exception {
            String adminToken = registerAndLoginAdmin("admin.creator@example.com", "AdminPass123");
            String clientToken = registerAndLoginClient("client.peeker@example.com", "ClientPass123");

            performCreateShortUrl(adminToken, "https://admin-confidential.example.com", "admin-internal")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(clientToken, "admin-internal")
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("B7-03: Token claiming ADMIN role with corrupted signature returns HTTP 401 Unauthorized")
        void testAdmin_TamperedAdminToken_Returns401() throws Exception {
            String validAdminToken = registerAndLoginAdmin("admin.legit@example.com", "AdminPass123");
            String tamperedAdminToken = craftTamperedSignatureToken(validAdminToken);

            mockMvc.perform(get("/api/v1/urls/{shortCode}", "any-code")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedAdminToken))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("B7-04: Multiple independent ADMIN users can all access any CLIENT short URL")
        void testAdmin_MultipleAdminsCanAllAccessClientLink() throws Exception {
            String clientToken = registerAndLoginClient("client.multiadmin@example.com", "Pass12345");
            String admin1Token = registerAndLoginAdmin("admin.first@example.com", "AdminPass1");
            String admin2Token = registerAndLoginAdmin("admin.second@example.com", "AdminPass2");

            performCreateShortUrl(clientToken, "https://client-shared.example.com", "shared-link")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(admin1Token, "shared-link").andExpect(status().isOk());
            performGetShortUrlDetails(admin2Token, "shared-link").andExpect(status().isOk());
        }
    }
}
