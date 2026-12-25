package com.observability.repository;

import com.observability.model.ObsAccessMigration;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface AccessMigrationRepository extends JpaRepository<ObsAccessMigration, String> {

    boolean existsByStatus(String status);

    Optional<ObsAccessMigration> findTopByOrderByStartedAtDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from ObsAccessMigration m where m.batchId = :batchId")
    Optional<ObsAccessMigration> findByIdForUpdate(@Param("batchId") String batchId);
}
