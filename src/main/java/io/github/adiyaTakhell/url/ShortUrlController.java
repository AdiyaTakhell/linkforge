package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.security.UserPrincipal;
import io.github.adiyaTakhell.url.dto.ClickCountResponse;
import io.github.adiyaTakhell.url.dto.CreateShortUrlRequest;
import io.github.adiyaTakhell.url.dto.ShortUrlResponse;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

@RestController
public class ShortUrlController {

    private final ShortUrlService shortUrlService;
    private final UserRepository userRepository;

    public ShortUrlController(ShortUrlService shortUrlService, UserRepository userRepository) {
        this.shortUrlService = shortUrlService;
        this.userRepository = userRepository;
    }

    @PostMapping("/api/v1/urls")
    public ResponseEntity<ShortUrlResponse> createShortUrl(
            @Valid @RequestBody CreateShortUrlRequest request,
            Authentication authentication) {
        User currentUser = resolveCurrentUser(authentication);
        ShortUrlResponse response = currentUser != null
                ? shortUrlService.createShortUrl(request, currentUser)
                : shortUrlService.createShortUrl(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{shortCode}").buildAndExpand(response.shortCode()).toUri();
        return ResponseEntity.created(location).body(response);
    }

    @PostMapping("/api/v1/public/urls")
    public ResponseEntity<ShortUrlResponse> createPublicShortUrl(
            @Valid @RequestBody CreateShortUrlRequest request) {
        ShortUrlResponse response = shortUrlService.createShortUrl(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{shortCode}").buildAndExpand(response.shortCode()).toUri();
        return ResponseEntity.created(location).body(response);
    }

    @GetMapping("/api/v1/urls/{shortCode}")
    public ResponseEntity<ShortUrlResponse> getShortUrlDetails(
            @PathVariable String shortCode,
            Authentication authentication) {
        User currentUser = resolveCurrentUser(authentication);
        ShortUrlResponse response = shortUrlService.getShortUrlDetails(shortCode, currentUser);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/api/v1/urls/{shortCode}/clicks")
    public ResponseEntity<ClickCountResponse> getClickCount(
            @PathVariable String shortCode,
            Authentication authentication) {
        User currentUser = resolveCurrentUser(authentication);
        long clicks = shortUrlService.getClickCount(shortCode, currentUser);
        return ResponseEntity.ok(new ClickCountResponse(shortCode, clicks));
    }

    @GetMapping("/api/v1/public/urls/{shortCode}/clicks")
    public ResponseEntity<ClickCountResponse> getPublicClickCount(@PathVariable String shortCode) {
        long clicks = shortUrlService.getClickCount(shortCode);
        return ResponseEntity.ok(new ClickCountResponse(shortCode, clicks));
    }

    @GetMapping("/{shortCode:[a-zA-Z0-9_-]{1,16}}")
    public ResponseEntity<Void> redirect(@PathVariable String shortCode) {
        String destinationUrl = shortUrlService.getOriginalUrl(shortCode);
        return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, destinationUrl).build();
    }

    private User resolveCurrentUser(Authentication authentication) {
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
}
