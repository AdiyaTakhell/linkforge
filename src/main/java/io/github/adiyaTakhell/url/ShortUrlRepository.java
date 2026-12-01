package io.github.adiyaTakhell.url;

import io.github.adiyaTakhell.user.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface ShortUrlRepository extends JpaRepository<ShortUrl, Long> {

    @Query(value = "SELECT nextval('short_links_seq')", nativeQuery = true)
    Long getNextSequenceValue();

    Optional<ShortUrl> findByShortCode(String shortCode);

    boolean existsByShortCode(String shortCode);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ShortUrl s SET s.clickCount = s.clickCount + 1 WHERE s.shortCode = :shortCode")
    int incrementClickCount(@Param("shortCode") String shortCode);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ShortUrl s SET s.clickCount = s.clickCount + 1 WHERE s.id = :id")
    int incrementClickCountById(@Param("id") Long id);

    // Client Dashboard Queries
    long countByUser(User user);

    @Query("SELECT COUNT(s) FROM ShortUrl s WHERE s.user = :user AND (s.expiresAt IS NULL OR s.expiresAt > :now)")
    long countActiveByUser(@Param("user") User user, @Param("now") Instant now);

    @Query("SELECT COUNT(s) FROM ShortUrl s WHERE s.user = :user AND s.expiresAt IS NOT NULL AND s.expiresAt <= :now")
    long countExpiredByUser(@Param("user") User user, @Param("now") Instant now);

    @Query("SELECT COALESCE(SUM(s.clickCount), 0) FROM ShortUrl s WHERE s.user = :user")
    long sumClickCountByUser(@Param("user") User user);

    @Query("""
            SELECT COUNT(s) AS totalLinks,
                   COALESCE(SUM(s.clickCount), 0L) AS totalClicks,
                   COALESCE(SUM(CASE WHEN s.expiresAt IS NULL OR s.expiresAt > :now THEN 1L ELSE 0L END), 0L) AS activeLinks,
                   COALESCE(SUM(CASE WHEN s.expiresAt IS NOT NULL AND s.expiresAt <= :now THEN 1L ELSE 0L END), 0L) AS expiredLinks
            FROM ShortUrl s
            WHERE s.user = :user
            """)
    ClientLinkAggregateStats getClientAggregateStats(@Param("user") User user, @Param("now") Instant now);

    List<ShortUrl> findTop5ByUserOrderByClickCountDesc(User user);

    List<ShortUrl> findTop5ByUserOrderByCreatedAtDesc(User user);

    List<ShortUrl> findByUserOrderByCreatedAtDesc(User user);

    Page<ShortUrl> findByUser(User user, Pageable pageable);

    @Query("SELECT s FROM ShortUrl s WHERE s.user = :user AND (LOWER(s.originalUrl) LIKE :pattern ESCAPE '!' OR LOWER(s.shortCode) LIKE :pattern ESCAPE '!')")
    Page<ShortUrl> searchByUser(@Param("user") User user, @Param("pattern") String pattern, Pageable pageable);

    // Admin Dashboard Queries
    @Query("""
            SELECT COUNT(s) AS totalLinks,
                   COALESCE(SUM(CASE WHEN s.user IS NOT NULL THEN 1L ELSE 0L END), 0L) AS userLinks,
                   COALESCE(SUM(CASE WHEN s.user IS NULL THEN 1L ELSE 0L END), 0L) AS anonymousLinks,
                   COALESCE(SUM(s.clickCount), 0L) AS totalClicks,
                   COALESCE(SUM(CASE WHEN s.expiresAt IS NULL OR s.expiresAt > :now THEN 1L ELSE 0L END), 0L) AS activeLinks,
                   COALESCE(SUM(CASE WHEN s.expiresAt IS NOT NULL AND s.expiresAt <= :now THEN 1L ELSE 0L END), 0L) AS expiredLinks
            FROM ShortUrl s
            """)
    AdminLinkAggregateStats getAdminAggregateStats(@Param("now") Instant now);

    @Query("SELECT COALESCE(SUM(s.clickCount), 0) FROM ShortUrl s")
    long sumTotalClicks();

    @Query("SELECT COUNT(s) FROM ShortUrl s WHERE s.expiresAt IS NULL OR s.expiresAt > :now")
    long countActiveUrls(@Param("now") Instant now);

    @Query("SELECT COUNT(s) FROM ShortUrl s WHERE s.expiresAt IS NOT NULL AND s.expiresAt <= :now")
    long countExpiredUrls(@Param("now") Instant now);

    long countByUserIsNull();

    long countByUserIsNotNull();

    @EntityGraph(attributePaths = {"user"})
    List<ShortUrl> findTop10ByOrderByClickCountDesc();

    @EntityGraph(attributePaths = {"user"})
    Page<ShortUrl> findByUserId(Long userId, Pageable pageable);

    @EntityGraph(attributePaths = {"user"})
    @Query("SELECT s FROM ShortUrl s WHERE s.user.id = :userId AND (LOWER(s.originalUrl) LIKE :pattern ESCAPE '!' OR LOWER(s.shortCode) LIKE :pattern ESCAPE '!')")
    Page<ShortUrl> searchByUserId(@Param("userId") Long userId, @Param("pattern") String pattern, Pageable pageable);

    @EntityGraph(attributePaths = {"user"})
    @Query("SELECT s FROM ShortUrl s WHERE LOWER(s.originalUrl) LIKE :pattern ESCAPE '!' OR LOWER(s.shortCode) LIKE :pattern ESCAPE '!'")
    Page<ShortUrl> searchAll(@Param("pattern") String pattern, Pageable pageable);

    @Override
    @EntityGraph(attributePaths = {"user"})
    Page<ShortUrl> findAll(Pageable pageable);

    @Query("SELECT COUNT(s) FROM ShortUrl s WHERE s.user.id = :userId")
    long countByUserId(@Param("userId") Long userId);

    @Query("SELECT COALESCE(SUM(s.clickCount), 0) FROM ShortUrl s WHERE s.user.id = :userId")
    long sumClickCountByUserId(@Param("userId") Long userId);

    @Query("SELECT COUNT(s) AS totalLinks, COALESCE(SUM(s.clickCount), 0L) AS totalClicks FROM ShortUrl s WHERE s.user.id = :userId")
    UserLinkAggregateStats getUserLinkAggregateStats(@Param("userId") Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ShortUrl s SET s.user = null WHERE s.user.id = :userId")
    int detachUserLinks(@Param("userId") Long userId);

    interface ClientLinkAggregateStats {
        long getTotalLinks();

        long getTotalClicks();

        long getActiveLinks();

        long getExpiredLinks();
    }

    interface AdminLinkAggregateStats {
        long getTotalLinks();

        long getUserLinks();

        long getAnonymousLinks();

        long getTotalClicks();

        long getActiveLinks();

        long getExpiredLinks();
    }

    interface UserLinkAggregateStats {
        long getTotalLinks();

        long getTotalClicks();
    }
}
