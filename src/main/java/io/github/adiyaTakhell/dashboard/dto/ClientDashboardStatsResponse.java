package io.github.adiyaTakhell.dashboard.dto;

import io.github.adiyaTakhell.url.dto.ShortUrlResponse;

import java.util.List;

public record ClientDashboardStatsResponse(
        long totalLinks,
        long totalClicks,
        long activeLinks,
        long expiredLinks,
        List<ShortUrlResponse> topLinks,
        List<ShortUrlResponse> recentLinks
) {}
