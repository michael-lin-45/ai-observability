package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.SessionTurnRepository;
import com.observability.security.IngestServicePrincipal;
import com.observability.session.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real H2/persistence contexts, not mocked persistence exceptions or precomputed facts. */
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false", "logging.level.org.hibernate.SQL=OFF"})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({IngestDatabaseContractTest.Config.class, SystemResolver.class, GraphTopologyIngestService.class,
        GraphRunIngestService.class, GraphTopologyDefinitionSink.class, SessionEventIngestService.class, SessionMaterializer.class})
class IngestDatabaseContractTest {
    @TestConfiguration
    static class Config {
        @Bean ObjectMapper mapper() { return new ObjectMapper(); }
        @Bean SystemDirectory directory() {
            SystemDirectory directory = mock(SystemDirectory.class);
            when(directory.systems()).thenReturn(List.of(
                    new RegisteredSystem("dify", "dify", Set.of(), null, "ACTIVE")));
            when(directory.systemKeyForProducer("db-contract")).thenReturn(java.util.Optional.of("mbank-demo"));
            return directory;
        }
    }
    @Autowired GraphTopologyIngestService topology;
    @Autowired GraphRunIngestService runs;
    @Autowired GraphRunExecutionRepository executions;
    @Autowired SessionEventIngestService sessions;
    @Autowired SessionTurnRepository turns;
    @Autowired ObjectMapper mapper;
    @Autowired GraphTopologyDefinitionSink definitionSink;
    @Autowired com.observability.repository.SpanRepository spans;
    @Autowired com.observability.repository.SessionRepository sessionRows;
    @SpyBean SessionFactEventRepository facts;
    @SpyBean GraphTopologyRepository topologies;
    @jakarta.persistence.PersistenceContext jakarta.persistence.EntityManager entityManager;
    private final IngestServicePrincipal principal = new IngestServicePrincipal("telemetry-ingest", Set.of("dify"));

    @Test
    void twoDifferentSequencesCannotBothAckAndLoseOneTurn() throws Exception {
        String sid = "different-sequences";
        sessions.ingest(event(sid, "seed", 1));
        CountDownLatch firstSnapshot = new CountDownLatch(1);
        CountDownLatch secondCommitted = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger();
        doAnswer(call -> {
            Object snapshot = entityManager.createQuery("select f from SessionFactEvent f where f.systemKey = :system and f.producer = :producer and f.sessionId = :sid order by f.sequenceNo", SessionFactEvent.class)
                    .setParameter("system", call.getArgument(0)).setParameter("producer", call.getArgument(1))
                    .setParameter("sid", call.getArgument(2)).getResultList();
            if (reads.incrementAndGet() == 1) {
                firstSnapshot.countDown();
                // Old implementation lets T2 commit a different partial snapshot. With the
                // database lock T2 cannot enter until T1 commits; the timeout releases T1.
                secondCommitted.await(1, TimeUnit.SECONDS);
            }
            return snapshot;
        }).when(facts).findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(anyString(), eq("db-contract"), eq(sid));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<SessionEventIngestResult> left = pool.submit(() -> sessions.ingest(event(sid, "left", 2)));
            assertThat(firstSnapshot.await(5, TimeUnit.SECONDS)).isTrue();
            Future<SessionEventIngestResult> right = pool.submit(() -> {
                try { return sessions.ingest(event(sid, "right", 3)); }
                finally { secondCommitted.countDown(); }
            });
            assertThat(left.get(15, TimeUnit.SECONDS).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
            assertThat(right.get(15, TimeUnit.SECONDS).outcome()).isEqualTo(SessionEventIngestOutcome.ACCEPTED);
            assertThat(facts.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc("mbank-demo", "db-contract", sid))
                    .hasSize(3);
            assertThat(turns.findBySessionIdOrderByTurnNumberAsc(sid)).extracting(row -> row.getTurnId())
                    .containsExactlyInAnyOrder("seed", "left", "right");
        } finally { pool.shutdownNow(); }
    }

    @Test
    void concurrentSameHashPublishesOneRevisionAndReturnsCreatedFalse() throws Exception {
        delayBothRevisionReads("same-hash");
        List<GraphTopologyIngestService.Result> results = race(
                () -> publish("same-hash", "a"), () -> publish("same-hash", "a"));
        assertThat(results).extracting(GraphTopologyIngestService.Result::created)
                .containsExactlyInAnyOrder(true, false);
        assertThat(results).extracting(GraphTopologyIngestService.Result::revision).containsOnly(1L);
    }

