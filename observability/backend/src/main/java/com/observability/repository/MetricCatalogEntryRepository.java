package com.observability.repository;

import com.observability.model.MetricCatalogEntryRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MetricCatalogEntryRepository extends JpaRepository<MetricCatalogEntryRecord, Long> {
    List<MetricCatalogEntryRecord> findByVersionIdOrderByMetricIdAsc(Long versionId);
    Optional<MetricCatalogEntryRecord> findByVersionIdAndMetricId(Long versionId, String metricId);
    long countByVersionId(Long versionId);
    void deleteByVersionId(Long versionId);
}
