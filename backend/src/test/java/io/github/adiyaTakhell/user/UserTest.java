package io.github.adiyaTakhell.user;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

class UserTest {

    @Test
    @DisplayName("Default constructor overload should assign Role.CLIENT")
    void twoArgConstructor_DefaultsToClientRole() {
        User user = new User("test@example.com", "secretHash");
        assertThat(user.getRole()).isEqualTo(Role.CLIENT);
    }

    @Test
    @DisplayName("Three-arg constructor should set provided Role")
    void threeArgConstructor_SetsRole() {
        User admin = new User("admin@example.com", "secretHash", Role.ADMIN);
        assertThat(admin.getRole()).isEqualTo(Role.ADMIN);

        User client = new User("client@example.com", "secretHash", Role.CLIENT);
        assertThat(client.getRole()).isEqualTo(Role.CLIENT);
    }

    @Test
    @DisplayName("Constructor and setter should reject null role")
    void nullRole_ThrowsNullPointerException() {
        assertThatNullPointerException()
                .isThrownBy(() -> new User("test@example.com", "secretHash", null))
                .withMessageContaining("role must not be null");

        User user = new User("test@example.com", "secretHash");
        assertThatNullPointerException()
                .isThrownBy(() -> user.setRole(null))
                .withMessageContaining("role must not be null");
    }

    @Test
    @DisplayName("toString should not expose password hash")
    void toString_ExcludesPasswordHash() {
        User user = new User("test@example.com", "sensitivePasswordHash123", Role.CLIENT);
        String stringRep = user.toString();

        assertThat(stringRep).contains("test@example.com");
        assertThat(stringRep).contains("CLIENT");
        assertThat(stringRep).doesNotContain("sensitivePasswordHash123");
    }
}
