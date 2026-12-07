package io.github.adiyaTakhell.auth;

import io.github.adiyaTakhell.auth.dto.AuthResponse;
import io.github.adiyaTakhell.auth.dto.CurrentUserResponse;
import io.github.adiyaTakhell.auth.dto.LoginRequest;
import io.github.adiyaTakhell.auth.dto.RegisterRequest;
import io.github.adiyaTakhell.security.AuthenticatedUserUtils;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final UserRepository userRepository;

    @Autowired
    public AuthController(AuthService authService, @Autowired(required = false) UserRepository userRepository) {
        this.authService = authService;
        this.userRepository = userRepository;
    }

    public AuthController(AuthService authService) {
        this(authService, null);
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        AuthResponse response = authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthResponse response = authService.login(request);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<CurrentUserResponse> me(Authentication authentication) {
        User currentUser = AuthenticatedUserUtils.requireCurrentUser(authentication, userRepository);
        return ResponseEntity.ok(new CurrentUserResponse(currentUser.getEmail(), currentUser.getRole().name()));
    }
}
