package com.observability.repository;

import java.util.List;

import com.observability.model.ObsMigrationIsolation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

public interface ObsMigrationIsolationRepository extends JpaRepository<ObsMigrationIsolation, Long> {

    List<ObsMigrationIsolation> findByMigrationKeyOrderByIdAsc(String migrationKey);

    @Transactional
    @Modifying
    void deleteByMigrationKey(String migrationKey);
}
