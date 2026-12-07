package io.github.adiyaTakhell.security;

import tools.jackson.databind.JsonNode;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Milestone 2 Security Empirical Challenge & Stress Tests")
class Milestone2SecurityChallengeTest extends BaseSecurityE2ETest {

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private UserRepository userRepository;

    private static final String FOREIGN_SECRET = "8z2F413F4428472B4B6250645367566B5970404E635266556A586E3272357538";

    private String craftForeignSignedToken(String email, String role, long expirationMs) {
        SecretKey foreignKey = Keys.hmacShaKeyFor(FOREIGN_SECRET.getBytes(StandardCharsets.UTF_8));
        Date now = new Date();
        Date expiry = new Date(now.getTime() + expirationMs);
        return Jwts.builder()
                .subject(email)
                .claim("role", role)
                .claim("roles", List.of("ROLE_" + role))
                .issuedAt(now)
                .expiration(expiry)
                .signWith(foreignKey, Jwts.SIG.HS256)
                .compact();
    }

    private String craftValidKeyExpiredToken(String email, String role) {
        // Sign with the real application secret but with past expiration
        Date now = new Date();
        Date pastExp = new Date(now.getTime() - 60_000);
        Date pastIat = new Date(now.getTime() - 120_000);

        SecretKey appKey = Keys.hmacShaKeyFor(
                io.jsonwebtoken.io.Decoders.BASE64.decode("404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970")
        );

        return Jwts.builder()
                .subject(email)
                .claim("role", role)
                .claim("roles", List.of("ROLE_" + role))
                .issuedAt(pastIat)
                .expiration(pastExp)
                .signWith(appKey, Jwts.SIG.HS256)
                .compact();
    }

    @Nested
    @DisplayName("Challenge 1: Direct Token Provider Validation Edge Cases")
    class TokenProviderUnitEdgeCases {

        @Test
        @DisplayName("ValidateToken returns false on null, empty, and whitespace strings")
        void testValidateToken_BlankInputs() {
            assertThat(jwtTokenProvider.validateToken(null)).isFalse();
            assertThat(jwtTokenProvider.validateToken("")).isFalse();
            assertThat(jwtTokenProvider.validateToken("   ")).isFalse();
            assertThat(jwtTokenProvider.validateToken("\t\n")).isFalse();
        }

        @Test
        @DisplayName("ValidateToken returns false on malformed segment counts")
        void testValidateToken_MalformedSegments() {
            assertThat(jwtTokenProvider.validateToken("onlyoneheaderpart")).isFalse();
            assertThat(jwtTokenProvider.validateToken("header.payload")).isFalse();
            assertThat(jwtTokenProvider.validateToken("header.payload.signature.extrapart")).isFalse();
            assertThat(jwtTokenProvider.validateToken("header.payload.signature.fourth.fifth")).isFalse();
            assertThat(jwtTokenProvider.validateToken("...")).isFalse();
            assertThat(jwtTokenProvider.validateToken("a.b.c")).isFalse();
        }

        @Test
        @DisplayName("ValidateToken rejects alg:none unsecured tokens")
        void testValidateToken_AlgNone_Rejected() {
            String algNoneToken = craftAlgNoneToken("victim@example.com", "ADMIN");
            assertThat(jwtTokenProvider.validateToken(algNoneToken)).isFalse();
        }

        @Test
        @DisplayName("ValidateToken rejects token signed with foreign HMAC secret")
        void testValidateToken_ForeignSecret_Rejected() {
            String foreignToken = craftForeignSignedToken("victim@example.com", "ADMIN", 3600_000);
            assertThat(jwtTokenProvider.validateToken(foreignToken)).isFalse();
        }

        @Test
        @DisplayName("ValidateToken rejects genuinely signed token that has expired")
        void testValidateToken_ExpiredToken_Rejected() {
            String expiredToken = craftValidKeyExpiredToken("expired@example.com", "CLIENT");
            assertThat(jwtTokenProvider.validateToken(expiredToken)).isFalse();
        }

