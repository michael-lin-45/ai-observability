package com.observability.metrics.catalog;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Exposes DB-vs-YAML catalog drift without treating a governance reconciliation
 * need as an application outage.
 */
@Component("metricCatalog")
public class MetricCatalogHealthIndicator implements HealthIndicator {

    private final MetricCatalogStore store;

    public MetricCatalogHealthIndicator(MetricCatalogStore store) {
        this.store = store;
    }

    @Override
    public Health health() {
        try {
            MetricCatalogStore.CatalogBaselineStatus status = store.baselineStatus();
            Health.Builder builder = Health.up()
                    .withDetail("status", status.status())
                    .withDetail("baselineContentStatus", status.baselineContentStatus())
                    .withDetail("baselineTechnicalStatus", status.baselineTechnicalStatus())
                    .withDetail("baselineDriftCount", status.baselineDriftCount())
                    // 设计 75 §4.3：内容差异按 nature 分类输出，使「键存在性缺口」
                    // （如 semanticMappingVersion 仅 YAML 存在）不再被内容状态吞掉。
                    .withDetail("contentDriftRawCount", status.contentDriftRawCount())
                    .withDetail("contentDriftCount", status.contentDriftCount())
                    .withDetail("contentDriftByNature", status.contentDriftByNature())
                    .withDetail("contentDriftTopN", status.contentDriftTopN());
            detail(builder, "embeddedVersion", status.embeddedVersion());
            detail(builder, "activeVersion", status.activeVersion());
            detail(builder, "embeddedSourceSha256", status.embeddedSourceSha256());
            detail(builder, "activeSourceSha256", status.activeSourceSha256());
            detail(builder, "embeddedContentSha256", status.embeddedContentSha256());
            detail(builder, "activeContentSha256", status.activeContentSha256());
            return builder.build();
        } catch (RuntimeException exception) {
            return Health.unknown()
                    .withDetail("status", "UNINITIALIZED")
                    .withDetail("message", exception.getMessage())
                    .build();
        }
    }

    private static void detail(Health.Builder builder, String key, Object value) {
        if (value != null) {
            builder.withDetail(key, value);
        }
    }
}
