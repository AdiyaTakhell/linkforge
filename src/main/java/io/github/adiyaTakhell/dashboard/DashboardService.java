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
import java.util.Locale;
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

        ShortUrlRepository.ClientLinkAggregateStats stats = shortUrlRepository.getClientAggregateStats(currentUser, now);
        long totalLinks = stats != null ? stats.getTotalLinks() : 0L;
        long totalClicks = stats != null ? stats.getTotalClicks() : 0L;
        long activeLinks = stats != null ? stats.getActiveLinks() : 0L;
        long expiredLinks = stats != null ? stats.getExpiredLinks() : 0L;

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
        String pattern = toLikePatternOrNull(search);
        if (pattern == null) {
            page = shortUrlRepository.findByUser(currentUser, pageable);
        } else {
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

        UserRepository.AdminUserAggregateStats userStats = userRepository.getAdminUserAggregateStats();
        long totalUsers = userStats != null ? userStats.getTotalUsers() : 0L;
        long clientUsers = userStats != null ? userStats.getClientUsers() : 0L;
        long adminUsers = userStats != null ? userStats.getAdminUsers() : 0L;

        ShortUrlRepository.AdminLinkAggregateStats linkStats = shortUrlRepository.getAdminAggregateStats(now);
        long totalLinks = linkStats != null ? linkStats.getTotalLinks() : 0L;
        long userLinks = linkStats != null ? linkStats.getUserLinks() : 0L;
        long anonymousLinks = linkStats != null ? linkStats.getAnonymousLinks() : 0L;
        long totalClicks = linkStats != null ? linkStats.getTotalClicks() : 0L;
        long activeLinks = linkStats != null ? linkStats.getActiveLinks() : 0L;
        long expiredLinks = linkStats != null ? linkStats.getExpiredLinks() : 0L;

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
        String pattern = toLikePatternOrNull(search);

        Page<ShortUrl> page;
        if (userId != null && pattern != null) {
            page = shortUrlRepository.searchByUserId(userId, pattern, pageable);
        } else if (userId != null) {
            page = shortUrlRepository.findByUserId(userId, pageable);
        } else if (pattern != null) {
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
        String escaped = toLikePatternOrNull(search);
        String pattern = escaped != null ? escaped : "%";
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
        ShortUrlRepository.UserLinkAggregateStats stats = shortUrlRepository.getUserLinkAggregateStats(user.getId());
        long links = stats != null ? stats.getTotalLinks() : 0L;
        long clicks = stats != null ? stats.getTotalClicks() : 0L;
        return UserSummaryResponse.from(user, links, clicks);
    }

    static String toLikePatternOrNull(String search) {
        if (search == null) {
            return null;
        }
        String trimmed = search.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String escaped = trimmed.toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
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