        @Test
        @DisplayName("ValidateToken rejects tampered signature or claims")
        void testValidateToken_TamperedClaimsAndSignature_Rejected() throws Exception {
            String validToken = registerAndLoginClient("token.tamper.base@example.com", "Pass12345");
            assertThat(jwtTokenProvider.validateToken(validToken)).isTrue();

            String tamperedSignature = craftTamperedSignatureToken(validToken);
            assertThat(jwtTokenProvider.validateToken(tamperedSignature)).isFalse();

            String tamperedPayload = craftTamperedPayloadToken(validToken, "ADMIN");
            assertThat(jwtTokenProvider.validateToken(tamperedPayload)).isFalse();

            String truncated = validToken.substring(0, validToken.length() - 8);
            assertThat(jwtTokenProvider.validateToken(truncated)).isFalse();
        }

        @Test
        @DisplayName("Token extraction accurately retrieves subject, role, and expiration")
        void testClaimsExtraction_AccurateValues() throws Exception {
            String email = "claims.extract@example.com";
            String token = registerAndLoginClient(email, "Pass12345");

            assertThat(jwtTokenProvider.getEmailFromToken(token)).isEqualTo(email);
            assertThat(jwtTokenProvider.getRoleFromToken(token)).isEqualTo("CLIENT");
            assertThat(jwtTokenProvider.getExpirationDateFromToken(token)).isAfter(new Date());
            assertThat(jwtTokenProvider.getUserIdFromToken(token)).isNotNull().isPositive();
        }
    }

    @Nested
    @DisplayName("Challenge 2: Bearer Authorization Header Parsing & Edge Cases")
    class BearerHeaderEdgeCases {

