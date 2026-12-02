package io.github.adiyaTakhell.user;

import io.github.adiyaTakhell.url.Base62;
import io.github.adiyaTakhell.url.ShortUrl;
import io.github.adiyaTakhell.url.ShortUrlRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class UserStressTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ShortUrlRepository shortUrlRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    @DisplayName("Stress: Bidirectional role transition with flush and clear")
    void testBidirectionalRoleTransitionWithPersistenceFlush() {
        User user = new User("transition@example.com", "hashClient", Role.CLIENT);
        user = userRepository.saveAndFlush(user);
        Long userId = user.getId();

        entityManager.clear();

        User loaded = userRepository.findById(userId).orElseThrow();
        assertThat(loaded.getRole()).isEqualTo(Role.CLIENT);

        loaded.setRole(Role.ADMIN);
        userRepository.saveAndFlush(loaded);

        entityManager.clear();

        User adminLoaded = userRepository.findById(userId).orElseThrow();
        assertThat(adminLoaded.getRole()).isEqualTo(Role.ADMIN);
        assertThat(userRepository.findByRole(Role.ADMIN)).extracting(User::getId).contains(userId);

        adminLoaded.setRole(Role.CLIENT);
        userRepository.saveAndFlush(adminLoaded);

        entityManager.clear();

        User clientAgain = userRepository.findById(userId).orElseThrow();
        assertThat(clientAgain.getRole()).isEqualTo(Role.CLIENT);
        assertThat(userRepository.findByRole(Role.CLIENT)).extracting(User::getId).contains(userId);
    }

    @Test
    @DisplayName("Stress: Mass role distribution and accurate counts across transitions")
    void testMassRoleDistributionAndCounts() {
        long initialClients = userRepository.countByRole(Role.CLIENT);
        long initialAdmins = userRepository.countByRole(Role.ADMIN);

        User c1 = userRepository.save(new User("c1_mass@example.com", "h1", Role.CLIENT));
        User c2 = userRepository.save(new User("c2_mass@example.com", "h2", Role.CLIENT));
        User c3 = userRepository.save(new User("c3_mass@example.com", "h3", Role.CLIENT));
        User a1 = userRepository.save(new User("a1_mass@example.com", "h4", Role.ADMIN));

        userRepository.flush();

        assertThat(userRepository.countByRole(Role.CLIENT)).isEqualTo(initialClients + 3);
        assertThat(userRepository.countByRole(Role.ADMIN)).isEqualTo(initialAdmins + 1);

        c1.setRole(Role.ADMIN);
        userRepository.saveAndFlush(c1);

        assertThat(userRepository.countByRole(Role.CLIENT)).isEqualTo(initialClients + 2);
        assertThat(userRepository.countByRole(Role.ADMIN)).isEqualTo(initialAdmins + 2);

        a1.setRole(Role.CLIENT);
        userRepository.saveAndFlush(a1);

        assertThat(userRepository.countByRole(Role.CLIENT)).isEqualTo(initialClients + 3);
        assertThat(userRepository.countByRole(Role.ADMIN)).isEqualTo(initialAdmins + 1);
    }

    @Test
    @DisplayName("Stress: Empty role query results return empty collections, not null")
    void testEmptyRoleQueries() {
        List<User> admins = userRepository.findByRole(Role.ADMIN);
        assertThat(admins).isNotNull();

        List<User> clients = userRepository.findByRole(Role.CLIENT);
        assertThat(clients).isNotNull();
    }

    @Test
    @DisplayName("Stress: User role integrity with ShortUrl relationships")
    void testUserRoleIntegrityWithShortUrlRelationship() {
        User admin = userRepository.saveAndFlush(new User("admin_owner@example.com", "hash", Role.ADMIN));
        Long seqVal = shortUrlRepository.getNextSequenceValue();
        String code = Base62.encode(seqVal);

        ShortUrl adminUrl = new ShortUrl(seqVal, code, "https://example.com/admin-link", admin);
        shortUrlRepository.saveAndFlush(adminUrl);

        entityManager.clear();

        ShortUrl loadedUrl = shortUrlRepository.findByShortCode(code).orElseThrow();
        assertThat(loadedUrl.getUser()).isNotNull();
        assertThat(loadedUrl.getUser().getRole()).isEqualTo(Role.ADMIN);
        assertThat(loadedUrl.getUser().getEmail()).isEqualTo("admin_owner@example.com");
    }

    @Test
    @DisplayName("Stress: Invariant rejection of null role")
    void testNullRoleInvariants() {
        User user = new User("valid@example.com", "validHash");
        assertThatThrownBy(() -> user.setRole(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("role must not be null");

        assertThatThrownBy(() -> new User("valid2@example.com", "validHash", null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("role must not be null");
    }
}
