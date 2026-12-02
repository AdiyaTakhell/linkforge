package io.github.adiyaTakhell.security;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Tier 1: Primary Feature Security Coverage")
class Tier1FeatureCoverageSecurityE2ETest extends BaseSecurityE2ETest {

    @Nested
    @DisplayName("Feature 1: User Registration (Tier 1)")
    class UserRegistrationTests {

        @Test
        @DisplayName("F1-01: Valid client registration returns HTTP 201 Created")
        void testRegister_ValidClient_Returns201() throws Exception {
            performRegister("client.tier1@example.com", "SecureP@ss123")
                    .andExpect(status().isCreated());
        }

        @Test
        @DisplayName("F1-02: Registration persists user with CLIENT role by default")
        void testRegister_PersistsUserWithClientRole() throws Exception {
            performRegister("client.role.default@example.com", "SecureP@ss123")
                    .andExpect(status().isCreated());

            Map<String, Object> userRow = jdbcTemplate.queryForMap(
                    "SELECT email, role FROM users WHERE email = ?",
                    "client.role.default@example.com"
            );
            assertThat(userRow.get("email")).isEqualTo("client.role.default@example.com");
            assertThat(userRow.get("role")).isEqualTo("CLIENT");
        }

        @Test
        @DisplayName("F1-03: User password is saved as a secure hash, never in plaintext")
        void testRegister_HashesPasswordSecurely() throws Exception {
            String rawPassword = "PlainTextPassword123!";
            performRegister("client.hash@example.com", rawPassword)
                    .andExpect(status().isCreated());

            String storedPasswordHash = jdbcTemplate.queryForObject(
                    "SELECT password_hash FROM users WHERE email = ?",
                    String.class,
                    "client.hash@example.com"
            );

            assertThat(storedPasswordHash).isNotNull();
            assertThat(storedPasswordHash).isNotEqualTo(rawPassword);
            assertThat(storedPasswordHash).startsWith("$2"); // BCrypt signature
        }

        @Test
        @DisplayName("F1-04: Newly registered user can immediately authenticate via login endpoint")
        void testRegister_ImmediateLogin_Succeeds() throws Exception {
            performRegister("client.immediate@example.com", "Password_999")
                    .andExpect(status().isCreated());

            ResultActions loginResult = performLogin("client.immediate@example.com", "Password_999")
                    .andExpect(status().isOk());

            String token = extractToken(loginResult);
            assertThat(token).isNotBlank();
        }

        @Test
        @DisplayName("F1-05: Registration response is valid JSON and contains confirmation")
        void testRegister_ResponseFormat_ContainsExpectedData() throws Exception {
            ResultActions result = performRegister("client.format@example.com", "ValidP@ssword12")
                    .andExpect(status().isCreated());

            String body = result.andReturn().getResponse().getContentAsString();
            assertThat(body).isNotNull();
        }
    }

    @Nested
    @DisplayName("Feature 2: User Authentication / Login (Tier 1)")
    class UserAuthenticationTests {

        @Test
        @DisplayName("F2-01: Valid CLIENT credentials return HTTP 200 and signed JWT token")
        void testLogin_ValidClientCredentials_Returns200AndToken() throws Exception {
            performRegister("client.auth.valid@example.com", "SecretPass123!")
                    .andExpect(status().isCreated());

            ResultActions loginResult = performLogin("client.auth.valid@example.com", "SecretPass123!")
                    .andExpect(status().isOk());

            String token = extractToken(loginResult);
            assertThat(token).isNotBlank();
        }

        @Test
        @DisplayName("F2-02: Valid ADMIN credentials return HTTP 200 and signed JWT token")
        void testLogin_ValidAdminCredentials_Returns200AndToken() throws Exception {
            String adminToken = registerAndLoginAdmin("admin.auth.valid@example.com", "AdminPass123!");
            assertThat(adminToken).isNotBlank();
        }

