package com.observability.repository;

import com.observability.model.MetricCatalogImportJobRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MetricCatalogImportJobRepository extends JpaRepository<MetricCatalogImportJobRecord, String> {
}
