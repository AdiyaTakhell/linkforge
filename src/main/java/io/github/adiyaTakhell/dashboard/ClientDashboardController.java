package io.github.adiyaTakhell.dashboard;

import io.github.adiyaTakhell.dashboard.dto.ClientDashboardStatsResponse;
import io.github.adiyaTakhell.dashboard.dto.PagedResponse;
import io.github.adiyaTakhell.security.UserPrincipal;
import io.github.adiyaTakhell.url.dto.ShortUrlResponse;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/client")
@PreAuthorize("hasAnyRole('CLIENT', 'ADMIN')")
public class ClientDashboardController {

    private static final Set<String> ALLOWED_URL_SORT_FIELDS = Set.of(
            "createdAt", "clickCount", "expiresAt", "shortCode"
    );

    private final DashboardService dashboardService;
    private final UserRepository userRepository;

    public ClientDashboardController(DashboardService dashboardService, UserRepository userRepository) {
        this.dashboardService = dashboardService;
        this.userRepository = userRepository;
    }

    @GetMapping("/stats")
    public ResponseEntity<ClientDashboardStatsResponse> getStats(Authentication authentication) {
        User currentUser = resolveCurrentUser(authentication);
        if (currentUser == null) {
            throw new AccessDeniedException("Access is denied");
        }
        ClientDashboardStatsResponse stats = dashboardService.getClientStats(currentUser);
        return ResponseEntity.ok(stats);
    }

    @GetMapping("/urls")
    public ResponseEntity<PagedResponse<ShortUrlResponse>> getUrls(
            @RequestParam(required = false) String search,
            @PageableDefault(size = 10, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable,
            Authentication authentication
    ) {
        User currentUser = resolveCurrentUser(authentication);
        if (currentUser == null) {
            throw new AccessDeniedException("Access is denied");
        }

        Pageable sanitizedPageable = sanitizePageable(pageable, ALLOWED_URL_SORT_FIELDS, "createdAt");
        PagedResponse<ShortUrlResponse> response = dashboardService.getClientUrls(currentUser, search, sanitizedPageable);
        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/urls/{shortCode}")
    public ResponseEntity<Map<String, String>> deleteUrl(
            @PathVariable String shortCode,
            Authentication authentication
    ) {
        User currentUser = resolveCurrentUser(authentication);
        if (currentUser == null) {
            throw new AccessDeniedException("Access is denied");
        }
        dashboardService.deleteClientUrl(shortCode, currentUser);
        return ResponseEntity.ok(Map.of("message", "Short URL '" + shortCode + "' successfully deleted"));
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

    private Pageable sanitizePageable(Pageable pageable, Set<String> allowedFields, String defaultField) {
        int page = Math.max(0, pageable.getPageNumber());
        int size = Math.clamp(pageable.getPageSize(), 1, 100);

        Sort sanitizedSort = Sort.by(Sort.Direction.DESC, defaultField);
        if (pageable.getSort().isSorted()) {
            for (Sort.Order order : pageable.getSort()) {
                if (allowedFields.contains(order.getProperty())) {
                    sanitizedSort = Sort.by(order.getDirection(), order.getProperty());
                    break;
                }
            }
        }
        return PageRequest.of(page, size, sanitizedSort);
    }
}
