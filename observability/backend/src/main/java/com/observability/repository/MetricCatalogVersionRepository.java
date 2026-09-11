package com.observability.repository;

import com.observability.model.MetricCatalogVersionRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface MetricCatalogVersionRepository extends JpaRepository<MetricCatalogVersionRecord, Long> {
    Optional<MetricCatalogVersionRecord> findByState(String state);
    long countByState(String state);
}
