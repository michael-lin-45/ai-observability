package com.observability.metrics.catalog;

import com.observability.metrics.BackendMetricCatalog;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component("semanticMapping")
public class SemanticMappingHealthIndicator implements HealthIndicator {

    private final SemanticMappingRepository mappings;
    private final BackendMetricCatalog catalog;
    private final boolean persistSpanEvents;

    public SemanticMappingHealthIndicator(
            SemanticMappingRepository mappings,
            BackendMetricCatalog catalog,
            @Value("${observability.ingest.persist-span-events:false}") boolean persistSpanEvents) {
        this.mappings = mappings;
        this.catalog = catalog;
        this.persistSpanEvents = persistSpanEvents;
    }

    @Override
    public Health health() {
        Health.Builder builder = Health.up()
                .withDetail("semantic_mapping_version", mappings.semanticMappingVersion())
                .withDetail("catalog_version", catalog.catalogVersion())
                .withDetail("persist_span_events", persistSpanEvents);
        if (persistSpanEvents) {
            builder.withDetail(
                    "span_event_masking",
                    "L-c value masking is required while persist-span-events is on");
        }
        return builder.build();
    }
}
