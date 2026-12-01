package io.github.adiyaTakhell.dashboard.dto;

import java.util.List;

public record AdminDashboardStatsResponse(
        long totalUsers,
        long clientUsers,
        long adminUsers,
        long totalLinks,
        long userLinks,
        long anonymousLinks,
        long totalClicks,
        long activeLinks,
        long expiredLinks,
        List<AdminShortUrlResponse> topLinks,
        List<UserSummaryResponse> recentUsers
) {}
