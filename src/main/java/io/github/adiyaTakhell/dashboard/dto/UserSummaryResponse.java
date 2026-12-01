package io.github.adiyaTakhell.dashboard.dto;

import io.github.adiyaTakhell.user.Role;
import io.github.adiyaTakhell.user.User;

import java.time.Instant;

public record UserSummaryResponse(
        Long id,
        String email,
        Role role,
        Instant createdAt,
        long totalLinks,
        long totalClicks
) {
    public static UserSummaryResponse from(User user, long totalLinks, long totalClicks) {
        return new UserSummaryResponse(
                user.getId(),
                user.getEmail(),
                user.getRole(),
                user.getCreatedAt(),
                totalLinks,
                totalClicks
        );
    }
}
