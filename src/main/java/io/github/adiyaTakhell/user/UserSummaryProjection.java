package io.github.adiyaTakhell.user;

public interface UserSummaryProjection {

    Long getId();

    String getEmail();

    Role getRole();

    Object getCreatedAt();

    long getTotalLinks();

    long getTotalClicks();

    long getTotalElements();
}
