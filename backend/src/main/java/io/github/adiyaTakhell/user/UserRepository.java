package io.github.adiyaTakhell.user;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmail(String email);

    boolean existsByEmailIgnoreCase(String email);

    List<User> findByRole(Role role);

    long countByRole(Role role);

    @Query("SELECT u.role FROM User u WHERE u.id = :id")
    Optional<Role> findRoleById(@Param("id") Long id);

    @Query(
            value = """
                    SELECT * FROM (
                        SELECT u.id AS id,
                               u.email AS email,
                               u.role AS role,
                               u.created_at AS createdAt,
                               COUNT(s.id) AS totalLinks,
                               COALESCE(SUM(s.click_count), 0) AS totalClicks,
                               COUNT(*) OVER() AS totalElements
                        FROM users u
                        LEFT JOIN short_links s ON s.user_id = u.id
                        WHERE LOWER(u.email) LIKE :pattern ESCAPE '!'
                        GROUP BY u.id, u.email, u.role, u.created_at
                    ) user_summary
                    """,
            nativeQuery = true
    )
    List<UserSummaryProjection> searchAdminUserSummaries(
            @Param("pattern") String pattern,
            Pageable pageable
    );

    @Query(value = "SELECT COUNT(*) FROM users u WHERE LOWER(u.email) LIKE :pattern ESCAPE '!'", nativeQuery = true)
    long countAdminUsersByEmailPattern(@Param("pattern") String pattern);

    @Query("""
            SELECT COUNT(u) AS totalUsers,
                   COALESCE(SUM(CASE WHEN u.role = io.github.adiyaTakhell.user.Role.CLIENT THEN 1L ELSE 0L END), 0L) AS clientUsers,
                   COALESCE(SUM(CASE WHEN u.role = io.github.adiyaTakhell.user.Role.ADMIN THEN 1L ELSE 0L END), 0L) AS adminUsers
            FROM User u
            """)
    AdminUserAggregateStats getAdminUserAggregateStats();

    List<User> findTop5ByOrderByCreatedAtDesc();

    interface AdminUserAggregateStats {
        long getTotalUsers();

        long getClientUsers();

        long getAdminUsers();
    }
}
