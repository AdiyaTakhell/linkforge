package io.github.adiyaTakhell.user;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class UserRepositoryTest {

    @Autowired
    private UserRepository userRepository;

    @Test
    @DisplayName("Should persist user and find by email")
    void saveAndFindByEmail_Success() {
        User user = new User("dev@example.com", "$2a$12$hashedpasswordexample");
        User saved = userRepository.save(user);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getRole()).isEqualTo(Role.CLIENT);

        Optional<User> found = userRepository.findByEmail("dev@example.com");
        assertThat(found).isPresent();
        assertThat(found.get().getEmail()).isEqualTo("dev@example.com");
        assertThat(found.get().getPasswordHash()).isEqualTo("$2a$12$hashedpasswordexample");
        assertThat(found.get().getRole()).isEqualTo(Role.CLIENT);
    }

    @Test
    @DisplayName("Should save user with default CLIENT role via 2-arg constructor")
    void shouldSaveUserWithDefaultClientRole() {
        User user = new User("client-default@example.com", "secretpass123");
        User saved = userRepository.save(user);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getRole()).isEqualTo(Role.CLIENT);

        Optional<User> found = userRepository.findByEmail("client-default@example.com");
        assertThat(found).isPresent();
        assertThat(found.get().getRole()).isEqualTo(Role.CLIENT);
    }

    @Test
    @DisplayName("Should save user with explicit ADMIN role via 3-arg constructor")
    void shouldSaveUserWithAdminRole() {
        User admin = new User("admin@example.com", "adminpass456", Role.ADMIN);
        User saved = userRepository.save(admin);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getRole()).isEqualTo(Role.ADMIN);

        Optional<User> found = userRepository.findByEmail("admin@example.com");
        assertThat(found).isPresent();
        assertThat(found.get().getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    @DisplayName("Should find and count users by role")
    void shouldFindAndCountUsersByRole() {
        User client = userRepository.save(new User("c1@example.com", "pass", Role.CLIENT));
        User admin = userRepository.save(new User("a1@example.com", "pass", Role.ADMIN));

        List<User> clients = userRepository.findByRole(Role.CLIENT);
        assertThat(clients).extracting(User::getEmail)
                .contains(client.getEmail())
                .doesNotContain(admin.getEmail());

        List<User> admins = userRepository.findByRole(Role.ADMIN);
        assertThat(admins).extracting(User::getEmail)
                .contains(admin.getEmail())
                .doesNotContain(client.getEmail());

        assertThat(userRepository.countByRole(Role.CLIENT)).isGreaterThanOrEqualTo(1);
        assertThat(userRepository.countByRole(Role.ADMIN)).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("Should allow updating user role from CLIENT to ADMIN")
    void shouldAllowUpdatingUserRole() {
        User user = userRepository.save(new User("upgrade@example.com", "pass", Role.CLIENT));
        assertThat(user.getRole()).isEqualTo(Role.CLIENT);

        user.setRole(Role.ADMIN);
        userRepository.save(user);

        User updated = userRepository.findByEmail("upgrade@example.com").orElseThrow();
        assertThat(updated.getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    @DisplayName("Should check existence by email")
    void existsByEmail_Success() {
        User user = new User("alex@example.com", "secretpass");
        userRepository.save(user);

        assertThat(userRepository.existsByEmail("alex@example.com")).isTrue();
        assertThat(userRepository.existsByEmail("nobody@example.com")).isFalse();
    }
}
