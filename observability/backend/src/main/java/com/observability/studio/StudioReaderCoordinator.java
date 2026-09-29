package com.observability.studio;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Objects;

/**
 * Polls one bounded Studio source batch and exposes a safe health signal for deployment monitoring.
 * Source/database errors are deliberately not copied into health details or logs.
 */
@Component("studioReader")
@ConditionalOnProperty(prefix = "observability.studio.reader", name = "enabled", havingValue = "true")
public final class StudioReaderCoordinator implements HealthIndicator {
    private static final Logger LOG = LoggerFactory.getLogger(StudioReaderCoordinator.class);

    private final LowCodeTraceIngestService ingest;
    private final int batchSize;
    private volatile StudioReaderStatus status = StudioReaderStatus.notPolled();

    public StudioReaderCoordinator(LowCodeTraceIngestService ingest,
                                   @Value("${observability.studio.reader.batch-size:100}") int batchSize) {
        this.ingest = Objects.requireNonNull(ingest, "ingest");
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("STUDIO_READER_BATCH_SIZE_INVALID");
        }
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${observability.studio.reader.poll-delay-ms:5000}")
    public void scheduledPoll() {
        pollOnce();
    }

    public synchronized StudioReaderStatus pollOnce() {
        StudioReaderStatus next;
        try {
            StudioIngestResult result = ingest.readBatch(batchSize);
            String state = result.schemaDrift() ? "SOURCE_SCHEMA_DRIFT"
                    : result.quarantined() > 0 ? "QUARANTINED" : "READY";
            String reason = result.schemaDrift() ? "SOURCE_SCHEMA_DRIFT"
                    : result.quarantined() > 0 ? "SOURCE_ROW_QUARANTINED" : null;
            next = new StudioReaderStatus(state, reason, result.projected(), result.filteredByMode(),
                    result.quarantined(), result.highWatermark(), Instant.now());
        } catch (RuntimeException sourceFailure) {
            next = new StudioReaderStatus("SOURCE_READ_FAILED", "SOURCE_READ_FAILED", 0, 0, 0,
                    status.highWatermark(), Instant.now());
        }
        status = next;
        if (!"READY".equals(next.state())) {
            LOG.warn("Studio reader state={} reason={} source cursor={}",
                    next.state(), next.reason(), next.highWatermark());
        }
        return next;
    }

    public StudioReaderStatus status() {
        return status;
    }

    @Override
    public Health health() {
        StudioReaderStatus current = status;
        Status healthStatus = switch (current.state()) {
            case "READY" -> Status.UP;
            case "NOT_POLLED" -> Status.UNKNOWN;
            default -> Status.DOWN;
        };
        return Health.status(healthStatus)
                .withDetail("state", current.state())
                .withDetail("reason", current.reason() == null ? "NONE" : current.reason())
                .withDetail("highWatermark", current.highWatermark())
                .withDetail("projected", current.projected())
                .withDetail("filteredByMode", current.filteredByMode())
                .withDetail("quarantined", current.quarantined())
                .build();
    }
}
