package com.observability.controller;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.observability.dto.ApiResponse;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.ObsMetricRejection;
import com.observability.metrics.ObsMetricRejectionRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemScopeService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The rejection ledger is a read path like the logs and the metrics: it needs its own method-level
 * authority on top of the chain matcher (invariant I-10), and it may only return the rows of the
 * systems the caller is granted (ruling R-41, invariant I-14). Rejection records exist precisely so a
 * silent drop can be explained later, so hiding another system's rejections is the leak to test for.
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricRejectionLedgerSystemScopeTest {

    private static final String GRANTED_A = "mbank-demo";
    private static final String GRANTED_B = "openjiuwen-core";
    private static final String UNGRANTED = "ghost-tenant";

    @Autowired
    private ObsMetricRejectionRepository repository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private final SystemScopeService scopeService = mock(SystemScopeService.class);

    @BeforeEach
    void seedOneRejectionPerSystem() {
        assertThat(repository.count()).isZero();
        for (String systemKey : List.of(GRANTED_A, GRANTED_B, UNGRANTED)) {
            repository.saveAndFlush(rejection(systemKey, "openjiuwen.future.customer_payload"));
        }
        assertThat(repository.count()).isEqualTo(3);
    }

    @Test
    void anOmittedSystemKeyReadsEveryGrantedSystemAndEchoesTheRange() {
        grant(GRANTED_A, GRANTED_B);

        Map<String, Object> data = list(null);

        assertThat(systems(data)).containsExactlyInAnyOrder(GRANTED_A, GRANTED_B);
        assertThat(data.get("applied_systems")).isEqualTo(List.of(GRANTED_A, GRANTED_B));
    }

    @Test
    void aPartialGrantNeverRevealsTheUngantedSystemRejections() {
        grant(GRANTED_B);

        Map<String, Object> data = list(null);

        assertThat(systems(data)).containsExactly(GRANTED_B);
        assertThat(data.get("applied_systems")).isEqualTo(List.of(GRANTED_B));
    }

    @Test
    void anExplicitSystemKeyNarrowsTheRange() {
        grant(GRANTED_A, GRANTED_B);

        Map<String, Object> data = list(GRANTED_A);

        assertThat(systems(data)).containsExactly(GRANTED_A);
        assertThat(data.get("applied_systems")).isEqualTo(List.of(GRANTED_A));
    }

    @Test
    void anExplicitSystemKeyOutsideTheGrantIsRefusedRatherThanWidening() {
        grant(GRANTED_A);

        assertThatThrownBy(() -> list(UNGRANTED))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("not granted");
    }

    @Test
    void anAccountWithoutAnyGrantSeesAnEmptyLedgerAndTriggersNoQuery() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        Map<String, Object> data = list(null);

        assertThat(data.get("rows")).isEqualTo(List.of());
        assertThat(data.get("applied_systems")).isEqualTo(List.of());
        assertThat(statistics.getPrepareStatementCount()).isZero();
    }

    @Test
    void theLedgerHandlerCarriesItsOwnMethodLevelAuthority() throws Exception {
        Method handler = listHandler();
        PreAuthorize guard = handler.getAnnotation(PreAuthorize.class);

        assertThat(guard)
                .as("I-10: the chain matcher alone is not enough for an authorized read")
                .isNotNull();
        assertThat(guard.value())
                .isEqualTo("hasAuthority('" + PermissionCodes.OBS_ADMIN_DIAGNOSTICS + "')");
        assertThat(PermissionCodes.isKnown(PermissionCodes.OBS_ADMIN_DIAGNOSTICS)).isTrue();
    }

    @Test
    void noUnscopedLedgerFinderIsLeftOnTheRepository() {
        List<String> unscoped = java.util.Arrays.stream(ObsMetricRejectionRepository.class.getDeclaredMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("findBy") && !name.contains("SystemKey"))
                .toList();

        assertThat(unscoped).isEmpty();
    }

    private Map<String, Object> list(String systemKey) {
        MetricRejectionController controller = new MetricRejectionController(
                repository, MetricRejectionLedger.memoryOnly(), scopeService);
        ApiResponse<Map<String, Object>> response = controller.list(systemKey, Instant.EPOCH, null);
        assertThat(response.getCode()).isZero();
        return response.getData();
    }

    @SuppressWarnings("unchecked")
    private static List<String> systems(Map<String, Object> data) {
        List<Map<String, Object>> rows = (List<Map<String, Object>>) data.get("rows");
        return rows.stream().map(row -> String.valueOf(row.get("system_key"))).toList();
    }

    private static Method listHandler() throws NoSuchMethodException {
        return MetricRejectionController.class.getMethod(
                "list", String.class, Instant.class, CurrentUserPrincipal.class);
    }

    private void grant(String... systemKeys) {
        when(scopeService.visibleSystemKeys((CurrentUserPrincipal) any()))
                .thenReturn(Set.of(systemKeys));
    }

    private static ObsMetricRejection rejection(String systemKey, String sourceMetricName) {
        ObsMetricRejection row = new ObsMetricRejection();
        row.setSystemKey(systemKey);
        row.setSourceMetricName(sourceMetricName);
        row.setReason("UNMAPPED");
        row.setDetail("reason=UNMAPPED");
        row.setCountValue(7);
        row.setFirstSeenAt(Instant.parse("2026-09-30T09:00:00Z"));
        row.setLastSeenAt(Instant.parse("2026-09-30T09:59:00Z"));
        row.setSampleHash("0".repeat(64));
        return row;
    }
}
