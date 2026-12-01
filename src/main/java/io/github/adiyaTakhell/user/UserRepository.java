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

    @Query(
            value = """
                    SELECT u.id AS id,
                           u.email AS email,
                           u.role AS role,
                           u.created_at AS createdAt,
                           COUNT(s.id) AS totalLinks,
                           COALESCE(SUM(s.click_count), 0) AS totalClicks,
                           COUNT(*) OVER() AS totalElements
                    FROM users u
                    LEFT JOIN short_links s ON s.user_id = u.id
                    WHERE LOWER(u.email) LIKE :pattern
                    GROUP BY u.id, u.email, u.role, u.created_at
                    """,
            nativeQuery = true
    )
    List<UserSummaryProjection> searchAdminUserSummaries(
            @Param("pattern") String pattern,
            Pageable pageable
    );

    @Query(value = "SELECT COUNT(*) FROM users u WHERE LOWER(u.email) LIKE :pattern", nativeQuery = true)
    long countAdminUsersByEmailPattern(@Param("pattern") String pattern);

    List<User> findTop5ByOrderByCreatedAtDesc();
}
