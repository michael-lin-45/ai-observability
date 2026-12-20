package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpTracePayload;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricCompatibilityGuard;
import com.observability.metrics.MetricIngestPort;
import com.observability.model.SpanEntity;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OtlpTraceVisibilityTest {
    private static final String SAME_BATCH = "11111111111111111111111111111111";
    private static final String DIFFERENT_BATCHES = "22222222222222222222222222222222";
    private static final String DUPLICATE_ID = "33333333333333333333333333333333";
    private static final String CYCLIC = "44444444444444444444444444444444";
    private static final String ROOT = "0000000000000001";
    private static final String PARENT = "0000000000000002";
    private static final String CHILD = "0000000000000003";
    private static final SystemQueryScope SCOPE = new SystemQueryScope(null, Set.of("mbank-demo"));

    @Autowired private SpanRepository spans;
    @Autowired private SessionRepository sessions;
    @Autowired private SessionTurnRepository turns;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void firstCommittedSpanInAChildFirstBatchDoesNotExposeAMissingParent() throws Exception {
        var repository = mock(SpanRepository.class, delegatesTo(spans));
        var firstCommitted = new CountDownLatch(1);
        var continueIngest = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        doAnswer(call -> {
            SpanEntity saved = spans.save(call.getArgument(0));
            if (first.getAndSet(false)) {
                firstCommitted.countDown();
                if (!continueIngest.await(15, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Trace read did not release the ingest thread");
                }
            }
            return saved;
        }).when(repository).save(any(SpanEntity.class));
        var parser = parser(repository);
        var payload = payload(SAME_BATCH, span(CHILD, PARENT, "tool"), span(PARENT, ROOT, "chain"),
                span(ROOT, "", "http.request"), span(CHILD, PARENT, "duplicate"));

        var executor = Executors.newSingleThreadExecutor();
        try {
            var ingest = executor.submit(() -> parser.parseTraces(payload));
            try {
                assertThat(firstCommitted.await(15, TimeUnit.SECONDS)).isTrue();
                assertThat(query().findTraceDetailForRead(SAME_BATCH, SCOPE).detail().getMissingParentCount())
                        .as("independent query after the first committed span").isZero();
                assertThat(storedIds(SAME_BATCH)).containsExactly(ROOT);
            } finally {
                continueIngest.countDown();
            }
            assertThat(ingest.get(15, TimeUnit.SECONDS)).isEqualTo(3);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(storedIds(SAME_BATCH)).containsExactlyInAnyOrder(ROOT, PARENT, CHILD);
        assertThat(spans.findByTraceIdOrderByStartTimeAsc(SAME_BATCH)).filteredOn(s -> CHILD.equals(s.getSpanId()))
                .singleElement().extracting(SpanEntity::getOperationName).isEqualTo("tool");
        assertThat(parser.parseTraces(payload)).isZero();
    }

    @Test
    void aParentArrivingInALaterRequestRemainsPartialUntilItActuallyArrives() throws Exception {
        var parser = parser(spans);
        var childRequest = payload(DIFFERENT_BATCHES, span(CHILD, ROOT, "tool"));
        assertThat(parser.parseTraces(childRequest)).isEqualTo(1);
        assertThat(storedIds(DIFFERENT_BATCHES)).containsExactly(CHILD);
        var before = query().findTraceDetailForRead(DIFFERENT_BATCHES, SCOPE).detail();
        assertThat(before.getMissingParentCount()).isEqualTo(1);
        assertThat(before.getTelemetryCompleteness()).isEqualTo("PARTIAL");

        assertThat(parser.parseTraces(payload(DIFFERENT_BATCHES, span(ROOT, "", "http.request")))).isEqualTo(1);
        var after = query().findTraceDetailForRead(DIFFERENT_BATCHES, SCOPE).detail();
        assertThat(after.getMissingParentCount()).isZero();
        assertThat(after.getTelemetryCompleteness()).isEqualTo("NOT_PROVEN");
        assertThat(parser.parseTraces(childRequest)).isZero();
        assertThat(storedIds(DIFFERENT_BATCHES)).containsExactlyInAnyOrder(CHILD, ROOT);
    }

    @Test
    void aLaterCopyWithNoParentDoesNotReplaceTheFirstSpanWithThatId() throws Exception {
        var parser = parser(spans);
        assertThat(parser.parseTraces(payload(DUPLICATE_ID,
                span(CHILD, ROOT, "first"), span(CHILD, "", "duplicate"), span(ROOT, "", "http.request"))))
                .isEqualTo(2);
        assertThat(spans.findByTraceIdOrderByStartTimeAsc(DUPLICATE_ID)).filteredOn(s -> CHILD.equals(s.getSpanId()))
                .singleElement().extracting(SpanEntity::getOperationName).isEqualTo("first");
    }

    @Test
    void aMalformedCycleDoesNotDropTheRemainingRows() throws Exception {
        var parser = parser(spans);
        assertThat(parser.parseTraces(payload(CYCLIC,
                span(ROOT, PARENT, "cycle-a"), span(PARENT, ROOT, "cycle-b"), span(CHILD, "", "unrelated"))))
                .isEqualTo(3);
        assertThat(storedIds(CYCLIC)).containsExactlyInAnyOrder(ROOT, PARENT, CHILD);
    }

    private List<String> storedIds(String trace) {
        return spans.findByTraceIdOrderByStartTimeAsc(trace).stream().map(SpanEntity::getSpanId).toList();
    }

    private TraceQueryService query() {
        return new TraceQueryService(spans, sessions, turns, mock(RedisMetricsService.class), mapper);
    }

    private OtlpParserService parser(SpanRepository repository) {
        return new OtlpParserService(mock(RedisMetricsService.class), mock(MetricsAggRepository.class), repository,
                mock(LogRepository.class), mapper, mock(MetricIngestPort.class), new BackendMetricCatalog(),
                mock(MetricCompatibilityGuard.class), false,
                com.observability.support.RegisteredOtlpFixture.resolver("mobile-ai-bank-agent"), null,
                new com.observability.metrics.catalog.SemanticMappingRepository(new BackendMetricCatalog()),
                com.observability.metrics.MetricRejectionLedger.memoryOnly(), new com.observability.ingest.IngestMaskingPolicy(), false);
    }

    private OtlpTracePayload payload(String trace, String... entries) throws Exception {
        return mapper.readValue("""
                {"resourceSpans":[{"resource":{"attributes":[
                  {"key":"service.name","value":{"stringValue":"mobile-ai-bank-agent"}}
                ]},"scopeSpans":[{"spans":[%s]}]}]}
                """.formatted(String.join(",", entries).replace("TRACE_ID", trace)), OtlpTracePayload.class);
    }

    private String span(String id, String parent, String name) {
        return """
                {"traceId":"TRACE_ID","spanId":"%s","parentSpanId":"%s","name":"%s",
                 "kind":1,"startTimeUnixNano":"2000000000","endTimeUnixNano":"3000000000"}
                """.formatted(id, parent, name);
    }
}
