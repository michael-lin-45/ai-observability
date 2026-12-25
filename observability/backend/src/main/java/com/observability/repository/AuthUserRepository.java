package com.observability.repository;

import com.observability.model.AuthUser;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface AuthUserRepository extends JpaRepository<AuthUser, Long> {

    @EntityGraph(attributePaths = "roles.permissions")
    Optional<AuthUser> findByUsername(String username);

    boolean existsByUsername(String username);

    Page<AuthUser> findByUsernameContainingIgnoreCase(String username, Pageable pageable);

    Page<AuthUser> findByEnabled(boolean enabled, Pageable pageable);

    Page<AuthUser> findByUsernameContainingIgnoreCaseAndEnabled(String username, boolean enabled,
                                                                 Pageable pageable);

    long countByRoles_Id(Long roleId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AuthUser u where u.id = :id")
    Optional<AuthUser> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select distinct u from AuthUser u join u.roles r where u.enabled = true and r.code = :code order by u.id asc")
    List<AuthUser> findEnabledUsersByRoleCodeForUpdate(@Param("code") String code);

    @Query("select count(distinct u) from AuthUser u join u.roles r where u.enabled = true and r.code = :code")
    long countEnabledUsersByRoleCode(@Param("code") String code);

    @Query("select distinct u from AuthUser u join u.roles r where r.id = :roleId order by u.id asc")
    List<AuthUser> findUsersByRoleId(@Param("roleId") Long roleId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select distinct u from AuthUser u join u.roles r where r.id = :roleId order by u.id asc")
    List<AuthUser> findUsersByRoleIdForUpdate(@Param("roleId") Long roleId);

    /**
     * Login side effects are atomic column updates, not entity saves.
     *
     * <p>An entity save bumps the row's JPA {@code @Version}, so ordinary login traffic kept
     * invalidating the optimistic-lock token the admin console had read: an administrator holding a
     * user row for a second got a false 409 on PATCH. It also made two concurrent failures on the
     * same account collide into an OptimisticLockingFailureException *inside* the authentication
     * failure path, turning a generic 401 into a 500. Counting in SQL keeps the increment
     * race-free and leaves the admin-facing version untouched (AUTH-D-067).
     */
    @Modifying(clearAutomatically = true)
    @Query("update AuthUser u set u.failedAttempts = u.failedAttempts + 1, "
            + "u.lockedUntil = case when u.failedAttempts + 1 >= :maxAttempts then :lockedUntil "
            + "else u.lockedUntil end, u.updatedAt = :now where u.id = :id")
    int recordFailedAttempt(@Param("id") Long id, @Param("maxAttempts") int maxAttempts,
                            @Param("lockedUntil") Instant lockedUntil, @Param("now") Instant now);

    /** Clears counters and stamps the last login without touching the optimistic-lock version. */
    @Modifying(clearAutomatically = true)
    @Query("update AuthUser u set u.failedAttempts = 0, u.lockedUntil = null, "
            + "u.lastLoginAt = :now, u.updatedAt = :now where u.id = :id")
    int recordSuccessfulLogin(@Param("id") Long id, @Param("now") Instant now);

    /**
     * Drops an expired lock before counting the next attempt; without this the counter is already
     * at the threshold, so the very next failure would re-lock the account the moment its lock
     * expired.
     */
    @Modifying(clearAutomatically = true)
    @Query("update AuthUser u set u.failedAttempts = 0, u.lockedUntil = null, u.updatedAt = :now "
            + "where u.id = :id and u.lockedUntil is not null and u.lockedUntil <= :now")
    int clearExpiredLock(@Param("id") Long id, @Param("now") Instant now);
}
