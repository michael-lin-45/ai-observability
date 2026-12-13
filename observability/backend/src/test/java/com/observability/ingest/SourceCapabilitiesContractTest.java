package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class SourceCapabilitiesContractTest {
    private Object registry(String json) throws Exception {
        // Runtime RED for the absent capability implementation, not a compiler-error surrogate.
        Class<?>[] found = new Class<?>[1];
        assertThatCode(() -> found[0] = Class.forName("com.observability.ingest.SourceCapabilityRegistry"))
                .as("trusted server capability implementation exists").doesNotThrowAnyException();
        return found[0].getConstructor(String.class, ObjectMapper.class).newInstance(json, new ObjectMapper());
    }
    @SuppressWarnings("unchecked")
    private Map<String, Object> snapshot(Object registry, List<String> systems) throws Exception {
        return (Map<String, Object>) registry.getClass().getMethod("snapshot", List.class).invoke(registry, systems);
    }
    @Test void explicitMissingSignalsUnknownAndAuthorizedProjectionAreNotGuessed() throws Exception {
        Object registry = registry("{\"low-code-a\":{\"metrics\":{\"status\":\"WAITING_SOURCE\",\"reason\":\"UPSTREAM_SIGNAL_ABSENT\"},\"topology\":{\"status\":\"NOT_IMPLEMENTED\",\"reason\":\"QUERY_NOT_CONNECTED\"}},\"secret-system\":{}}");
        String one = new ObjectMapper().writeValueAsString(snapshot(registry, List.of("low-code-a", "UNKNOWN")));
        assertThat(one).contains("WAITING_SOURCE", "UPSTREAM_SIGNAL_ABSENT", "NOT_IMPLEMENTED", "QUERY_NOT_CONNECTED", "UNKNOWN", "UNDECLARED");
        assertThat(one).doesNotContain("secret-system");
        assertThat(new ObjectMapper().writeValueAsString(snapshot(registry, List.of()))).doesNotContain("low-code-a");
    }
    @Test void invalidConfigurationCannotInventCapabilityOrCarryArbitrarySecrets() throws Exception {
        for (String invalid : List.of("[]", "{\"x\":{\"private-feature\":{}}}",
                "{\"x\":{\"metrics\":{\"status\":\"FRESH\",\"reason\":\"SOURCE_DECLARED\"}}}",
                "{\"x\":{\"metrics\":{\"status\":\"AVAILABLE\",\"reason\":\"sk-fixtureSECRET\"}}}",
                "{\"x\":{},\"x\":{}}")) {
            assertThatThrownBy(() -> registry(invalid)).hasRootCauseInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void emptyMetricsUseExplicitSourceStateWhileActualFactsRemainAuthoritative() throws Exception {
        Object registry = registry("{\"ops-only\":{\"metrics\":{\"status\":\"WAITING_SOURCE\",\"reason\":\"UPSTREAM_SIGNAL_ABSENT\"}}}");
        MetricQuery query = new MetricQuery("AGT-001", "agent.execution.count", Instant.now().minusSeconds(600), Instant.now(), "5m", Map.of()).withGrantedSystemKeys(List.of("ops-only"));
        var method = registry.getClass().getMethod("applyMetricAbsence", MetricQuery.class, MetricQueryResult.class);
        MetricQueryResult missing = (MetricQueryResult) method.invoke(registry, query, MetricQueryResult.noData(query, "sql"));
        assertThat(missing.status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
        assertThat(missing.points()).isEmpty();
        assertThat(missing.source()).contains("UPSTREAM_SIGNAL_ABSENT");
        MetricQueryResult positive = new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(),
                List.of(new MetricPoint(Instant.now(), 4d, null, null, null, null, null, Map.of())), MetricDataStatus.FRESH, Instant.now(), 0, "sql");
        assertThat(method.invoke(registry, query, positive)).isSameAs(positive);
    }
    @Test void mixedFailureDoesNotEraseAnotherSystemsDeclaredGapOrDowngradeTheFailure() throws Exception {
        Object registry = registry("{\"b\":{\"metrics\":{\"status\":\"WAITING_SOURCE\",\"reason\":\"UPSTREAM_SIGNAL_ABSENT\"}}}");
        var query = new MetricQuery("AGT-001", "agent.execution.count", Instant.now().minusSeconds(600), Instant.now(), "5m", Map.of()).withGrantedSystemKeys(List.of("a","b"));
        var input = MetricQueryResult.unavailable(query, "sql-a-unavailable").withSourceStates(Map.of("a", MetricDataStatus.UNAVAILABLE, "b", MetricDataStatus.NO_DATA));
        var method = registry.getClass().getMethod("applyMetricAbsence", MetricQuery.class, MetricQueryResult.class);
        var result = (MetricQueryResult) method.invoke(registry, query, input);
        assertThat(result.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(result.sourceStates()).containsEntry("a", MetricDataStatus.UNAVAILABLE).containsEntry("b", MetricDataStatus.WAITING_SOURCE);
        var populated = new MetricQueryResult(query.metricId(),query.canonicalName(),query.window(),
                List.of(new MetricPoint(Instant.now(),4d,null,null,null,null,null,Map.of(),"a")),MetricDataStatus.NO_DATA,Instant.now(),0,"sql")
                .withSourceStates(Map.of("a",MetricDataStatus.FRESH,"b",MetricDataStatus.NO_DATA));
        var mixed = (MetricQueryResult) method.invoke(registry, query, populated);
        assertThat(mixed.points()).isEqualTo(populated.points());
        // A reported value decides the merged state (2026-12-13); B's declared gap stays in its own state.
        assertThat(mixed.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(mixed.sourceStates()).containsEntry("a",MetricDataStatus.FRESH).containsEntry("b",MetricDataStatus.WAITING_SOURCE);
    }
}
