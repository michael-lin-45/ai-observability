package com.observability.studio;

import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.MetricRejectionLedger;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class LowCodeTraceIngestServiceTest {

    @Test
    void studioTraceSummaryCarriesCanonicalSessionIdentity() {
        assertThat(Arrays.stream(StudioTraceSummary.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList()).contains("sessionId");
    }

    @Test
    void onlyPublishedModeIsProjectedAndContentIsMaskedAtTheProjectorExit() {
        FakeSource source = new FakeSource();
        source.summaries.add(new StudioTraceSummary(1, "debug-trace", 0, "finish", 10L));
        source.summaries.add(new StudioTraceSummary(2, "node-debug-trace", 2, "finish", 15L));
        source.summaries.add(new StudioTraceSummary(3, "published-trace", "session-42", 1, "finish", 20L));
        source.details.put("published-trace", List.of(detail("published-trace", "s-1", null,
                "workflow", "work", 1_700_000_000_000_000L, 1_700_000_000_020_000L,
                "13812345678", "110105199001011234",
                Map.of("card", "6222021234567890", "secret", "sk-testtokenvalue123"))));
        FakeStore store = new FakeStore();

        StudioIngestResult result = service(source, store).readBatch(20);

        assertThat(result.projected()).isEqualTo(1);
        assertThat(result.filteredByMode()).isEqualTo(2);
        assertThat(store.filtered).isEqualTo(2);
        assertThat(store.cursor("studio-a")).isEqualTo(3L);
        assertThat(store.projections).containsOnlyKeys(3L);
        StudioTraceProjection projection = store.projections.get(3L);
        assertThat(projection.sessionId()).isEqualTo("session-42");
        assertThat(projection.durationMetricEligible()).isTrue();
        assertThat(projection.spans().get(0).durationMillis()).isEqualTo(20L);
        String safe = projection.spans().get(0).toString();
        assertThat(safe).doesNotContain("13812345678", "110105199001011234", "6222021234567890",
                "sk-testtokenvalue123");
        assertThat(safe).contains("138****5678", "110***********1234", "6222 **** **** 7890",
                "[REDACTED_KEY]");
    }

    @Test
    void producerAndSpaceIdForDifferentSystemsAreQuarantinedBeforeDetailRead() {
        FakeSource source = new FakeSource();
        source.summaries.add(new StudioTraceSummary(
                1, "conflicting-trace", "session-1", 1, "finish", 20L, "studio-producer-a", "SYSTEM-B"));
        source.details.put("conflicting-trace", List.of(detail("conflicting-trace", "s-1", null,
                "workflow", "work", 1_700_000_000_000_000L, 1_700_000_000_020_000L,
                "safe", "safe", Map.of())));
        FakeStore store = new FakeStore();
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();

        StudioIngestResult result = service(source, store, resolver(), ledger).readBatch(10);

        assertThat(result.projected()).isZero();
        assertThat(result.quarantined()).isEqualTo(1);
        assertThat(source.detailReads).isZero();
        assertThat(store.cursor("studio-a")).isZero();
        assertThat(store.projections).isEmpty();
        assertThat(store.quarantines).containsEntry(1L, "CONFLICTING_SYSTEM_IDENTITY");
        assertThat(ledger.pendingCount("UNKNOWN", "studio.source_identity", "CONFLICTING_SYSTEM_IDENTITY"))
                .isEqualTo(1);
    }

    @Test
    void matchingProducerAndSpaceIdResolveToOneSystemAndUnknownSpaceDoesNotGuess() {
        FakeSource source = new FakeSource();
        source.summaries.add(new StudioTraceSummary(
                1, "matched-trace", "session-1", 1, "finish", 20L, "studio-producer-a", "SYSTEM-A"));
        source.summaries.add(new StudioTraceSummary(
                2, "unknown-trace", "session-2", 1, "finish", 20L, null, "space-unknown"));
        source.details.put("matched-trace", List.of(detail("matched-trace", "s-1", null,
                "workflow", "work", 1_700_000_000_000_000L, 1_700_000_000_020_000L,
                "safe", "safe", Map.of())));
        source.details.put("unknown-trace", List.of(detail("unknown-trace", "s-2", null,
                "workflow", "work", 1_700_000_000_000_000L, 1_700_000_000_020_000L,
                "safe", "safe", Map.of())));
        FakeStore store = new FakeStore();
        MetricRejectionLedger ledger = MetricRejectionLedger.memoryOnly();

        StudioIngestResult result = service(source, store, resolver(), ledger).readBatch(10);

        assertThat(result.projected()).isEqualTo(2);
        assertThat(store.projections.get(1L).systemKey()).isEqualTo("bank-a");
        assertThat(store.projections.get(1L).producer()).isEqualTo("studio-producer-a");
        assertThat(store.projections.get(2L).systemKey()).isEqualTo("UNKNOWN");
        assertThat(ledger.pendingCount("UNKNOWN", "studio.source_identity", "UNREGISTERED_SYSTEM"))
                .isEqualTo(1);
    }

    @Test
    void missingDetailQuarantinesWithoutAdvancingThenRetriesAtomically() {
        FakeSource source = new FakeSource();
        source.summaries.add(new StudioTraceSummary(1, "trace-1", 1, "finish", 10L));
        FakeStore store = new FakeStore();
        LowCodeTraceIngestService service = service(source, store);

        StudioIngestResult first = service.readBatch(10);
        assertThat(first.quarantined()).isEqualTo(1);
        assertThat(store.cursor("studio-a")).isZero();
        assertThat(store.projections).isEmpty();
        assertThat(store.quarantines).containsEntry(1L, "MISSING_TRACE_DETAIL");

        source.details.put("trace-1", List.of(detail("trace-1", "s-1", null, "workflow", "work",
                1_700_000_000_000_000L, 1_700_000_000_010_000L, "safe", "safe", Map.of())));
        StudioIngestResult retry = service(source, store).readBatch(10);
        assertThat(retry.projected()).isEqualTo(1);
        assertThat(store.cursor("studio-a")).isEqualTo(1L);
        assertThat(store.projections).containsOnlyKeys(1L);
    }

    @Test
    void schemaDriftStopsBeforeReadingAnyRows() {
        FakeSource source = new FakeSource();
        source.fingerprint = "changed-schema";
        source.summaries.add(new StudioTraceSummary(1, "trace-1", 1, "finish", 10L));
        FakeStore store = new FakeStore();

        StudioIngestResult result = service(source, store).readBatch(10);

        assertThat(result.schemaDrift()).isTrue();
        assertThat(result.reason()).isEqualTo("SOURCE_SCHEMA_DRIFT");
        assertThat(source.summaryReads).isZero();
        assertThat(store.cursor("studio-a")).isZero();
    }

    @Test
    void parentLoopAndNegativeDurationArePreservedWithoutInventingEdges() {
        FakeSource source = new FakeSource();
        source.summaries.add(new StudioTraceSummary(1, "trace-1", 1, "running", 5L));
        source.details.put("trace-1", List.of(
                detail("trace-1", "parent", null, "workflow", "workflow", 5_000_000L, 4_000_000L,
                        "safe", "safe", Map.of("source", "branch-a")),
                detail("trace-1", "loop-child", "parent", "loop", "loop step", 5_000_000L, 8_000_000L,
                        "safe", "safe", Map.of("component_type", "loop", "loop_id", "loop-9",
                                "loop_index", 2, "source", "branch-a"))));
        FakeStore store = new FakeStore();

        service(source, store).readBatch(10);

        StudioTraceProjection projection = store.projections.get(1L);
        assertThat(projection.successEligible()).isFalse();
        assertThat(projection.failureEligible()).isFalse();
        assertThat(projection.durationMetricEligible()).isFalse();
        assertThat(projection.spans().get(0).durationMillis()).isEqualTo(-1_000L);
        assertThat(projection.spans().get(1).parentSpanId()).isEqualTo("parent");
        assertThat(projection.topology().nodes()).extracting(StudioTopologyNode::loopId)
                .containsExactly(null, "loop-9");
        assertThat(projection.topology().nodes().get(0).semanticSpanKind()).isEqualTo("WORKFLOW");
        assertThat(projection.topology().nodes().get(1).semanticSpanKind()).isEqualTo("CONTROL_FLOW");
        assertThat(projection.topology().nodes().get(1).componentType()).isEqualTo("loop");
        assertThat(projection.topology().nodes().get(1).source()).isEqualTo("branch-a");
        assertThat(projection.topology().nodes().get(1).loopIndex()).isEqualTo(2);
        assertThat(projection.topology().edges()).containsExactly(new StudioTopologyEdge("parent", "loop-child"));
        assertThat(projection.topology().edges()).hasSize(1);
    }

    @Test
    void interruptedAndInFlightStatusesNeverEnterTerminalDenominatorsOrDurations() {
        FakeSource source = new FakeSource();
        List<String> statuses = List.of("interrupted", "start", "running");
        for (int index = 0; index < statuses.size(); index++) {
            String traceId = "trace-" + index;
            source.summaries.add(new StudioTraceSummary(index + 1L, traceId, 1, statuses.get(index), 500L));
            source.details.put(traceId, List.of(detail(traceId, "s-" + index, null, "workflow", "work",
                    1_700_000_000_000_000L, 1_700_000_000_500_000L, "safe", "safe", Map.of())));
        }
        FakeStore store = new FakeStore();

        StudioIngestResult result = service(source, store).readBatch(10);

        assertThat(result.projected()).isEqualTo(3);
        assertThat(store.projections.values()).allSatisfy(projection -> {
            assertThat(projection.successEligible()).isFalse();
            assertThat(projection.failureEligible()).isFalse();
            assertThat(projection.durationMetricEligible()).isFalse();
        });
        assertThat(store.projections.values()).extracting(StudioTraceProjection::status)
                .containsExactlyElementsOf(statuses);
    }

    @Test
    void restartAndRepeatedWindowRemainIdempotent() {
        FakeSource source = new FakeSource();
        source.summaries.add(new StudioTraceSummary(1, "trace-1", 1, "finish", 10L));
        source.details.put("trace-1", List.of(detail("trace-1", "s-1", null, "llm_call", "llm",
                1_700_000_000_000_000L, 1_700_000_000_010_000L, "safe", "safe", Map.of())));
        FakeStore store = new FakeStore();

        assertThat(service(source, store).readBatch(10).projected()).isEqualTo(1);
        assertThat(service(source, store).readBatch(10).projected()).isZero();
        assertThat(store.projections).hasSize(1);
        assertThat(store.cursor("studio-a")).isEqualTo(1L);
    }

    private static LowCodeTraceIngestService service(FakeSource source, FakeStore store) {
        return new LowCodeTraceIngestService("studio-a", "schema-v1", source, store);
    }

    private static LowCodeTraceIngestService service(
            FakeSource source, FakeStore store, SystemResolver resolver, MetricRejectionLedger ledger) {
        return new LowCodeTraceIngestService("studio-a", "schema-v1", source, store,
                resolver, ledger);
    }

    private static SystemResolver resolver() {
        List<RegisteredSystem> systems = List.of(
                new RegisteredSystem("bank-a", "legacy-default-v1", Set.of(), "demo", "ACTIVE", "SYSTEM-A"),
                new RegisteredSystem("bank-b", "legacy-default-v1", Set.of(), "prod", "ACTIVE", "SYSTEM-B"));
        SystemDirectory directory = new SystemDirectory() {
            @Override public List<RegisteredSystem> systems() { return systems; }
            @Override public Optional<String> systemKeyForProducer(String producer) {
                return "studio-producer-a".equals(producer)
                        ? Optional.of("bank-a") : Optional.empty();
            }
        };
        return new SystemResolver(directory);
    }

    private static StudioTraceDetail detail(String traceId, String spanId, String parentSpanId,
                                            String spanType, String spanName, long startMicros, long endMicros,
                                            String input, String output, Map<String, Object> attributes) {
        return new StudioTraceDetail(traceId, spanId, parentSpanId, spanType, spanName,
                startMicros, endMicros, "0", input, output, attributes);
    }

    private static final class FakeSource implements StudioTraceSource {
        private String fingerprint = "schema-v1";
        private int summaryReads;
        private int detailReads;
        private final List<StudioTraceSummary> summaries = new ArrayList<>();
        private final Map<String, List<StudioTraceDetail>> details = new HashMap<>();

        @Override public String schemaFingerprint(String sourceInstance) { return fingerprint; }
        @Override public List<StudioTraceSummary> readSummariesAfter(String sourceInstance, long afterId, int limit) {
            summaryReads++;
            return summaries.stream().filter(row -> row.sourceRowId() > afterId).limit(limit).toList();
        }
        @Override public List<StudioTraceDetail> readDetails(String sourceInstance, String traceId) {
            detailReads++;
            return details.getOrDefault(traceId, List.of());
        }
    }

    private static final class FakeStore implements StudioProjectionStore {
        private final Map<String, Long> cursors = new HashMap<>();
        private final Map<Long, StudioTraceProjection> projections = new LinkedHashMap<>();
        private final Map<Long, String> quarantines = new HashMap<>();
        private int filtered;

        @Override public long cursor(String sourceInstance) { return cursors.getOrDefault(sourceInstance, 0L); }
        @Override public void projectAndAdvance(String sourceInstance, long sourceRowId,
                                                StudioTraceProjection projection) {
            projections.putIfAbsent(sourceRowId, projection);
            cursors.merge(sourceInstance, sourceRowId, Math::max);
        }
        @Override public void skipAndAdvance(String sourceInstance, long sourceRowId) {
            filtered++;
            cursors.merge(sourceInstance, sourceRowId, Math::max);
        }
        @Override public void quarantine(String sourceInstance, long sourceRowId, String traceId, String reason) {
            quarantines.putIfAbsent(sourceRowId, reason);
        }
    }
}
