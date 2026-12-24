package com.observability.repository;

import com.observability.model.ObsAccessMigration;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AccessMigrationRepository extends JpaRepository<ObsAccessMigration, String> {

    boolean existsByStatus(String status);

    Optional<ObsAccessMigration> findTopByOrderByStartedAtDesc();
}
