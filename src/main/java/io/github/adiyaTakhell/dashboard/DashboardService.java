package io.github.adiyaTakhell.dashboard;

import io.github.adiyaTakhell.dashboard.dto.AdminDashboardStatsResponse;
import io.github.adiyaTakhell.dashboard.dto.AdminShortUrlResponse;
import io.github.adiyaTakhell.dashboard.dto.ClientDashboardStatsResponse;
import io.github.adiyaTakhell.dashboard.dto.PagedResponse;
import io.github.adiyaTakhell.dashboard.dto.UserSummaryResponse;
import io.github.adiyaTakhell.url.ShortUrl;
import io.github.adiyaTakhell.url.ShortUrlRepository;
import io.github.adiyaTakhell.url.ShortUrlService;
import io.github.adiyaTakhell.url.dto.ShortUrlResponse;
import io.github.adiyaTakhell.url.exception.ResourceNotFoundException;
import io.github.adiyaTakhell.security.UserSecurityStateService;
import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;
import io.github.adiyaTakhell.user.UserRepository;
import io.github.adiyaTakhell.user.UserSummaryProjection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.List;
import java.util.Objects;

@Service
@Transactional(readOnly = true)
public class DashboardService {

    private static final Logger logger = LoggerFactory.getLogger(DashboardService.class);

    private final ShortUrlRepository shortUrlRepository;
    private final UserRepository userRepository;
    private final ShortUrlService shortUrlService;
    private final Clock clock;
    private final UserSecurityStateService userSecurityStateService;

    @Autowired
    public DashboardService(
            ShortUrlRepository shortUrlRepository,
            UserRepository userRepository,
            ShortUrlService shortUrlService,
            @Autowired(required = false) Clock clock,
            @Autowired(required = false) UserSecurityStateService userSecurityStateService
    ) {
        this.shortUrlRepository = shortUrlRepository;
        this.userRepository = userRepository;
        this.shortUrlService = shortUrlService;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.userSecurityStateService = userSecurityStateService;
    }

    // Client Dashboard Methods

    public ClientDashboardStatsResponse getClientStats(User currentUser) {
        Objects.requireNonNull(currentUser, "currentUser must not be null");
        Instant now = Instant.now(clock);

        long totalLinks = shortUrlRepository.countByUser(currentUser);
        long totalClicks = shortUrlRepository.sumClickCountByUser(currentUser);
        long activeLinks = shortUrlRepository.countActiveByUser(currentUser, now);
        long expiredLinks = shortUrlRepository.countExpiredByUser(currentUser, now);

        List<ShortUrlResponse> topLinks = shortUrlRepository.findTop5ByUserOrderByClickCountDesc(currentUser)
                .stream()
                .map(ShortUrlResponse::from)
                .toList();

        List<ShortUrlResponse> recentLinks = shortUrlRepository.findTop5ByUserOrderByCreatedAtDesc(currentUser)
                .stream()
                .map(ShortUrlResponse::from)
                .toList();

        return new ClientDashboardStatsResponse(
                totalLinks,
                totalClicks,
                activeLinks,
                expiredLinks,
                topLinks,
                recentLinks
        );
    }

    public PagedResponse<ShortUrlResponse> getClientUrls(User currentUser, String search, Pageable pageable) {
        Objects.requireNonNull(currentUser, "currentUser must not be null");
        Page<ShortUrl> page;
        if (search == null || search.trim().isBlank()) {
            page = shortUrlRepository.findByUser(currentUser, pageable);
        } else {
            String pattern = "%" + search.trim().toLowerCase() + "%";
            page = shortUrlRepository.searchByUser(currentUser, pattern, pageable);
        }
        return PagedResponse.from(page.map(ShortUrlResponse::from));
    }

    @Transactional
    public void deleteClientUrl(String shortCode, User currentUser) {
        Objects.requireNonNull(currentUser, "currentUser must not be null");
        ShortUrl shortUrl = shortUrlRepository.findByShortCode(shortCode)
                .orElseThrow(() -> new ResourceNotFoundException("Short URL not found for code: " + shortCode));

        if (shortUrl.getUser() == null || !Objects.equals(shortUrl.getUser().getId(), currentUser.getId())) {
            if (currentUser.getRole() != Role.ADMIN) {
                logger.warn("User {} denied permission to delete short URL '{}'", currentUser.getId(), shortCode);
                throw new AccessDeniedException("Access is denied");
            }
        }

        shortUrlService.evictCache(shortCode);
        shortUrlRepository.delete(shortUrl);
        logger.info("Short URL '{}' successfully deleted by user {}", shortCode, currentUser.getEmail());
    }

    // Admin Dashboard Methods

