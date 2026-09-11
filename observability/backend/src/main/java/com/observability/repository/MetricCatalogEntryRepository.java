package com.observability.repository;

import com.observability.model.MetricCatalogEntryRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MetricCatalogEntryRepository extends JpaRepository<MetricCatalogEntryRecord, Long> {
    List<MetricCatalogEntryRecord> findByVersionIdOrderByMetricIdAsc(Long versionId);
    long countByVersionId(Long versionId);
    void deleteByVersionId(Long versionId);
}