        @Test
        @DisplayName("Case-insensitivity of Bearer prefix allows 'bearer' and 'BEARER'")
        void testBearerPrefix_CaseVariants_Accepted() throws Exception {
            String email = "bearer.case@example.com";
            String token = registerAndLoginClient(email, "Pass12345");

            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/urls")
                            .header(HttpHeaders.AUTHORIZATION, "bearer " + token)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"originalUrl\": \"https://example.com/test1\"}"))
                    .andExpect(status().isCreated());

            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/urls")
                            .header(HttpHeaders.AUTHORIZATION, "BEARER " + token)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"originalUrl\": \"https://example.com/test2\"}"))
                    .andExpect(status().isCreated());

            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/urls")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer    " + token)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"originalUrl\": \"https://example.com/test3\"}"))
                    .andExpect(status().isCreated());
        }

        @Test
        @DisplayName("Token without Bearer prefix or with incorrect scheme returns 401")
        void testTokenScheme_IncorrectPrefix_Rejected() throws Exception {
            String email = "prefix.test@example.com";
            String token = registerAndLoginClient(email, "Pass12345");

            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/urls")
                            .header(HttpHeaders.AUTHORIZATION, token)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"originalUrl\": \"https://example.com/prefix\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/urls")
                            .header(HttpHeaders.AUTHORIZATION, "Token " + token)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"originalUrl\": \"https://example.com/tokenprefix\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/urls")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer ")
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"originalUrl\": \"https://example.com/emptybearer\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));
        }

        @Test
        @DisplayName("Genuinely signed token for ghost user (not in DB) returns 401")
        void testValidToken_GhostUserNotInDatabase_Returns401() throws Exception {
            // Sign token with legitimate app key for an email never registered in DB
            SecretKey appKey = Keys.hmacShaKeyFor(
                    io.jsonwebtoken.io.Decoders.BASE64.decode("404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970")
            );
            Date now = new Date();
            Date expiry = new Date(now.getTime() + 3600_000);
            String ghostToken = Jwts.builder()
                    .subject("ghost.user@example.com")
                    .claim("role", "CLIENT")
                    .claim("roles", List.of("ROLE_CLIENT"))
                    .issuedAt(now)
                    .expiration(expiry)
                    .signWith(appKey, Jwts.SIG.HS256)
                    .compact();

            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/urls")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + ghostToken)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"originalUrl\": \"https://example.com/ghost\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.title").value("Unauthorized"));
        }
    }

    @Nested
    @DisplayName("Challenge 3: Registration & Authentication Boundaries & Invariants")
    class RegistrationAndAuthBoundaries {

        @Test
        @DisplayName("Case-insensitive duplicate registration returns 409 Conflict across all casing variants")
        void testDuplicateRegistration_CasingVariants_Returns409() throws Exception {
            performRegister("case.dup@example.com", "Pass12345")
                    .andExpect(status().isCreated());

            performRegister("case.dup@example.com", "Pass12345")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409));

            performRegister("CASE.DUP@EXAMPLE.COM", "Pass12345")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409));

            performRegister("Case.Dup@Example.Com", "Pass12345")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409));

            performRegister("cAsE.dUp@eXaMpLe.CoM", "Pass12345")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409));
        }

        @Test
        @DisplayName("Registration with email having whitespace is rejected by bean validation with 400")
        void testRegistration_EmailWithWhitespace_Returns400() throws Exception {
            performRegister("  trimmed.user@example.com  ", "Pass12345")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.validationErrors.email").exists());
        }

        @Test
        @DisplayName("Registration and login support complex passwords with Unicode and symbols (<= 72 bytes)")
        void testComplexPasswordWithUnicodeAndSymbols() throws Exception {
            String complexPass = "P@$$w0rd!#%^&*()_+~}{|':?><-=\\`1234567890 \uD83D\uDE80";
            performRegister("unicode.pass@example.com", complexPass)
                    .andExpect(status().isCreated());

            performLogin("unicode.pass@example.com", complexPass)
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("Validation: Password > 72 bytes triggers Bean Validation -> HTTP 400 Bad Request")
        void testLongPassword_Over72Bytes_Returns400BadRequest() throws Exception {
            String passwordOver72Bytes = "A".repeat(73);
            ResultActions registerResult = performRegister("over72.reg@example.com", passwordOver72Bytes);
            int registerStatus = registerResult.andReturn().getResponse().getStatus();
            assertThat(registerStatus)
                    .as("Password > 72 bytes must be rejected with 400 Bad Request")
                    .isEqualTo(400);

            performRegister("over72.login.target@example.com", "ValidPass123")
                    .andExpect(status().isCreated());
            ResultActions loginResult = performLogin("over72.login.target@example.com", passwordOver72Bytes);
            int loginStatus = loginResult.andReturn().getResponse().getStatus();
            assertThat(loginStatus)
                    .as("Login with password > 72 bytes must be rejected with 400 Bad Request")
                    .isEqualTo(400);

            String multiByteOver72Bytes = "\uD83D\uDE80".repeat(19);
            performRegister("over72.utf8@example.com", multiByteOver72Bytes)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.validationErrors.password").exists());
            performLogin("over72.login.target@example.com", multiByteOver72Bytes)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.validationErrors.password").exists());
        }

        @Test
        @DisplayName("BCrypt password hashing uses independent salts for identical passwords")
        void testBcryptIndependentSalts() throws Exception {
            String sharedPassword = "IdenticalSecretPassword123!";
            performRegister("salt.user1@example.com", sharedPassword).andExpect(status().isCreated());
            performRegister("salt.user2@example.com", sharedPassword).andExpect(status().isCreated());

            String hash1 = jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE email = 'salt.user1@example.com'", String.class);
            String hash2 = jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE email = 'salt.user2@example.com'", String.class);

            assertThat(hash1).startsWith("$2");
            assertThat(hash2).startsWith("$2");
            assertThat(hash1).as("Identical passwords must produce distinct salt-protected hashes").isNotEqualTo(hash2);
        }
    }

    @Nested
    @DisplayName("Challenge 4: Public Redirection Immunity to Invalid/Expired Authorization")
    class PublicRedirectionImmunity {

        @Test
        @DisplayName("Public redirect succeeds (302) with completely expired genuinely signed token")
        void testPublicRedirect_WithExpiredToken_StillReturns302() throws Exception {
            String token = registerAndLoginClient("pub.exp.owner@example.com", "Pass12345");
            performCreateShortUrl(token, "https://target-expired-test.example.com", "pub-exp-test")
                    .andExpect(status().isCreated());

            String expiredToken = craftValidKeyExpiredToken("pub.exp.owner@example.com", "CLIENT");

            performPublicRedirect("pub-exp-test", "Bearer " + expiredToken)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://target-expired-test.example.com"));
        }

        @Test
        @DisplayName("Public redirect succeeds (302) with tampered signature and tampered claims")
        void testPublicRedirect_WithTamperedToken_StillReturns302() throws Exception {
            String token = registerAndLoginClient("pub.tamp.owner@example.com", "Pass12345");
            performCreateShortUrl(token, "https://target-tampered-test.example.com", "pub-tamp-test")
                    .andExpect(status().isCreated());

            String tamperedSig = craftTamperedSignatureToken(token);
            performPublicRedirect("pub-tamp-test", "Bearer " + tamperedSig)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://target-tampered-test.example.com"));

            String tamperedPayload = craftTamperedPayloadToken(token, "ADMIN");
            performPublicRedirect("pub-tamp-test", "Bearer " + tamperedPayload)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://target-tampered-test.example.com"));
        }

        @Test
        @DisplayName("Public redirect succeeds (302) with foreign secret token and alg:none token")
        void testPublicRedirect_WithForeignAndAlgNoneToken_StillReturns302() throws Exception {
            String token = registerAndLoginClient("pub.for.owner@example.com", "Pass12345");
            performCreateShortUrl(token, "https://target-foreign-test.example.com", "pub-for-test")
                    .andExpect(status().isCreated());

            String foreignToken = craftForeignSignedToken("pub.for.owner@example.com", "ADMIN", 3600_000);
            performPublicRedirect("pub-for-test", "Bearer " + foreignToken)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://target-foreign-test.example.com"));

            String algNoneToken = craftAlgNoneToken("pub.for.owner@example.com", "ADMIN");
            performPublicRedirect("pub-for-test", "Bearer " + algNoneToken)
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "https://target-foreign-test.example.com"));
        }

        @Test
        @DisplayName("Non-existent shortCode with expired token returns 404 Not Found, never 401")
        void testPublicRedirect_NonExistentCode_WithExpiredToken_Returns404() throws Exception {
            String expiredToken = craftValidKeyExpiredToken("pub.none@example.com", "CLIENT");
            performPublicRedirect("ghostcode123", "Bearer " + expiredToken)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.status").value(404));
        }

        @Test
        @DisplayName("Expired shortCode with expired token returns 410 Gone, never 401")
        void testPublicRedirect_ExpiredCode_WithExpiredToken_Returns410() throws Exception {
            Instant pastTime = Instant.now().minusSeconds(3600);
            jdbcTemplate.update(
                    "INSERT INTO short_links (id, short_code, original_url, expires_at, created_at) VALUES (?, ?, ?, ?, ?)",
                    999123L, "expired-chl", "https://expired.example.com", pastTime, Instant.now().minusSeconds(7200)
            );

            String expiredToken = craftValidKeyExpiredToken("pub.none@example.com", "CLIENT");
            performPublicRedirect("expired-chl", "Bearer " + expiredToken)
                    .andExpect(status().isGone())
                    .andExpect(jsonPath("$.status").value(410));
        }
    }

    @Nested
    @DisplayName("Challenge 5: Concurrent Duplicate Registration Stress")
    class ConcurrencyStressTests {

        @Test
        @DisplayName("Concurrent Duplicate Registration Race Condition produces HTTP 409 Conflict without HTTP 500")
        void testConcurrentRegistration_DataIntegrityViolationReturns409() throws Exception {
            int threadCount = 8;
            ExecutorService executor = Executors.newFixedThreadPool(threadCount);
            List<Callable<Integer>> tasks = new ArrayList<>();

            String email = "concurrent.stress@example.com";
            String password = "SecurePassword123!";

            for (int i = 0; i < threadCount; i++) {
                tasks.add(() -> {
                    try {
                        ResultActions result = performRegister(email, password);
                        return result.andReturn().getResponse().getStatus();
                    } catch (Exception e) {
                        return 500;
                    }
                });
            }

            List<Future<Integer>> futures = executor.invokeAll(tasks);
            executor.shutdown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }

            long createdCount = statuses.stream().filter(s -> s == 201).count();
            long error500Count = statuses.stream().filter(s -> s == 500).count();
            long conflictCount = statuses.stream().filter(s -> s == 409).count();

            System.out.println("Concurrent duplicate registration results: 201 Created=" + createdCount
                    + ", 409 Conflict=" + conflictCount + ", 500 Internal Error=" + error500Count);

            assertThat(createdCount).as("Exactly one thread succeeds in registering").isEqualTo(1);
            assertThat(conflictCount).as("Remaining threads receive HTTP 409 Conflict").isEqualTo(threadCount - 1);
            assertThat(error500Count).as("No threads receive HTTP 500 Internal Server Error").isEqualTo(0);
        }
    }
}