    public AdminDashboardStatsResponse getAdminStats() {
        Instant now = Instant.now(clock);

        long totalUsers = userRepository.count();
        long clientUsers = userRepository.countByRole(Role.CLIENT);
        long adminUsers = userRepository.countByRole(Role.ADMIN);

        long totalLinks = shortUrlRepository.count();
        long userLinks = shortUrlRepository.countByUserIsNotNull();
        long anonymousLinks = shortUrlRepository.countByUserIsNull();

        long totalClicks = shortUrlRepository.sumTotalClicks();
        long activeLinks = shortUrlRepository.countActiveUrls(now);
        long expiredLinks = shortUrlRepository.countExpiredUrls(now);

        List<AdminShortUrlResponse> topLinks = shortUrlRepository.findTop10ByOrderByClickCountDesc()
                .stream()
                .map(url -> AdminShortUrlResponse.from(url, now))
                .toList();

        List<UserSummaryResponse> recentUsers = userRepository.searchAdminUserSummaries("%", PageRequest.of(0, 5, Sort.by(Sort.Direction.DESC, "createdAt")))
                .stream()
                .map(u -> new UserSummaryResponse(
                        u.getId(),
                        u.getEmail(),
                        u.getRole(),
                        toInstant(u.getCreatedAt()),
                        u.getTotalLinks(),
                        u.getTotalClicks()
                ))
                .toList();

        return new AdminDashboardStatsResponse(
                totalUsers,
                clientUsers,
                adminUsers,
                totalLinks,
                userLinks,
                anonymousLinks,
                totalClicks,
                activeLinks,
                expiredLinks,
                topLinks,
                recentUsers
        );
    }

    public PagedResponse<AdminShortUrlResponse> getAdminUrls(Long userId, String search, Pageable pageable) {
        Instant now = Instant.now(clock);
        boolean hasSearch = (search != null && !search.trim().isBlank());
        String pattern = hasSearch ? "%" + search.trim().toLowerCase() + "%" : null;

        Page<ShortUrl> page;
        if (userId != null && hasSearch) {
            page = shortUrlRepository.searchByUserId(userId, pattern, pageable);
        } else if (userId != null) {
            page = shortUrlRepository.findByUserId(userId, pageable);
        } else if (hasSearch) {
            page = shortUrlRepository.searchAll(pattern, pageable);
        } else {
            page = shortUrlRepository.findAll(pageable);
        }
        return PagedResponse.from(page.map(url -> AdminShortUrlResponse.from(url, now)));
    }

    @Transactional
    public void deleteAdminUrl(String shortCode) {
        ShortUrl shortUrl = shortUrlRepository.findByShortCode(shortCode)
                .orElseThrow(() -> new ResourceNotFoundException("Short URL not found for code: " + shortCode));

        shortUrlService.evictCache(shortCode);
        shortUrlRepository.delete(shortUrl);
        logger.info("Admin deleted short URL '{}'", shortCode);
    }

    public PagedResponse<UserSummaryResponse> getAdminUsers(String search, Pageable pageable) {
        String pattern = search != null && !search.trim().isBlank()
                ? "%" + search.trim().toLowerCase() + "%"
                : "%";
        List<UserSummaryProjection> users = userRepository.searchAdminUserSummaries(pattern, pageable);
        long totalElements = users.isEmpty()
                ? (pageable.isPaged() && pageable.getPageNumber() > 0
                        ? userRepository.countAdminUsersByEmailPattern(pattern)
                        : 0L)
                : users.getFirst().getTotalElements();
        Page<UserSummaryResponse> usersPage = new PageImpl<>(
                users.stream()
                        .map(user -> new UserSummaryResponse(
                                user.getId(),
                                user.getEmail(),
                                user.getRole(),
                                toInstant(user.getCreatedAt()),
                                user.getTotalLinks(),
                                user.getTotalClicks()
                        ))
                        .toList(),
                pageable,
                totalElements
        );
        return PagedResponse.from(usersPage);
    }

    @Transactional
    public UserSummaryResponse updateUserRole(Long userId, Role newRole, User currentAdmin) {
        Objects.requireNonNull(newRole, "newRole must not be null");
        Objects.requireNonNull(currentAdmin, "currentAdmin must not be null");

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        if (Objects.equals(user.getId(), currentAdmin.getId()) && newRole != Role.ADMIN) {
            throw new IllegalArgumentException("Admin cannot demote their own account");
        }

        user.setRole(newRole);
        User saved = userRepository.save(user);
        if (userSecurityStateService != null) {
            userSecurityStateService.updateUserRole(userId, newRole);
        }
        logger.info("Admin {} changed role for user {} to {}", currentAdmin.getEmail(), saved.getEmail(), newRole);
        return toUserSummary(saved);
    }

    @Transactional
    public void deleteUser(Long userId, User currentAdmin) {
        Objects.requireNonNull(currentAdmin, "currentAdmin must not be null");

        if (Objects.equals(userId, currentAdmin.getId())) {
            throw new IllegalArgumentException("Admin cannot delete their own account");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        shortUrlRepository.detachUserLinks(userId);

        userRepository.delete(user);
        if (userSecurityStateService != null) {
            userSecurityStateService.markUserDeleted(userId);
        }
        logger.info("Admin {} deleted user {} (id: {})", currentAdmin.getEmail(), user.getEmail(), userId);
    }

    private UserSummaryResponse toUserSummary(User user) {
        long links = shortUrlRepository.countByUserId(user.getId());
        long clicks = shortUrlRepository.sumClickCountByUserId(user.getId());
        return UserSummaryResponse.from(user, links, clicks);
    }

    private static Instant toInstant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        if (value instanceof ZonedDateTime zdt) {
            return zdt.toInstant();
        }
        if (value instanceof Timestamp ts) {
            return ts.toInstant();
        }
        if (value instanceof Date d) {
            return d.toInstant();
        }
        return Instant.parse(value.toString());
    }
}
