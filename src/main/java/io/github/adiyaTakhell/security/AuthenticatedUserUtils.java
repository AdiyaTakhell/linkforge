package io.github.adiyaTakhell.security;

import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Shared utility for resolving the authenticated domain {@link User} from Spring Security's {@link Authentication}.
 */
public final class AuthenticatedUserUtils {

    private AuthenticatedUserUtils() {
    }

    /**
     * Resolves the current authenticated user, or returns {@code null} for unauthenticated/anonymous callers.
     */
    public static User resolveCurrentUser(Authentication authentication, UserRepository userRepository) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        Object principal = authentication.getPrincipal();
        if ("anonymousUser".equals(principal)) {
            return null;
        }
        if (principal instanceof UserPrincipal up) {
            return up.toUser();
        }
        if (userRepository != null) {
            String identifier = principal instanceof UserDetails ud ? ud.getUsername() : authentication.getName();
            if (identifier != null && !identifier.isBlank() && !"anonymousUser".equalsIgnoreCase(identifier)) {
                return userRepository.findByEmailIgnoreCase(identifier.trim()).orElse(null);
            }
        }
        return null;
    }

    /**
     * Resolves the current authenticated user or throws {@link AccessDeniedException} if unavailable.
     */
    public static User requireCurrentUser(Authentication authentication, UserRepository userRepository) {
        User currentUser = resolveCurrentUser(authentication, userRepository);
        if (currentUser == null) {
            throw new AccessDeniedException("Access is denied");
        }
        return currentUser;
    }
}