    @Test
    void concurrentDifferentDefinitionsAllocateDistinctRevisions() throws Exception {
        delayBothRevisionReads("different-hash");
        assertThat(race(() -> publish("different-hash", "a"), () -> publish("different-hash", "b")))
                .extracting(GraphTopologyIngestService.Result::revision).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void runReplayAndOmittedRowsPreserveOriginalPrimaryKeys() throws Exception {
        var definition = publish("replay", "a");
        submit("replay", definition.contentHash(), List.of(row("a", 0)));
        Long originalId = executions.findBySystemKeyAndRunIdOrderByStepIndexAsc("dify", "replay").get(0).getId();
        submit("replay", definition.contentHash(), List.of(row("a", 0)));
        submit("replay", definition.contentHash(), List.of(row("b", 1)));
        var stored = executions.findBySystemKeyAndRunIdOrderByStepIndexAsc("dify", "replay");
        assertThat(stored).extracting(GraphRunExecution::getExecutionId).containsExactly("a", "b");
        assertThat(stored.get(0).getId()).isEqualTo(originalId);
    }

    @Test
    void concurrentRunIncrementsKeepAllExecutionRows() throws Exception {
        var definition = publish("run-concurrent", "a");
        submit("run-concurrent", definition.contentHash(), List.of(row("seed", 0)));
        race(() -> { submit("run-concurrent", definition.contentHash(), List.of(row("left", 1))); return true; },
                () -> { submit("run-concurrent", definition.contentHash(), List.of(row("right", 2))); return true; });
        assertThat(executions.findBySystemKeyAndRunIdOrderByStepIndexAsc("dify", "run-concurrent"))
                .extracting(GraphRunExecution::getExecutionId).containsExactly("seed", "left", "right");
    }

    @Test
    void firstEverSessionConcurrentSequencesAlsoKeepBothTurns() throws Exception {
        String sid = "first-session-concurrent";
        assertThat(race(() -> sessions.ingest(event(sid, "first", 1)),
                () -> sessions.ingest(event(sid, "second", 2))))
                .extracting(SessionEventIngestResult::outcome).containsOnly(SessionEventIngestOutcome.ACCEPTED);
        assertThat(turns.findBySessionIdOrderByTurnNumberAsc(sid)).extracting(row -> row.getTurnId())
                .containsExactlyInAnyOrder("first", "second");
    }

    @Test
    void freshQueryServiceReadsOversizedDefinitionFromActualDatabaseWithoutArchiveCache() throws Exception {
        String definition = mapper.writeValueAsString(Map.of("graphId", "stored-big", "system", "dify",
                "nodes", List.of(Map.of("id", "a", "label", "x".repeat(8400))), "edges", List.of()));
        String hash = CanonicalJson.sha256Hex(definition);
        definitionSink.save("dify", "stored-big", definition, hash);
        var run = new com.observability.model.SpanEntity();
        run.setTraceId("stored-big-trace"); run.setSpanId("stored-big-root"); run.setSystemKey("dify");
        run.setStartTime(Instant.now()); run.setEndTime(run.getStartTime().plusMillis(1)); run.setDurationMs(1L);
        run.setOperationName("agent.graph.run stored-big"); run.setStatusCode("OK");
        run.setAttributes(mapper.writeValueAsString(Map.of("ai.span.kind", "GRAPH_RUN", "graph.id", "stored-big",
                "graph.definition", GraphDefinitionArchive.PREFIX + hash)));
        spans.saveAndFlush(run);
        // Neither remember() nor lookup() was used. New service/new repository read, not a
        // process-restart claim (the deployed HTTP restart leg is separate).
        var query = new com.observability.service.TraceQueryService(spans, sessionRows, turns,
                mock(com.observability.service.RedisMetricsService.class), mapper);
        org.springframework.test.util.ReflectionTestUtils.setField(query, "graphTopologies", topologies);
        var result = query.findTraceDetailForRead("stored-big-trace",
                new com.observability.security.SystemQueryScope("dify", Set.of("dify"))).detail();
        assertThat(result).isNotNull();
        assertThat(result.getGraphDefinition()).isEqualTo(definition);
        assertThat(result.getCollectedSpans().get(0).getAttributes())
                .containsEntry("graph.definition", definition)
                .containsEntry("graph.definition.ref", GraphDefinitionArchive.PREFIX + hash);
    }

    private void delayBothRevisionReads(String graph) {
        CountDownLatch both = new CountDownLatch(2);
        doAnswer(call -> {
            var rows = entityManager.createQuery("select g from GraphTopology g where g.systemKey = :system and g.graphId = :graph order by g.revision desc", GraphTopology.class)
                    .setParameter("system", "dify").setParameter("graph", graph).setMaxResults(1).getResultList();
            both.countDown(); both.await(1, TimeUnit.SECONDS); return rows.stream().findFirst();
        })
                .when(topologies).findFirstBySystemKeyAndGraphIdOrderByRevisionDesc("dify", graph);
    }
    private GraphTopologyIngestService.Result publish(String graph, String node) throws Exception {
        return topology.publish(principal, "dify", graph, "static_api", null,
                mapper.readTree("{\"nodes\":[{\"id\":\"" + node + "\"}],\"edges\":[]}"));
    }
    private void submit(String run, String hash, List<GraphRunIngestService.ExecutionInput> rows) {
        runs.submit(principal, "dify", run, run, hash, null, null, null, rows);
    }
    private GraphRunIngestService.ExecutionInput row(String id, int index) {
        return new GraphRunIngestService.ExecutionInput(id, id, null, index);
    }
    private SessionEventIngestRequest event(String sid, String turn, long sequence) {
        return new SessionEventIngestRequest("1.0", sid + "-" + turn, "TURN_COMPLETED",
                Instant.parse("2026-10-11T00:00:00Z"), "db-contract", sid, turn, sequence,
                null, null, null, null, "COMPLETED", null, Map.of("tokens", 1));
    }
    private <T> List<T> race(Callable<T> left, Callable<T> right) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<T> a = pool.submit(() -> { start.await(); return left.call(); });
            Future<T> b = pool.submit(() -> { start.await(); return right.call(); });
            start.countDown();
            return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }
}