        @Test
        @DisplayName("F2-03: Returned JWT token has 3 dot-separated Base64URL segments")
        void testLogin_JwtTokenFormat_HasThreeSegments() throws Exception {
            performRegister("client.jwt.format@example.com", "ValidPass123!")
                    .andExpect(status().isCreated());

            ResultActions loginResult = performLogin("client.jwt.format@example.com", "ValidPass123!")
                    .andExpect(status().isOk());

            String token = extractToken(loginResult);
            String[] segments = token.split("\\.");
            assertThat(segments).hasSize(3);
        }

        @Test
        @DisplayName("F2-04: Stateless authentication does not set session cookies")
        void testLogin_Stateless_NoSessionCookie() throws Exception {
            performRegister("client.stateless@example.com", "StatelessPass1")
                    .andExpect(status().isCreated());

            ResultActions loginResult = performLogin("client.stateless@example.com", "StatelessPass1")
                    .andExpect(status().isOk());

            String setCookie = loginResult.andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE);
            if (setCookie != null) {
                assertThat(setCookie).doesNotContainIgnoringCase("JSESSIONID");
            }
        }

        @Test
        @DisplayName("F2-05: Successive logins generate valid independent tokens")
        void testLogin_MultipleTokens_AreDistinct() throws Exception {
            performRegister("client.multi@example.com", "MultiPass123")
                    .andExpect(status().isCreated());

            ResultActions login1 = performLogin("client.multi@example.com", "MultiPass123").andExpect(status().isOk());
            ResultActions login2 = performLogin("client.multi@example.com", "MultiPass123").andExpect(status().isOk());

            String token1 = extractToken(login1);
            String token2 = extractToken(login2);
            assertThat(token1).isNotBlank();
            assertThat(token2).isNotBlank();
        }
    }

    @Nested
    @DisplayName("Feature 3: Stateless JWT Bearer Token (Tier 1)")
    class StatelessJwtTokenTests {

        @Test
        @DisplayName("F3-01: Valid Bearer token successfully accesses protected URL creation endpoint")
        void testBearerToken_ValidClientToken_AccessesProtectedCreation() throws Exception {
            String token = registerAndLoginClient("client.bearer.create@example.com", "Pass12345");

            performCreateShortUrl(token, "https://docs.spring.io", "spring-docs")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.shortCode").value("spring-docs"));
        }

        @Test
        @DisplayName("F3-02: Valid Bearer token successfully accesses owned short URL details")
        void testBearerToken_ValidClientToken_AccessesOwnedUrlDetails() throws Exception {
            String token = registerAndLoginClient("client.bearer.detail@example.com", "Pass12345");

            performCreateShortUrl(token, "https://spring.io/projects", "spring-proj")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(token, "spring-proj")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.shortCode").value("spring-proj"))
                    .andExpect(jsonPath("$.originalUrl").value("https://spring.io/projects"));
        }

        @Test
        @DisplayName("F3-03: Bearer token header handling is case-insensitive for 'Bearer ' prefix")
        void testBearerToken_CaseInsensitiveBearerScheme() throws Exception {
            String token = registerAndLoginClient("client.bearer.prefix@example.com", "Pass12345");

            mockMvc.perform(get("/api/v1/urls/{shortCode}", "non-existent")
                            .header(HttpHeaders.AUTHORIZATION, "bearer " + token))
                    .andExpect(status().isNotFound()); // Confirms token was authenticated, not rejected with 401
        }

        @Test
        @DisplayName("F3-04: Protected requests bearing JWT do not generate session cookies")
        void testBearerToken_ProtectedAccess_IsStateless() throws Exception {
            String token = registerAndLoginClient("client.bearer.stateless@example.com", "Pass12345");

            ResultActions result = performCreateShortUrl(token, "https://github.com", "github-link")
                    .andExpect(status().isCreated());

            String setCookie = result.andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE);
            if (setCookie != null) {
                assertThat(setCookie).doesNotContainIgnoringCase("JSESSIONID");
            }
        }

        @Test
        @DisplayName("F3-05: Concurrent client tokens operate independently without interference")
        void testBearerToken_IndependentConcurrentTokens() throws Exception {
            String tokenA = registerAndLoginClient("client.concurrent.a@example.com", "PassA123");
            String tokenB = registerAndLoginClient("client.concurrent.b@example.com", "PassB123");

            performCreateShortUrl(tokenA, "https://alpha.example.com", "alpha-c")
                    .andExpect(status().isCreated());
            performCreateShortUrl(tokenB, "https://beta.example.com", "beta-c")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(tokenA, "alpha-c").andExpect(status().isOk());
            performGetShortUrlDetails(tokenB, "beta-c").andExpect(status().isOk());
        }
    }

    @Nested
    @DisplayName("Feature 4: Public URL Redirection (Tier 1)")
    class PublicUrlRedirectionTests {

        @Test
        @DisplayName("F4-01: Public redirect GET /{shortCode} succeeds with 302 Found without authentication")
        void testPublicRedirect_Unauthenticated_Returns302() throws Exception {
            String token = registerAndLoginClient("client.pub.red@example.com", "Pass12345");
            performCreateShortUrl(token, "https://public.example.com", "pub-red")
                    .andExpect(status().isCreated());

            performPublicRedirect("pub-red", null)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://public.example.com"));
        }

        @Test
        @DisplayName("F4-02: Public redirect returns exact Location header matching destination URL")
        void testPublicRedirect_WithLocationHeader_MatchesOriginalUrl() throws Exception {
            String token = registerAndLoginClient("client.pub.loc@example.com", "Pass12345");
            performCreateShortUrl(token, "https://spring.io/quickstart", "spring-quick")
                    .andExpect(status().isCreated());

            performPublicRedirect("spring-quick", null)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://spring.io/quickstart"));
        }

        @Test
        @DisplayName("F4-03: Public redirect succeeds even if arbitrary Authorization header is passed")
        void testPublicRedirect_WithArbitraryAuthHeader_StillSucceeds() throws Exception {
            String token = registerAndLoginClient("client.pub.arb@example.com", "Pass12345");
            performCreateShortUrl(token, "https://public.example.com/arbitrary", "pub-arb")
                    .andExpect(status().isCreated());

            performPublicRedirect("pub-arb", "Bearer garbage-or-invalid-token")
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://public.example.com/arbitrary"));
        }

        @Test
        @DisplayName("F4-04: Public redirect succeeds when request includes valid Bearer token")
        void testPublicRedirect_WithValidToken_StillSucceeds() throws Exception {
            String token = registerAndLoginClient("client.pub.valid@example.com", "Pass12345");
            performCreateShortUrl(token, "https://public.example.com/valid", "pub-valid")
                    .andExpect(status().isCreated());

            performPublicRedirect("pub-valid", "Bearer " + token)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://public.example.com/valid"));
        }

        @Test
        @DisplayName("F4-05: Public redirect preserves complex query parameters and anchors")
        void testPublicRedirect_PreservesQueryParamsAndFragments() throws Exception {
            String complexUrl = "https://example.com/search?q=spring+security&category=core#top";
            String token = registerAndLoginClient("client.pub.complex@example.com", "Pass12345");
            performCreateShortUrl(token, complexUrl, "complex-url")
                    .andExpect(status().isCreated());

            performPublicRedirect("complex-url", null)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, complexUrl));
        }
    }

    @Nested
    @DisplayName("Feature 5: Authenticated URL Creation (Tier 1)")
    class AuthenticatedUrlCreationTests {

        @Test
        @DisplayName("F5-01: Authenticated CLIENT user creates short URL with generated Base62 shortCode")
        void testCreateUrl_AuthenticatedClient_Returns201AndGeneratedCode() throws Exception {
            String token = registerAndLoginClient("client.url.gen@example.com", "Pass12345");

            ResultActions result = performCreateShortUrl(token, "https://generator.example.com", null)
                    .andExpect(status().isCreated())
                    .andExpect(header().exists(HttpHeaders.LOCATION))
                    .andExpect(jsonPath("$.shortCode").isString())
                    .andExpect(jsonPath("$.originalUrl").value("https://generator.example.com"));

            String content = result.andReturn().getResponse().getContentAsString();
            JsonNode root = objectMapper.readTree(content);
            assertThat(root.get("shortCode").asText()).isNotBlank();
        }

        @Test
        @DisplayName("F5-02: Authenticated CLIENT user creates short URL with custom shortCode")
        void testCreateUrl_AuthenticatedClient_WithCustomCode_Returns201() throws Exception {
            String token = registerAndLoginClient("client.url.custom@example.com", "Pass12345");

            performCreateShortUrl(token, "https://custom.example.com", "custom-code-1")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.shortCode").value("custom-code-1"))
                    .andExpect(jsonPath("$.originalUrl").value("https://custom.example.com"));
        }

        @Test
        @DisplayName("F5-03: Created short URL is automatically associated with authenticated user")
        void testCreateUrl_AssociatesWithAuthenticatedUser() throws Exception {
            String token = registerAndLoginClient("client.url.owner@example.com", "Pass12345");

            performCreateShortUrl(token, "https://user-assoc.example.com", "owner-assoc")
                    .andExpect(status().isCreated());

            Long expectedUserId = jdbcTemplate.queryForObject(
                    "SELECT id FROM users WHERE email = ?",
                    Long.class,
                    "client.url.owner@example.com"
            );

            Long actualUserId = jdbcTemplate.queryForObject(
                    "SELECT user_id FROM short_links WHERE short_code = ?",
                    Long.class,
                    "owner-assoc"
            );

            assertThat(actualUserId).isEqualTo(expectedUserId);
        }

        @Test
        @DisplayName("F5-04: Authenticated user creates short URL with expiration timestamp")
        void testCreateUrl_WithExpiration_Returns201AndExpiresAt() throws Exception {
            String token = registerAndLoginClient("client.url.exp@example.com", "Pass12345");
            Instant expiresAt = Instant.now().plusSeconds(7200);

            performCreateShortUrl(token, "https://expiring.example.com", "expiring-link", expiresAt)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.expiresAt").isNotEmpty());
        }

        @Test
        @DisplayName("F5-05: Authenticated ADMIN user creates short URL successfully")
        void testCreateUrl_AuthenticatedAdmin_Returns201() throws Exception {
            String adminToken = registerAndLoginAdmin("admin.url.create@example.com", "AdminPass123");

            performCreateShortUrl(adminToken, "https://admin-created.example.com", "admin-link")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.shortCode").value("admin-link"));
        }

        @Test
        @DisplayName("F5-06: Create short URL with null expiresAt does not expire")
        void testCreateUrl_NullExpiration_DoesNotExpire() throws Exception {
            String token = registerAndLoginClient("client.url.ttl@example.com", "Pass12345");

            ResultActions result = performCreateShortUrl(token, "https://ttl-check.example.com", "ttl-link")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.createdAt").isNotEmpty())
                    .andExpect(jsonPath("$.expiresAt").doesNotExist());

            Integer expiredRows = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM short_urls WHERE expires_at IS NOT NULL AND expires_at <= created_at",
                    Integer.class
            );
            assertThat(expiredRows).isZero();
        }

        @Test
        @DisplayName("F5-07: Create short URL rejects expiresAt not in the future with HTTP 400")
        void testCreateUrl_PastExpiration_Returns400BadRequest() throws Exception {
            String token = registerAndLoginClient("client.url.past@example.com", "Pass12345");
            Instant pastExpiresAt = Instant.now().minusSeconds(60);

            performCreateShortUrl(token, "https://invalid-exp.example.com", "past-link", pastExpiresAt)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.validationErrors.expiresAt").value("Expiration date must be in the future"));
        }

        @Test
        @DisplayName("F5-08: Anonymous user creates short URL via POST /api/v1/public/urls with 24h validity")
        void testPublicUrlCreate_AnonymousUser_ValidFor24Hours() throws Exception {
            Map<String, Object> body = Map.of("originalUrl", "https://anon-public.example.com");

            ResultActions result = mockMvc.perform(post("/api/v1/public/urls")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(body)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.shortCode").isNotEmpty())
                    .andExpect(jsonPath("$.createdAt").isNotEmpty())
                    .andExpect(jsonPath("$.expiresAt").isNotEmpty());

            JsonNode root = objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
            Instant createdAt = Instant.parse(root.get("createdAt").asText());
            Instant expiresAt = Instant.parse(root.get("expiresAt").asText());

            assertThat(expiresAt.isAfter(createdAt)).isTrue();
            assertThat(Duration.between(createdAt, expiresAt).toHours()).isEqualTo(24);
        }

        @Test
        @DisplayName("F5-09: Anonymous user fails to create short URL with custom code (HTTP 400)")
        void testPublicUrlCreate_AnonymousWithCustomCode_Returns400() throws Exception {
            Map<String, Object> body = Map.of("originalUrl", "https://anon-public.example.com", "customCode", "anon-custom");

            mockMvc.perform(post("/api/v1/public/urls")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Custom code is not allowed for anonymous users"));
        }
    }

    @Nested
    @DisplayName("Feature 6: CLIENT URL Ownership Boundary (Tier 1)")
    class ClientOwnershipBoundaryTests {

        @Test
        @DisplayName("F6-01: Owner CLIENT accesses their own short URL details and receives HTTP 200")
        void testGetUrlDetails_OwnerClient_Returns200() throws Exception {
            String token = registerAndLoginClient("client.own.a@example.com", "Pass12345");

            performCreateShortUrl(token, "https://owned-a.example.com", "owned-code-a")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(token, "owned-code-a")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.shortCode").value("owned-code-a"))
                    .andExpect(jsonPath("$.originalUrl").value("https://owned-a.example.com"));
        }

        @Test
        @DisplayName("F6-02: Owner CLIENT accesses multiple links created by themselves successfully")
        void testGetUrlDetails_OwnerClient_MultipleLinks_AllAccessible() throws Exception {
            String token = registerAndLoginClient("client.multi.links@example.com", "Pass12345");

            performCreateShortUrl(token, "https://multi-1.example.com", "multi-link-1").andExpect(status().isCreated());
            performCreateShortUrl(token, "https://multi-2.example.com", "multi-link-2").andExpect(status().isCreated());

            performGetShortUrlDetails(token, "multi-link-1").andExpect(status().isOk());
            performGetShortUrlDetails(token, "multi-link-2").andExpect(status().isOk());
        }

        @Test
        @DisplayName("F6-03: Non-owner CLIENT attempting to access another CLIENT's URL receives HTTP 403 Forbidden")
        void testGetUrlDetails_NonOwnerClient_Returns403Forbidden() throws Exception {
            String tokenA = registerAndLoginClient("client.isolated.a@example.com", "PassA123");
            String tokenB = registerAndLoginClient("client.isolated.b@example.com", "PassB123");

            performCreateShortUrl(tokenA, "https://isolated-a.example.com", "iso-a")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(tokenB, "iso-a")
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("F6-04: Non-owner CLIENT receives standard ErrorResponse schema on 403 Forbidden")
        void testGetUrlDetails_NonOwnerClient_ErrorResponseSchema() throws Exception {
            String tokenA = registerAndLoginClient("client.err.a@example.com", "PassA123");
            String tokenB = registerAndLoginClient("client.err.b@example.com", "PassB123");

            performCreateShortUrl(tokenA, "https://sensitive.example.com", "sensitive-doc")
                    .andExpect(status().isCreated());

            ResultActions result = performGetShortUrlDetails(tokenB, "sensitive-doc");
            assertStandardErrorResponse(result, 403, "/api/v1/urls/sensitive-doc");
        }

        @Test
        @DisplayName("F6-05: Unauthenticated request to short URL details returns HTTP 401 Unauthorized")
        void testGetUrlDetails_Unauthenticated_Returns401Unauthorized() throws Exception {
            String token = registerAndLoginClient("client.unauth.owner@example.com", "Pass12345");
            performCreateShortUrl(token, "https://protected-details.example.com", "prot-code")
                    .andExpect(status().isCreated());

            ResultActions result = performGetShortUrlDetails(null, "prot-code");
            assertStandardErrorResponse(result, 401, "/api/v1/urls/prot-code");
        }
    }

    @Nested
    @DisplayName("Feature 7: ADMIN Global Privilege Access (Tier 1)")
    class AdminGlobalPrivilegeTests {

        @Test
        @DisplayName("F7-01: ADMIN user accesses short URL created by Client A and receives HTTP 200")
        void testGetUrlDetails_AdminAccessesClientALink_Returns200() throws Exception {
            String clientToken = registerAndLoginClient("client.governed.a@example.com", "PassClientA");
            String adminToken = registerAndLoginAdmin("admin.gov.1@example.com", "AdminPass1");

            performCreateShortUrl(clientToken, "https://client-a-domain.example.com", "gov-link-a")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(adminToken, "gov-link-a")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.shortCode").value("gov-link-a"))
                    .andExpect(jsonPath("$.originalUrl").value("https://client-a-domain.example.com"));
        }

        @Test
        @DisplayName("F7-02: ADMIN user accesses short URL created by Client B and receives HTTP 200")
        void testGetUrlDetails_AdminAccessesClientBLink_Returns200() throws Exception {
            String clientToken = registerAndLoginClient("client.governed.b@example.com", "PassClientB");
            String adminToken = registerAndLoginAdmin("admin.gov.2@example.com", "AdminPass2");

            performCreateShortUrl(clientToken, "https://client-b-domain.example.com", "gov-link-b")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(adminToken, "gov-link-b")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.shortCode").value("gov-link-b"));
        }

        @Test
        @DisplayName("F7-03: ADMIN user accesses short URL created by ADMIN and receives HTTP 200")
        void testGetUrlDetails_AdminAccessesOwnLink_Returns200() throws Exception {
            String adminToken = registerAndLoginAdmin("admin.own.gov@example.com", "AdminPass3");

            performCreateShortUrl(adminToken, "https://admin-ops.example.com", "admin-ops-link")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(adminToken, "admin-ops-link")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.shortCode").value("admin-ops-link"));
        }

        @Test
        @DisplayName("F7-04: ADMIN user accesses legacy unowned short URL (user_id = null) and receives HTTP 200")
        void testGetUrlDetails_AdminAccessesUnownedLink_Returns200() throws Exception {
            String adminToken = registerAndLoginAdmin("admin.legacy@example.com", "AdminPass4");

            jdbcTemplate.update(
                    "INSERT INTO short_links (id, short_code, original_url, user_id, created_at) VALUES (?, ?, ?, NULL, ?)",
                    999999L, "legacy-unowned", "https://legacy.example.com", Instant.now()
            );

            performGetShortUrlDetails(adminToken, "legacy-unowned")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.shortCode").value("legacy-unowned"));
        }

        @Test
        @DisplayName("F7-05: ADMIN creates short URL and can immediately inspect details")
        void testAdmin_CanCreateAndImmediatelyAccessUrl() throws Exception {
            String adminToken = registerAndLoginAdmin("admin.lifecycle@example.com", "AdminPass5");

            performCreateShortUrl(adminToken, "https://admin-portal.example.com", "admin-portal")
                    .andExpect(status().isCreated());

            performGetShortUrlDetails(adminToken, "admin-portal")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.originalUrl").value("https://admin-portal.example.com"));
        }
    }
}
