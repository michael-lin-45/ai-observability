package com.observability.controller;

import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.ObsMetricRejection;
import com.observability.metrics.ObsMetricRejectionRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetricRejectionControllerTest {

    @Test
    void unclassifiedKeyIsPersistedAndQueryableWithoutAttributeValue() {
        ObsMetricRejectionRepository repository = mock(ObsMetricRejectionRepository.class);
        AtomicReference<ObsMetricRejection> persisted = new AtomicReference<>();
        when(repository.findBySystemKeyAndSourceMetricNameAndReason(anyString(), anyString(), anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(persisted.get()));
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> {
            persisted.set(invocation.getArgument(0));
            return persisted.get();
        });
        when(repository.findBySystemKeyAndLastSeenAtGreaterThanEqualOrderByCountValueDesc(
                eq("jiuwen"), any(Instant.class)))
                .thenAnswer(invocation -> persisted.get() == null ? List.of() : List.of(persisted.get()));

        MetricRejectionLedger ledger = new MetricRejectionLedger(repository, 2048);
        ledger.record("jiuwen", "openjiuwen.future.customer_payload", "UNCLASSIFIED_KEY", null);
        MetricRejectionController controller = new MetricRejectionController(repository, ledger);

        Map<String, Object> data = controller.list("jiuwen", Instant.EPOCH).getData();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("rows");

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
                .containsEntry("system_key", "jiuwen")
                .containsEntry("source_metric_name", "openjiuwen.future.customer_payload")
                .containsEntry("reason", "UNCLASSIFIED_KEY")
                .containsEntry("count_value", 1L);
        assertThat(String.valueOf(rows.get(0).get("detail"))).doesNotContain("13812345678");
        assertThat(persisted.get().getSampleHash()).hasSize(64);
    }
}
