package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HistoryDirectWindowTest {
    private static final Instant START = Instant.parse("2024-02-01T23:55:00Z");
    private static final Instant LIMIT = START.plus(Duration.ofDays(31));
    private static final Instant OVER = LIMIT.plusSeconds(300);
    private static final List<String> IDS = List.of("REL-016", "RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-001");
    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final MetricFactRepository facts = mock(MetricFactRepository.class);
    private final OnlineMetricLedger online = mock(OnlineMetricLedger.class);
    private FixedBatchQuery port;

    @BeforeEach
    void setUp(@TempDir Path dir) throws Exception {
        // Cover even the extra bucket so an uncovered manifest cannot mask a premature offline read.
        var batch = new FixedBatchQuery.Batch("sys-b", "r1", catalog.catalogVersion(), catalog.contentSha256(),
                START, OVER, OVER, OVER, Map.of(), List.of(), List.of());
        var file = dir.resolve("manifest.json").toFile();
        var mapper = new ObjectMapper().findAndRegisterModules();
        mapper.writeValue(file, List.of(batch));
        port = new FixedBatchQuery(facts, catalog, mapper, file.getPath());
        when(online.system()).thenReturn("sys-a");
        ReflectionTestUtils.setField(port, "online", online);
    }

    private MetricQuery query(String id, String system, Instant end) {
        return catalog.governQuery(id, null, START, end, "5m", Map.of()).withGrantedSystemKeys(List.of(system));
    }

    private void noReads() {
        verify(online, never()).read(anyList(), any());
        verifyNoInteractions(facts);
    }

    @Test
    void exactLimitRoutesToBothStoresEvenForOldLeapMonth() {
        var queries = IDS.stream().map(id -> query(id, "sys-a", LIMIT)).toList();
        assertTrue(queries.stream().allMatch(port::supports));
        port.queryAll(queries);
        verify(online).read(queries, catalog);
        port.query(query("REL-016", "sys-b", LIMIT));
        verify(facts).findBySystemKeyAndMetricIdInAndWindowEndGreaterThanAndWindowEndLessThanEqualOrderByWindowEndAsc(
                "sys-b", FixedBatchQuery.RAW, START, OVER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"sys-a", "sys-b"})
    void oneExtraBucketRejectedForEverySingleMetricAndWholeBatch(String system) {
        var queries = IDS.stream().map(id -> query(id, system, OVER)).toList();
        for (var q : queries) {
            assertTrue(port.supports(q), q.metricId());
            assertThrows(IllegalArgumentException.class, () -> port.query(q), q.metricId());
        }
        assertThrows(IllegalArgumentException.class, () -> port.queryAll(queries));
        noReads();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sys-a", "sys-b"})
    void badTailPreventsLoadingLegalHead(String system) {
        var first = query("REL-016", system, LIMIT);
        var last = query("RUN-012", system, OVER);
        assertThrows(IllegalArgumentException.class, () -> port.queryAll(List.of(first, last)));
        noReads();
    }

    @Test
    void crossDomainBatchCannotReadBeforeAllWindowsPass() {
        var first = query("REL-016", "sys-a", LIMIT);
        var last = query("RUN-011", "sys-b", OVER);
        assertThrows(IllegalArgumentException.class, () -> port.queryAll(List.of(first, last)));
        noReads();
    }

    @Test
    void unresolvedOrForbiddenScopeWinsEvenAfterAnOversizedHead() {
        var first = query("REL-016", "sys-a", OVER);
        var unresolved = catalog.governQuery("RUN-011", null, START, OVER, "5m", Map.of());
        var forbidden = query("RUN-012", "sys-b", OVER).withSystemKey("sys-a");
        for (var denied : List.of(unresolved, forbidden)) {
            assertThrows(AccessDeniedException.class, () -> port.query(denied));
            assertThrows(AccessDeniedException.class, () -> port.queryAll(List.of(first, denied)));
        }
        noReads();
    }

    @Test
    void standardNinetyDayTrendStaysOutsideExactRoute() {
        var end = START.plus(Duration.ofDays(90));
        for (String window : List.of("1h", "1d")) {
            var trend = catalog.governQuery("REL-016", null, START, end, window, Map.of())
                    .withGrantedSystemKeys(List.of("sys-b"));
            assertFalse(port.supports(trend));
            assertEquals(MetricDataStatus.WAITING_SOURCE, port.query(trend).status());
        }
        noReads();
    }
}
