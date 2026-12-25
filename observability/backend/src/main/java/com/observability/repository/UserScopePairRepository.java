package com.observability.repository;

import com.observability.model.ObsUserScopePair;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserScopePairRepository extends JpaRepository<ObsUserScopePair, Long> {

    List<ObsUserScopePair> findByUserId(Long userId);

    List<ObsUserScopePair> findByUserIdAndStatus(Long userId, String status);

    List<ObsUserScopePair> findByUserIdAndSystemKeyAndStatus(Long userId, String systemKey, String status);

    List<ObsUserScopePair> findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndStatus(
            Long userId, String systemKey, String permissionCode, String sourceKind, String status);

    List<ObsUserScopePair> findByUserIdAndSourceRoleIdAndStatus(Long userId, Long sourceRoleId, String status);

    List<ObsUserScopePair> findBySourceRoleIdAndStatus(Long sourceRoleId, String status);

    List<ObsUserScopePair> findBySourceKindAndSourceId(String sourceKind, String sourceId);

    List<ObsUserScopePair> findByStatus(String status);

    List<ObsUserScopePair> findByStatusAndSourceIdStartingWith(String status, String sourceIdPrefix);

    List<ObsUserScopePair> findByUserIdAndStatusAndSourceIdStartingWith(Long userId, String status, String sourceIdPrefix);

    Optional<ObsUserScopePair> findByUserIdAndSystemKeyAndPermissionCodeAndSourceKindAndSourceIdAndSourceRoleId(
            Long userId, String systemKey, String permissionCode,
            String sourceKind, String sourceId, Long sourceRoleId);
}
