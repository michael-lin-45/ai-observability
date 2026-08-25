package com.observability.metrics;

import com.observability.model.MetricIngestBatch;
import com.observability.repository.MetricIngestBatchRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** SQL-backed claim gate shared by retries and backend instances. */
@Component
public class SqlMetricCompatibilityGuard implements MetricCompatibilityGuard {

    private final MetricIngestBatchRepository repository;

    public SqlMetricCompatibilityGuard(MetricIngestBatchRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean claim(String batchFingerprint, Instant claimedAt) {
        if (repository.existsByFingerprint(batchFingerprint)) {
            return false;
        }
        MetricIngestBatch batch = new MetricIngestBatch();
        batch.setFingerprint(batchFingerprint);
        batch.setClaimedAt(claimedAt);
        try {
            repository.saveAndFlush(batch);
            return true;
        } catch (DataIntegrityViolationException concurrentClaim) {
            if (repository.existsByFingerprint(batchFingerprint)) {
                return false;
            }
            throw concurrentClaim;
        }
    }
}
