package com.observability.metrics;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static com.observability.metrics.NativeRunCohortQuery.TechnicalOutcome.CANCELLED;
import static com.observability.metrics.NativeRunCohortQuery.TechnicalOutcome.FAILURE;
import static com.observability.metrics.NativeRunCohortQuery.TechnicalOutcome.SUCCESS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeRunCohortQueryTest {
    private static final Instant FROM = Instant.parse("2026-12-01T21:10:00Z");
    private static final Instant TO = FROM.plusSeconds(600);
    private static final Instant AS_OF = TO.plusSeconds(70);
    private static final Clock CLOCK = Clock.fixed(AS_OF, ZoneOffset.UTC);
    private static final String BANK = "mbank-demo";
    private static final String OWNER = "mobile-ai-bank-agent";
    private static final NativeRunCohortQuery.Run FIRST = run("admission-1");
    private static final NativeRunCohortQuery.Run SECOND = run("admission-2");
    private static final MetricQuery QUERY = new MetricQuery("AGT-002", "ai.agent.run.success.rate",
            FROM, TO, "5m", Map.of(), BANK, List.of(BANK));

    @Test
    void lateSuccessBelongsToItsAdmissionBucketAndExactDuplicateIsIdempotent() {
        var start = admission(FIRST, 300);
        var late = terminal(FIRST, 610, SUCCESS);
        var value = result(2, List.of(start, start, admission(SECOND, 301)),
                List.of(late, late, terminal(SECOND, 360, CANCELLED)));
        assertEquals(MetricDataStatus.FRESH, value.status());
        assertEquals(List.of(FROM.plusSeconds(300), TO),
                value.points().stream().map(MetricPoint::timestamp).toList());
        assertEquals(List.of(1.0, 0.0), value.points().stream().map(MetricPoint::value).toList());
        assertEquals(List.of(1.0, 1.0), value.points().stream().map(MetricPoint::count).toList());
    }

    @Test
    void technicalFailureSuppliesARealZeroAndVerifiedEmptyRosterSuppliesNoData() {
        var failed = result(1, List.of(admission(FIRST, 41)), List.of(terminal(FIRST, 42, FAILURE)));
        assertEquals(0.0, failed.points().get(0).value());
        assertEquals(MetricDataStatus.NO_DATA, result(0, List.of(), List.of()).status());
    }

    @Test
    void absentCoverageOrEvidenceNeverMakesAPoint() {
        var started = admission(FIRST, 41);
        assertWaiting(new NativeRunCohortQuery(null, CLOCK).query(QUERY));
        assertWaiting(result(1, List.of(started), List.of()));
        assertWaiting(result(2, List.of(started), List.of(terminal(FIRST, 50, SUCCESS))));
    }

    @Test
    void crossOwnerAndConflictingTerminalsCannotCompleteTheCohort() {
        var started = admission(FIRST, 70);
        var otherOwner = new NativeRunCohortQuery.Run(BANK, "other-agent", "session", "admission-1");
        assertWaiting(result(1, List.of(started), List.of(terminal(otherOwner, 90, SUCCESS))));
        assertWaiting(result(1, List.of(started),
                List.of(terminal(FIRST, 90, SUCCESS), terminal(FIRST, 91, FAILURE))));
        assertWaiting(result(1, List.of(started), List.of(terminal(FIRST, 69, SUCCESS))));
    }

    @Test
    void countsDistinctInferenceTurnsAndRequiresProviderClassificationCoverage() {
        var query = new MetricQuery("RUN-016", "ai.agent.context.limit.failure.rate",
                FROM, TO, "5m", Map.of(), BANK, List.of(BANK));
        var third = run("non-model");
        var starts = List.of(admission(FIRST, 1), admission(SECOND, 2), admission(third, 3));
        var explicit = new NativeRunCohortQuery.Terminal(FIRST, FROM.plusSeconds(20), FAILURE,
                NativeRunCohortQuery.Inference.CONTEXT_LIMIT_FAILURE);
        var otherFailure = new NativeRunCohortQuery.Terminal(SECOND, FROM.plusSeconds(21), FAILURE,
                NativeRunCohortQuery.Inference.ENTERED);
        var knownNoInference = new NativeRunCohortQuery.Terminal(third, FROM.plusSeconds(22), SUCCESS,
                NativeRunCohortQuery.Inference.NOT_ENTERED);
        var source = new NativeRunCohortQuery((system, owner, from, to) -> Optional.of(
                new NativeRunCohortQuery.Snapshot(system, owner, from, to, AS_OF, 3, starts,
                        List.of(explicit, otherFailure, knownNoInference))), CLOCK);
        var point = source.query(query).points().get(0);
        assertEquals(2.0, point.count());
        assertEquals(1.0, point.sum());
        assertEquals(0.5, point.value());
        var oldSource = new NativeRunCohortQuery((system, owner, from, to) -> Optional.of(
                new NativeRunCohortQuery.Snapshot(system, owner, from, to, AS_OF, 3, starts,
                        List.of(terminal(FIRST, 20, FAILURE), otherFailure, knownNoInference))), CLOCK);
        assertWaiting(oldSource.query(query));
    }

    @Test
    void nativeQueryRejectsUnprovedDimensionWithoutReadingSource() {
        var filtered = new MetricQuery("AGT-002", "ai.agent.run.success.rate", FROM, TO,
                "5m", Map.of("producer_id", "other-agent"), BANK, List.of(BANK));
        var port = new NativeRunCohortQuery((system, owner, from, to) -> {
            throw new AssertionError("unrecognized producer filter reached the proof source");
        }, CLOCK);
        assertWaiting(port.query(filtered));
    }

    @Test
    void run016DeclaresOnlyItsVerifiedProducerFilterAndPreservesBothStacksAggregate() {
        var catalog = new BackendMetricCatalog();
        assertEquals(Set.of("producer_id"), catalog.describe("RUN-016").allowedTags());
        for (String unproved : List.of("model", "context_window", "session_length")) {
            assertThrows(IllegalArgumentException.class,
                    () -> catalog.governQuery("RUN-016", null, FROM, TO, "5m", Map.of(unproved, "example")));
        }

        var owners = Map.of(BANK, OWNER, "mobile-bank-jiuwen-java", "mobile-bank-jiuwen-java-workflow");
        owners.forEach((system, owner) -> {
            var runs = IntStream.rangeClosed(1, 5)
                    .mapToObj(index -> new NativeRunCohortQuery.Run(system, owner, "session", "admission-" + index))
                    .toList();
            var starts = runs.stream().map(run -> admission(run, 1)).toList();
            var terminals = runs.stream().map(run -> {
                boolean contextFailure = run.equals(runs.get(0));
                return new NativeRunCohortQuery.Terminal(run, FROM.plusSeconds(20),
                        contextFailure ? FAILURE : SUCCESS, contextFailure
                                ? NativeRunCohortQuery.Inference.CONTEXT_LIMIT_FAILURE : NativeRunCohortQuery.Inference.ENTERED);
            }).toList();
            var reads = new AtomicInteger();
            var port = new NativeRunCohortQuery((requestedSystem, requestedOwner, from, to) -> {
                assertEquals(system, requestedSystem);
                assertEquals(owner, requestedOwner);
                reads.incrementAndGet();
                return Optional.of(new NativeRunCohortQuery.Snapshot(system, owner, from, to, AS_OF, 5, starts, terminals));
            }, CLOCK);

            var aggregate = port.query(run016Query(catalog, system, Map.of()));
            var filtered = port.query(run016Query(catalog, system, Map.of("producer_id", owner)));
            assertEquals(MetricDataStatus.FRESH, aggregate.status());
            assertEquals(aggregate, filtered);
            var point = aggregate.points().get(0);
            assertEquals(5.0, point.count());
            assertEquals(1.0, point.sum());
            assertEquals(0.2, point.value());
            assertEquals(Map.of("producer_id", owner), point.tags());
            assertWaiting(port.query(run016Query(catalog, system, Map.of("producer_id", "other-owner"))));
            assertEquals(2, reads.get());
        });
    }

    private static MetricQuery run016Query(BackendMetricCatalog catalog, String system, Map<String, String> tags) {
        return catalog.governQuery("RUN-016", null, FROM, TO, "5m", tags)
                .withSystemKey(system).withGrantedSystemKeys(List.of(system));
    }

    private static MetricQueryResult result(int admitted, List<NativeRunCohortQuery.Admission> starts,
                                            List<NativeRunCohortQuery.Terminal> ends) {
        return new NativeRunCohortQuery((system, owner, from, to) -> Optional.of(
                new NativeRunCohortQuery.Snapshot(system, owner, from, to, AS_OF, admitted, starts, ends)),
                CLOCK).query(QUERY);
    }

    private static NativeRunCohortQuery.Run run(String id) {
        return new NativeRunCohortQuery.Run(BANK, OWNER, "session", id);
    }

    private static NativeRunCohortQuery.Admission admission(NativeRunCohortQuery.Run run, long second) {
        return new NativeRunCohortQuery.Admission(run, FROM.plusSeconds(second));
    }

    private static NativeRunCohortQuery.Terminal terminal(
            NativeRunCohortQuery.Run run, long second, NativeRunCohortQuery.TechnicalOutcome outcome) {
        return new NativeRunCohortQuery.Terminal(run, FROM.plusSeconds(second), outcome);
    }

    private static void assertWaiting(MetricQueryResult result) {
        assertEquals(MetricDataStatus.WAITING_SOURCE, result.status());
        assertTrue(result.points().isEmpty());
    }
}
