package com.observability.controller;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.observability.dto.ApiResponse;
import com.observability.dto.MetricBatchQueryRequest;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import com.observability.service.MetricsQueryService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The metric read endpoints take the readable range from the server-side grants, echo it as
 * {@code applied_systems}, refuse a request key outside the grant, and never let the generic error
 * handler turn an authorization failure into a 200 body (ruling R-41, invariants I-10 and I-14).
 */
class MetricsQueryControllerSystemScopeTest {

    private static final Instant TO = Instant.parse("2026-09-30T10:05:00Z");
    private static final String GRANTED_A = "mbank-demo";
    private static final String GRANTED_B = "openjiuwen-core";
    private static final String UNGRANTED = "ghost-tenant";

    private final MetricsQueryService service = mock(MetricsQueryService.class);
    private final SystemScopeService scopeService = mock(SystemScopeService.class);

    @org.junit.jupiter.api.BeforeEach
    void defaultBoundaryRefusesZeroGrant() { grant(); }

    @Test
    void anOmittedSystemKeyReadsTheWholeAuthorizedRangeAndEchoesIt() {
        grant(GRANTED_A, GRANTED_B);
        when(service.queryGoverned(any(MetricQuery.class)))
                .thenAnswer(invocation -> MetricQueryResult.noData(invocation.getArgument(0), "test"));

        ApiResponse<MetricQueryResult> response = query(Map.of());

        assertThat(response.getCode()).isZero();
        MetricQuery issued = captureSingleQuery();
        assertThat(issued.grantedSystemKeys()).containsExactly(GRANTED_A, GRANTED_B);
        assertThat(issued.systemKey()).isNull();
        assertThat(response.getMeta()).containsEntry("applied_systems", List.of(GRANTED_A, GRANTED_B));
    }

    @Test
    void anExplicitGrantedKeyNarrowsTheRangeAndIsEchoed() {
        grant(GRANTED_A, GRANTED_B);
        when(service.queryGoverned(any(MetricQuery.class)))
                .thenAnswer(invocation -> MetricQueryResult.noData(invocation.getArgument(0), "test"));

        ApiResponse<MetricQueryResult> response = query(Map.of("systemKey", GRANTED_B));

        MetricQuery issued = captureSingleQuery();
        assertThat(issued.systemKey()).isEqualTo(GRANTED_B);
        assertThat(issued.grantedSystemKeys()).containsExactly(GRANTED_B);
        assertThat(issued.readableSystemKeys()).containsExactly(GRANTED_B);
        assertThat(response.getMeta()).containsEntry("applied_systems", List.of(GRANTED_B));
    }

    @Test
    void anExplicitSystemKeyOutsideTheGrantIsARealRefusalAndNeverAQuery() {
        grant(GRANTED_A);

        assertThatThrownBy(() -> query(Map.of("systemKey", UNGRANTED)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("SYSTEM_SCOPE_FORBIDDEN");

        verifyNoInteractions(service);
    }

    @Test
    void anAccountWithoutAnyGrantReadsNothingInsteadOfEverySystem() {
        assertThatThrownBy(() -> query(Map.of())).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(service);
    }

    @Test
    void everyBatchItemIsScopedToTheAuthorizedRangeAndTheRangeIsEchoed() {
        grant(GRANTED_A, GRANTED_B);
        Map<String, MetricQuery> issued = new LinkedHashMap<>();
        when(service.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            issued.putAll(queries);
            return Map.of();
        });

        ApiResponse<Map<String, MetricQueryResult>> response = controller().queryBatch(
                new MetricBatchQueryRequest(List.of("RUN-005", "RUN-002"),
                        TO.minusSeconds(600), TO, "5m"), null);

        assertThat(issued).hasSize(2);
        assertThat(issued.values()).allSatisfy(query -> {
            assertThat(query.grantedSystemKeys()).containsExactly(GRANTED_A, GRANTED_B);
            assertThat(query.readableSystemKeys()).containsExactly(GRANTED_A, GRANTED_B);
        });
        assertThat(response.getMeta()).containsEntry("applied_systems", List.of(GRANTED_A, GRANTED_B));
    }

    @Test
    void aBatchWithoutAnyGrantNeverReachesTheQueryService() {
        assertThatThrownBy(() -> controller().queryBatch(
                new MetricBatchQueryRequest(List.of("RUN-005"), TO.minusSeconds(600), TO, "5m"), null))
                .isInstanceOf(AccessDeniedException.class);
        verify(service, never()).queryGovernedBatch(anyMap());
    }

    private ApiResponse<MetricQueryResult> query(Map<String, String> parameters) {
        return controller().queryGoverned("RUN-005", null, TO.minusSeconds(600), TO, "5m",
                parameters, null);
    }

    @Test
    void anExplicitBatchSystemNarrowsEveryMetricAndItsReceipt() {
        grant(GRANTED_A, GRANTED_B);
        Map<String,MetricQuery> issued=new LinkedHashMap<>();
        when(service.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            issued.putAll(invocation.getArgument(0)); return Map.of();
        });
        var response=controller().queryBatch(new MetricBatchQueryRequest(List.of("RUN-005","RUN-002"),
                TO.minusSeconds(600),TO,"5m",GRANTED_B),null);
        assertThat(issued.values()).hasSize(2).allSatisfy(q -> {
            assertThat(q.systemKey()).isEqualTo(GRANTED_B);
            assertThat(q.readableSystemKeys()).containsExactly(GRANTED_B);
        });
        assertThat(response.getMeta()).containsEntry("applied_systems",List.of(GRANTED_B));
    }

    private MetricQuery captureSingleQuery() {
        ArgumentCaptor<MetricQuery> captor = ArgumentCaptor.forClass(MetricQuery.class);
        verify(service).queryGoverned(captor.capture());
        return captor.getValue();
    }

    private void grant(String... systemKeys) {
        // The cast selects the CurrentUserPrincipal overload; an untyped any() would be ambiguous
        // against the AuthUser overload and would also keep matching the null principal this
        // fixture hands to the controller.
        com.observability.security.ScopeBoundaryFixture.grant(scopeService, systemKeys);
    }

    private MetricsQueryController controller() {
        return new MetricsQueryController(
                service, new BackendMetricCatalog(), Clock.fixed(TO, ZoneOffset.UTC),
                Duration.ofMinutes(1), scopeService);
    }
}
