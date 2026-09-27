package com.observability.repository;

import com.observability.model.AuthUser;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select distinct u from AuthUser u join u.roles r where r.id = :roleId order by u.id asc")
    List<AuthUser> findUsersByRoleIdForUpdate(@Param("roleId") Long roleId);
}
