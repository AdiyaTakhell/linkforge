package io.github.adiyaTakhell.common;

import io.github.adiyaTakhell.security.AuthenticatedUserUtils;
import io.github.adiyaTakhell.security.UserPrincipal;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ControllerUtilsTest {

    @Test
    @DisplayName("AuthenticatedUserUtils resolves UserPrincipal, falls back to repository, and rejects anonymous")
    void authenticatedUserUtils_ResolvesAndRequiresUser() {
        UserPrincipal principal = new UserPrincipal(7L, "user@example.com", Role.CLIENT);
        var auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());

        User resolved = AuthenticatedUserUtils.resolveCurrentUser(auth, null);
        assertThat(resolved).isNotNull();
        assertThat(resolved.getId()).isEqualTo(7L);
        assertThat(resolved.getEmail()).isEqualTo("user@example.com");

        UserRepository repo = mock(UserRepository.class);
        User dbUser = new User("db@example.com", "hash", Role.ADMIN);
        when(repo.findByEmailIgnoreCase("db@example.com")).thenReturn(Optional.of(dbUser));
        var nameAuth = new UsernamePasswordAuthenticationToken("db@example.com", null, List.of());
        assertThat(AuthenticatedUserUtils.requireCurrentUser(nameAuth, repo)).isSameAs(dbUser);

        var anonAuth = new AnonymousAuthenticationToken(
                "key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        assertThat(AuthenticatedUserUtils.resolveCurrentUser(anonAuth, repo)).isNull();
        assertThatThrownBy(() -> AuthenticatedUserUtils.requireCurrentUser(anonAuth, repo))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("PaginationUtils clamps size and restricts sort fields to allowlist")
    void paginationUtils_ClampsSizeAndFiltersSort() {
        Set<String> allowed = Set.of("createdAt", "clickCount");

        Pageable oversizedDisallowed = PageRequest.of(0, 500, Sort.by(Sort.Direction.ASC, "passwordHash"));
        Pageable sanitized = PaginationUtils.sanitizePageable(oversizedDisallowed, allowed, "createdAt");

        assertThat(sanitized.getPageSize()).isEqualTo(100);
        assertThat(sanitized.getSort().getOrderFor("createdAt")).isNotNull();
        assertThat(sanitized.getSort().getOrderFor("createdAt").getDirection()).isEqualTo(Sort.Direction.DESC);
        assertThat(sanitized.getSort().getOrderFor("id")).isNotNull();
        assertThat(sanitized.getSort().getOrderFor("id").getDirection()).isEqualTo(Sort.Direction.DESC);

        Pageable valid = PageRequest.of(2, 25, Sort.by(Sort.Direction.ASC, "clickCount"));
        Pageable sanitizedValid = PaginationUtils.sanitizePageable(valid, allowed, "createdAt");
        assertThat(sanitizedValid.getPageNumber()).isEqualTo(2);
        assertThat(sanitizedValid.getPageSize()).isEqualTo(25);
        assertThat(sanitizedValid.getSort().getOrderFor("clickCount").getDirection()).isEqualTo(Sort.Direction.ASC);
        assertThat(sanitizedValid.getSort().getOrderFor("id").getDirection()).isEqualTo(Sort.Direction.DESC);

        Set<String> allowedWithId = Set.of("id", "createdAt");
        Pageable idSort = PageRequest.of(0, 10, Sort.by(Sort.Direction.ASC, "id"));
        Pageable sanitizedId = PaginationUtils.sanitizePageable(idSort, allowedWithId, "createdAt");
        assertThat(sanitizedId.getSort().stream().toList()).hasSize(1);
        assertThat(sanitizedId.getSort().getOrderFor("id").getDirection()).isEqualTo(Sort.Direction.ASC);
    }
}
