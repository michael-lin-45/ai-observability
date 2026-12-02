package com.observability.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.AlertRuleSystemStateView;
import com.observability.metrics.MetricDataStatus;
import com.observability.model.AlertRule;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import com.observability.service.AlertService;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class AlertConfigurationProjectionTest {
    @Test
    void configurationResponsesNeverExposeOrMutateUnattributedEvaluationState() {
        var service=mock(AlertService.class);
        var entity=AlertRule.builder().id(1L).ruleName("shared-rule").metricId("RUN-003")
                .threshold(5000.0).dataSourceStatus("FRESH").currentValue(991.0).lastEvaluatedAt(Instant.now()).breachStartedAt(Instant.now()).build();
        when(service.getRule(1L)).thenReturn(entity);
        when(service.createRule(entity)).thenReturn(entity);when(service.updateRule(1L,entity)).thenReturn(entity);
        var controller=new AlertController(service);
        for(com.observability.dto.ApiResponse<?> envelope:List.of(controller.getRule(1L),
                controller.createRule(entity),controller.updateRule(1L,entity))) {
            assertThat(envelope.getMeta()).containsEntry("runtime_state","UNAVAILABLE")
                    .containsEntry("reason","ALERT_RULE_RUNTIME_HAS_NO_SYSTEM_ATTRIBUTION");
            AlertRule response=(AlertRule)envelope.getData();
            assertThat(response.getCurrentValue()).isNull();assertThat(response.getLastEvaluatedAt()).isNull();
            assertThat(response.getBreachStartedAt()).isNull();assertThat(response.getMetricId()).isEqualTo("RUN-003");
            assertThat(response.getDataSourceStatus()).isEqualTo("UNAVAILABLE");
            assertThat(response.getThreshold()).isEqualTo(5000.0);
        }
        assertThat(entity.getCurrentValue()).isEqualTo(991.0);
        assertThat(entity.getDataSourceStatus()).isEqualTo("FRESH");
        assertThat(entity.getLastEvaluatedAt()).isNotNull();assertThat(entity.getBreachStartedAt()).isNotNull();
    }

    @Test
    void listKeepsFlatConfigurationAndOnlyAddsAssignedState() {
        var service = mock(AlertService.class);
        var scopeService = mock(SystemScopeService.class);
        var principal = mock(CurrentUserPrincipal.class);
        var controller = new AlertController(service);
        ReflectionTestUtils.setField(controller, "systemScopeService", scopeService);
        when(scopeService.requireReadableSystems(null, principal)).thenReturn(List.of("mbank-demo"));
        var now = Instant.parse("2026-12-03T00:01:00Z");
        var rule = AlertRule.builder().id(1L).ruleName("shared-rule").metricId("RUN-004")
                .threshold(500d).currentValue(999d).lastEvaluatedAt(now).dataSourceStatus("FRESH").build();
        var assigned = new AlertRuleSystemStateView(1L, "mbank-demo", 1000d, MetricDataStatus.FRESH, now, "FIRING");
        when(service.listRules()).thenReturn(List.of(rule));
        when(service.listSystemStates(List.of(1L), List.of("mbank-demo"))).thenReturn(Map.of(1L, List.of(assigned)));

        var result = controller.listRules(null, principal);
        assertThat(result.getMeta()).containsEntry("scope_kind", "AUTHORIZED_SET")
                .containsEntry("applied_systems", List.of("mbank-demo"));
        var json = new ObjectMapper().findAndRegisterModules().valueToTree(result.getData().get(0));
        assertThat(json.path("ruleName").asText()).isEqualTo("shared-rule");
        assertThat(json.path("threshold").asDouble()).isEqualTo(500d);
        assertThat(json.path("currentValue").isNull()).isTrue();
        assertThat(json.path("dataSourceStatus").asText()).isEqualTo("UNAVAILABLE");
        assertThat(json.has("configuration")).isFalse();
        assertThat(json.path("systemStates")).hasSize(1);
        var state = json.path("systemStates").get(0);
        assertThat(state.path("systemKey").asText()).isEqualTo("mbank-demo");
        assertThat(state.path("currentValue").asDouble()).isEqualTo(1000d);
        assertThat(state.path("activeEventStatus").asText()).isEqualTo("FIRING");
        assertThat(state.has("ruleId")).isFalse();
        assertThat(rule.getCurrentValue()).isEqualTo(999d);
    }

    @Test
    void listRejectsUnassignedAndEmptyScopeBeforeLoadingRules() {
        var service = mock(AlertService.class);
        var scopes = mock(SystemScopeService.class);
        var principal = mock(CurrentUserPrincipal.class);
        var controller = new AlertController(service);
        ReflectionTestUtils.setField(controller, "systemScopeService", scopes);
        when(scopes.requireReadableSystems(null, principal)).thenReturn(List.of());
        when(scopes.requireReadableSystems("mobile-bank-jiuwen-java", principal))
                .thenThrow(new AccessDeniedException("SYSTEM_NOT_IN_SCOPE"));

        assertThatThrownBy(() -> controller.listRules(null, principal)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.listRules("mobile-bank-jiuwen-java", principal))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(service);
    }

}
