package io.github.adiyaTakhell.auth;

import io.github.adiyaTakhell.auth.dto.AuthResponse;
import io.github.adiyaTakhell.auth.dto.LoginRequest;
import io.github.adiyaTakhell.auth.dto.RegisterRequest;
import io.github.adiyaTakhell.security.JwtTokenProvider;
import io.github.adiyaTakhell.security.UserPrincipal;
import io.github.adiyaTakhell.security.UserSecurityStateService;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Service
@Transactional(readOnly = true)
public class AuthService {

    private static final Logger logger = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtTokenProvider jwtTokenProvider;
    private final UserSecurityStateService userSecurityStateService;

    @Autowired
    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuthenticationManager authenticationManager,
            JwtTokenProvider jwtTokenProvider,
            @Autowired(required = false) UserSecurityStateService userSecurityStateService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.jwtTokenProvider = jwtTokenProvider;
        this.userSecurityStateService = userSecurityStateService;
    }

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuthenticationManager authenticationManager,
            JwtTokenProvider jwtTokenProvider
    ) {
        this(userRepository, passwordEncoder, authenticationManager, jwtTokenProvider, null);
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        logger.info("Registering user: {}", normalizedEmail);

        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            logger.warn("User registration conflict: email '{}' is already in use", normalizedEmail);
            throw new UserAlreadyExistsException("User with email '" + normalizedEmail + "' already exists");
        }

        String encodedPassword = passwordEncoder.encode(request.password());
        User user = new User(normalizedEmail, encodedPassword, Role.CLIENT);
        User savedUser = userRepository.save(user);

        if (userSecurityStateService != null) {
            userSecurityStateService.cacheUserRole(savedUser.getId(), savedUser.getRole());
        }

        logger.info("Successfully registered user id: {}, email: {}, role: {}",
                savedUser.getId(), savedUser.getEmail(), savedUser.getRole());

        String token = jwtTokenProvider.generateToken(savedUser);
        return new AuthResponse(token, "Bearer", savedUser.getEmail(), savedUser.getRole().name());
    }

    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        logger.debug("Attempting authentication for email: {}", normalizedEmail);

        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(normalizedEmail, request.password())
        );

        String token = jwtTokenProvider.generateToken(authentication);

        String email = normalizedEmail;
        String role = Role.CLIENT.name();
        Long userId = null;

        if (authentication.getPrincipal() instanceof UserPrincipal principal) {
            userId = principal.getId();
            email = principal.getUsername();
            role = principal.getRole() != null ? principal.getRole().name() : principal.getAuthorities().stream()
                    .findFirst()
                    .map(a -> a.getAuthority().replace("ROLE_", ""))
                    .orElse(Role.CLIENT.name());
        } else {
            User user = userRepository.findByEmailIgnoreCase(normalizedEmail)
                    .orElseThrow(() -> new BadCredentialsException("User not found"));
            userId = user.getId();
            email = user.getEmail();
            role = user.getRole().name();
        }

        if (userSecurityStateService != null && userId != null) {
            try {
                userSecurityStateService.cacheUserRole(userId, Role.valueOf(role));
            } catch (Exception ex) {
                logger.warn("Could not cache user security state in login: {}", ex.getMessage());
            }
        }

        logger.info("User authenticated: email: {}, role: {}", email, role);
        return new AuthResponse(token, "Bearer", email, role);
    }

    private static String normalizeEmail(String email) {
        return email != null ? email.trim().toLowerCase(Locale.ROOT) : "";
    }
}
