package io.github.adiyaTakhell.user;

import jakarta.persistence.EntityManager;
import org.hibernate.PropertyValueException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class UserChallengeTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    @DisplayName("Challenge: Reflection construction via protected no-arg constructor must default to CLIENT")
    void reflectionNoArgConstructor_DefaultsToClientRole() throws Exception {
        Constructor<User> constructor = User.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        User user = constructor.newInstance();

        assertThat(user.getRole())
                .as("Even when instantiated via reflection/Hibernate no-arg constructor, default role must be CLIENT")
                .isEqualTo(Role.CLIENT);
    }

    @Test
    @DisplayName("Challenge: Comprehensive null rejection across all constructor parameters and setters")
    void nullGuards_RejectNullStrictly() {
        assertThatNullPointerException()
                .isThrownBy(() -> new User(null, "hash"))
                .withMessageContaining("email");

        assertThatNullPointerException()
                .isThrownBy(() -> new User("email@test.com", null))
                .withMessageContaining("passwordHash");

        assertThatNullPointerException()
                .isThrownBy(() -> new User(null, "hash", Role.CLIENT))
                .withMessageContaining("email");

        assertThatNullPointerException()
                .isThrownBy(() -> new User("email@test.com", null, Role.CLIENT))
                .withMessageContaining("passwordHash");

        assertThatNullPointerException()
                .isThrownBy(() -> new User("email@test.com", "hash", null))
                .withMessageContaining("role");

        User user = new User("email@test.com", "hash", Role.CLIENT);
        assertThatNullPointerException()
                .isThrownBy(() -> user.setRole(null))
                .withMessageContaining("role");
    }

    @Test
    @DisplayName("Challenge: Role enum strictness and case sensitivity")
    void roleEnum_StrictValuesAndCaseSensitivity() {
        assertThat(Role.values())
                .as("Role enum must strictly define only ADMIN and CLIENT")
                .containsExactly(Role.ADMIN, Role.CLIENT);

        assertThat(Role.valueOf("ADMIN")).isEqualTo(Role.ADMIN);
        assertThat(Role.valueOf("CLIENT")).isEqualTo(Role.CLIENT);

        assertThatIllegalArgumentException().isThrownBy(() -> Role.valueOf("admin"));
        assertThatIllegalArgumentException().isThrownBy(() -> Role.valueOf("client"));
        assertThatIllegalArgumentException().isThrownBy(() -> Role.valueOf("SUPERADMIN"));
        assertThatIllegalArgumentException().isThrownBy(() -> Role.valueOf(""));
    }

    @Test
    @DisplayName("Challenge: Role does not violate entity equality by email contract")
    void userEqualsAndHashCode_RoleIndependent() {
        User user1 = new User("shared@example.com", "hash1", Role.CLIENT);
        User user2 = new User("SHARED@example.com", "hash2", Role.ADMIN);

        assertThat(user1)
                .as("Users with identical email (case-insensitive) must be equal regardless of role differences")
                .isEqualTo(user2);
        assertThat(user1.hashCode()).isEqualTo(user2.hashCode());
    }

    @Test
    @DisplayName("Challenge: Persistence cycle with clear() and reload verifies EnumType.STRING mapping")
    void persistenceCycle_PreservesRoleAcrossDatabaseSession() {
        User admin = userRepository.save(new User("admin-persist@example.com", "hashA", Role.ADMIN));
        User client = userRepository.save(new User("client-persist@example.com", "hashC", Role.CLIENT));

        entityManager.flush();
        entityManager.clear();

        User reloadedAdmin = userRepository.findById(admin.getId()).orElseThrow();
        User reloadedClient = userRepository.findById(client.getId()).orElseThrow();

        assertThat(reloadedAdmin.getRole()).isEqualTo(Role.ADMIN);
        assertThat(reloadedClient.getRole()).isEqualTo(Role.CLIENT);
    }

    @Test
    @DisplayName("Challenge: Role transition bidirectional (CLIENT -> ADMIN -> CLIENT)")
    void bidirectionalRoleTransition_PersistsCorrectly() {
        User user = userRepository.save(new User("transition@example.com", "pass", Role.CLIENT));
        entityManager.flush();
        entityManager.clear();

        User loaded = userRepository.findById(user.getId()).orElseThrow();
        loaded.setRole(Role.ADMIN);
        userRepository.save(loaded);
        entityManager.flush();
        entityManager.clear();

        User promoted = userRepository.findById(user.getId()).orElseThrow();
        assertThat(promoted.getRole()).isEqualTo(Role.ADMIN);

        promoted.setRole(Role.CLIENT);
        userRepository.save(promoted);
        entityManager.flush();
        entityManager.clear();

        User demoted = userRepository.findById(user.getId()).orElseThrow();
        assertThat(demoted.getRole()).isEqualTo(Role.CLIENT);
    }

    @Test
    @DisplayName("Challenge: Repository query edge cases - empty results and count consistency")
    void repositoryQuery_EdgeCases() {
        // Querying for a role that has no entities must return empty list, not null
        List<User> admins = userRepository.findByRole(Role.ADMIN);
        // Note: other tests might or might not have created admins, but it must be non-null List
        assertThat(admins).isNotNull();

        long adminCount = userRepository.countByRole(Role.ADMIN);
        assertThat(adminCount).isEqualTo(admins.size());

        List<User> clients = userRepository.findByRole(Role.CLIENT);
        long clientCount = userRepository.countByRole(Role.CLIENT);
        assertThat(clientCount).isEqualTo(clients.size());
    }

    @Test
    @DisplayName("Challenge: Database non-null constraint triggers if role is forced to null via reflection")
    void persistenceWithForcedNullRole_ThrowsIntegrityException() throws Exception {
        User user = new User("nullrole@example.com", "pass", Role.CLIENT);
        Field roleField = User.class.getDeclaredField("role");
        roleField.setAccessible(true);
        roleField.set(user, null);

        assertThatThrownBy(() -> {
            userRepository.save(user);
            entityManager.flush();
        }).satisfies(ex -> {
            assertThat(ex).isInstanceOfAny(
                    DataIntegrityViolationException.class,
                    PropertyValueException.class,
                    jakarta.persistence.PersistenceException.class
            );
        });
    }
}
