package io.github.adiyaTakhell.integration;

import io.github.adiyaTakhell.url.Base62;
import io.github.adiyaTakhell.url.ShortUrl;
import io.github.adiyaTakhell.url.ShortUrlRepository;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import io.github.adiyaTakhell.user.UserSummaryProjection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@Transactional
@DisplayName("PostgreSQL Integration Tests with Testcontainers and @ServiceConnection")
class PostgreSqlTestcontainersTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:18-alpine")
            .withDatabaseName("testdb")
            .withUsername("testuser")
            .withPassword("testpass");

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ShortUrlRepository shortUrlRepository;

    @Test
    @DisplayName("Container starts up and establishes connection to PostgreSQL")
    void containerIsRunning() {
        assertThat(postgres.isRunning()).isTrue();
        assertThat(postgres.getDatabaseName()).isEqualTo("testdb");
    }

    @Nested
    @DisplayName("User Management Tests on Real PostgreSQL")
    class UserTests {

        @Test
        @DisplayName("Main Scenario: Should persist user with CLIENT role, generate sequence ID, and set createdAt")
        void saveUser_HappyPath() {
            User user = new User("tc-client@example.com", "$2a$10$hashedClientPassword", Role.CLIENT);
            User saved = userRepository.saveAndFlush(user);

            assertThat(saved.getId()).isNotNull().isPositive();
            assertThat(saved.getEmail()).isEqualTo("tc-client@example.com");
            assertThat(saved.getRole()).isEqualTo(Role.CLIENT);
            assertThat(saved.getCreatedAt()).isNotNull().isBeforeOrEqualTo(Instant.now());

            Optional<User> retrieved = userRepository.findByEmail("tc-client@example.com");
            assertThat(retrieved).isPresent();
            assertThat(retrieved.get().getId()).isEqualTo(saved.getId());
        }

        @Test
        @DisplayName("Other Path: Should find user by email case-insensitively and filter by role")
        void findByEmailIgnoreCaseAndRole_Success() {
            userRepository.saveAndFlush(new User("tc-admin@example.com", "$2a$10$hashedAdminPassword", Role.ADMIN));
            userRepository.saveAndFlush(new User("tc-client2@example.com", "$2a$10$hashedClient2Password", Role.CLIENT));

            Optional<User> foundUpper = userRepository.findByEmailIgnoreCase("TC-ADMIN@EXAMPLE.COM");
            assertThat(foundUpper).isPresent();
            assertThat(foundUpper.get().getRole()).isEqualTo(Role.ADMIN);

            List<User> adminUsers = userRepository.findByRole(Role.ADMIN);
            assertThat(adminUsers)
                    .extracting(User::getEmail)
                    .contains("tc-admin@example.com");

            long adminCount = userRepository.countByRole(Role.ADMIN);
            assertThat(adminCount).isGreaterThanOrEqualTo(1L);
        }

        @Test
        @DisplayName("Exception Scenario: Should reject duplicate email with DataIntegrityViolationException")
        void saveUser_DuplicateEmail_ThrowsException() {
            userRepository.saveAndFlush(new User("duplicate@example.com", "$2a$10$firstPassword", Role.CLIENT));

            User duplicate = new User("duplicate@example.com", "$2a$10$secondPassword", Role.CLIENT);

            assertThatThrownBy(() -> userRepository.saveAndFlush(duplicate))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Nested
    @DisplayName("Short URL & Sequence Allocation Tests on Real PostgreSQL")
    class ShortUrlTests {

        @Test
        @DisplayName("Main Scenario: Should allocate ID from PostgreSQL sequence and link to user")
        void allocateSequenceAndPersistShortUrl_HappyPath() {
            User owner = userRepository.saveAndFlush(new User("url-owner@example.com", "$2a$10$ownerPassword", Role.CLIENT));

            Long nextSeq = shortUrlRepository.getNextSequenceValue();
            assertThat(nextSeq).isNotNull().isPositive();

            String shortCode = Base62.encode(nextSeq);
            Instant expiresAt = Instant.now().plus(7, ChronoUnit.DAYS);
            ShortUrl shortUrl = new ShortUrl(nextSeq, shortCode, "https://github.com/spring-projects", owner, expiresAt);

            ShortUrl saved = shortUrlRepository.saveAndFlush(shortUrl);

            assertThat(saved.getId()).isEqualTo(nextSeq);
            assertThat(saved.getShortCode()).isEqualTo(shortCode);
            assertThat(saved.getOriginalUrl()).isEqualTo("https://github.com/spring-projects");
            assertThat(saved.getUser().getId()).isEqualTo(owner.getId());
            assertThat(saved.getClickCount()).isZero();
            assertThat(saved.getExpiresAt()).isNotNull();

            Optional<ShortUrl> found = shortUrlRepository.findByShortCode(shortCode);
            assertThat(found).isPresent();
            assertThat(found.get().getShortCode()).isEqualTo(shortCode);
        }

        @Test
        @DisplayName("Other Path: Should atomically increment click count in PostgreSQL")
        void incrementClickCount_Success() {
            Long nextSeq = shortUrlRepository.getNextSequenceValue();
            String shortCode = Base62.encode(nextSeq);
            ShortUrl shortUrl = new ShortUrl(nextSeq, shortCode, "https://spring.io", null);
            shortUrlRepository.saveAndFlush(shortUrl);

            int updatedRows = shortUrlRepository.incrementClickCount(shortCode);
            assertThat(updatedRows).isEqualTo(1);

            ShortUrl updated = shortUrlRepository.findByShortCode(shortCode).orElseThrow();
            assertThat(updated.getClickCount()).isEqualTo(1L);
        }

        @Test
        @DisplayName("Other Path: Native query projection returns user summary aggregates correctly")
        void searchAdminUserSummaries_NativeQueryProjection() {
            User user = userRepository.saveAndFlush(new User("analytics@example.com", "$2a$10$hash", Role.CLIENT));

            Long seq = shortUrlRepository.getNextSequenceValue();
            String code = Base62.encode(seq);
            ShortUrl url = new ShortUrl(seq, code, "https://example.com/item", user);
            shortUrlRepository.saveAndFlush(url);
            shortUrlRepository.incrementClickCount(code);

            List<UserSummaryProjection> summaries = userRepository.searchAdminUserSummaries(
                    "%analytics%",
                    PageRequest.of(0, 10)
            );

            assertThat(summaries).isNotEmpty();
            UserSummaryProjection summary = summaries.getFirst();
            assertThat(summary.getEmail()).isEqualTo("analytics@example.com");
            assertThat(summary.getRole()).isEqualTo(Role.CLIENT);
            assertThat(summary.getCreatedAt()).isNotNull();
            assertThat(summary.getTotalLinks()).isEqualTo(1L);
            assertThat(summary.getTotalClicks()).isEqualTo(1L);
        }

        @Test
        @DisplayName("Exception Scenario: Should reject duplicate short code with DataIntegrityViolationException")
        void duplicateShortCode_ThrowsException() {
            Long seq1 = shortUrlRepository.getNextSequenceValue();
            ShortUrl url1 = new ShortUrl(seq1, "conflict-code", "https://example.com/one", null);
            shortUrlRepository.saveAndFlush(url1);

            Long seq2 = shortUrlRepository.getNextSequenceValue();
            ShortUrl url2 = new ShortUrl(seq2, "conflict-code", "https://example.com/two", null);

            assertThatThrownBy(() -> shortUrlRepository.saveAndFlush(url2))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }
}
