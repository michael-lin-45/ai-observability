package com.observability.controller;

import com.observability.model.AlertRule;
import com.observability.service.AlertService;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AlertConfigurationProjectionTest {
    @Test
    void configurationResponsesNeverExposeOrMutateUnattributedEvaluationState() {
        var service=mock(AlertService.class);
        var entity=AlertRule.builder().id(1L).ruleName("shared-rule").metricId("RUN-003")
                .threshold(5000.0).dataSourceStatus("FRESH").currentValue(991.0).lastEvaluatedAt(Instant.now()).breachStartedAt(Instant.now()).build();
        when(service.listRules()).thenReturn(List.of(entity));when(service.getRule(1L)).thenReturn(entity);
        when(service.createRule(entity)).thenReturn(entity);when(service.updateRule(1L,entity)).thenReturn(entity);
        var controller=new AlertController(service);
        for(com.observability.dto.ApiResponse<?> envelope:List.of(controller.listRules(),controller.getRule(1L),
                controller.createRule(entity),controller.updateRule(1L,entity))) {
            assertThat(envelope.getMeta()).containsEntry("runtime_state","UNAVAILABLE")
                    .containsEntry("reason","ALERT_RULE_RUNTIME_HAS_NO_SYSTEM_ATTRIBUTION");
            AlertRule response=envelope.getData() instanceof List<?> rules?(AlertRule)rules.get(0):(AlertRule)envelope.getData();
            assertThat(response.getCurrentValue()).isNull();assertThat(response.getLastEvaluatedAt()).isNull();
            assertThat(response.getBreachStartedAt()).isNull();assertThat(response.getMetricId()).isEqualTo("RUN-003");
            assertThat(response.getDataSourceStatus()).isEqualTo("UNAVAILABLE");
            assertThat(response.getThreshold()).isEqualTo(5000.0);
        }
        assertThat(entity.getCurrentValue()).isEqualTo(991.0);
        assertThat(entity.getDataSourceStatus()).isEqualTo("FRESH");
        assertThat(entity.getLastEvaluatedAt()).isNotNull();assertThat(entity.getBreachStartedAt()).isNotNull();
    }
}
