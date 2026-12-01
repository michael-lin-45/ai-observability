package com.observability.repository;

import com.observability.model.MetricCatalogVersionRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface MetricCatalogVersionRepository extends JpaRepository<MetricCatalogVersionRecord, Long> {
    Optional<MetricCatalogVersionRecord> findByState(String state);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM MetricCatalogVersionRecord v WHERE v.state = 'DRAFT'")
    Optional<MetricCatalogVersionRecord> findDraftForUpdate();
    long countByState(String state);
}
