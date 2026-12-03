package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.service.MetricsQueryService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MetricsCatalogControllerTest {

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final MetricsQueryController controller = new MetricsQueryController(
            mock(MetricsQueryService.class), catalog, Clock.systemUTC(), Duration.ofMinutes(1),
            mock(com.observability.security.SystemScopeService.class));

    @Test
    void legacyCatalogResponseRemainsAStandardPriorityList() {
        ApiResponse<?> response = controller.getCatalog(false, null, false);

        assertThat(response.getCode()).isZero();
        assertThat(response.getData()).isInstanceOf(List.class);
        assertThat((List<?>) response.getData()).hasSize(93);
    }

    @Test
    void envelopeResponseCarriesVersionShaAndFilteredEntries() {
        ApiResponse<?> response = controller.getCatalog(true, "D7", true);

        assertThat(response.getCode()).isZero();
        assertThat(response.getData())
                .isInstanceOf(BackendMetricCatalog.MetricCatalogEnvelope.class);
        BackendMetricCatalog.MetricCatalogEnvelope envelope =
                (BackendMetricCatalog.MetricCatalogEnvelope) response.getData();
        assertThat(envelope.catalogVersion()).isEqualTo("2026-10-31.4");
        assertThat(envelope.sourceSha256()).hasSize(64);
        assertThat(envelope.contentSha256()).hasSize(64);
        assertThat(envelope.metrics()).hasSize(16)
                .allSatisfy(entry -> assertThat(entry.dimension()).isEqualTo("D7"));
    }
}
