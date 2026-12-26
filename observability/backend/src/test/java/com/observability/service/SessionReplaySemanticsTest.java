package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import com.observability.session.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Real stored facts -> materializer -> scoped query, not a mocked projection. */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF", "spring.application.name=replay-semantics-slice"})
@Import({JacksonAutoConfiguration.class, SessionMaterializer.class, SessionService.class})
class SessionReplaySemanticsTest {
    @Autowired SessionFactEventRepository facts;
    @Autowired SessionMaterializer materializer;
    @Autowired SessionRepository sessions;
    @Autowired SessionTurnRepository turns;
    @Autowired SpanRepository spans;
    @Autowired SessionService service;
    @Autowired ObjectMapper mapper;
    private static final String SYSTEM = "native-jiuwen";
    private static final String SID = "semantics-session";
    private static final String PRODUCER = "semantics-source";
    private static final Instant START = Instant.parse("2026-10-05T03:00:00Z");

    @Test void missingTurnNumbersSurviveStorageDetailAndList() throws Exception {
        fact(1, "TURN_STARTED", "t1", Map.of());
        fact(2, "TURN_COMPLETED", "t1", Map.of());
        materialize();
        assertThat(turns().get(0).getDurationMs()).isNull();
        assertThat(turns().get(0).getTokens()).isNull();
        assertThat(session().getTotalTokens()).isNull();
        assertThat(detail()).containsEntry("tokens", null).containsEntry("tokenSource", "WAITING_SOURCE");
        assertThat(turn()).containsEntry("tokens", null).containsEntry("durationMs", null);
        var page = service.listSessions(START.minusSeconds(1), START.plusSeconds(60), null, null, null,
                SID, null, null, 0, 20, new SystemQueryScope(SYSTEM, Set.of(SYSTEM)));
        assertThat(((List<Map<String, Object>>) page.get("content")).get(0)).containsEntry("tokens", null);
    }

    @Test void measuredZeroIsNotMissingAndNotSplitIntoInventedInputOutput() throws Exception {
        fact(1, "TURN_COMPLETED", "t1", Map.of("tokens", 0, "duration_ms", 0));
        materialize();
        assertThat(session().getTotalTokens()).isZero();
        assertThat(turns().get(0).getTokens()).isZero();
        assertThat(turn()).containsEntry("tokens", 0).containsEntry("durationMs", 0L);
        assertThat(detail()).containsEntry("tokens", 0L).containsEntry("tokenSource", "TURN_PROJECTION")
                .containsEntry("totalTokenInput", null).containsEntry("totalTokenOutput", null)
                .containsEntry("durationText", "0ms");
        assertThat(turn()).containsEntry("tokenInput", null).containsEntry("tokenOutput", null);
    }

    @Test void partialTokensDoNotBecomeACompleteTotal() throws Exception {
        fact(1, "TURN_COMPLETED", "t1", Map.of("tokens", 7));
        fact(2, "TURN_COMPLETED", "t2", Map.of());
        materialize();
        assertThat(session().getTotalTokens()).isNull();
        assertThat(detail()).containsEntry("tokens", null);
    }

    @Test void cancelledTurnDoesNotCancelItsCompletedSibling() throws Exception {
        fact(1, "TURN_COMPLETED", "t1", Map.of());
        fact(2, "TURN_STARTED", "t2", Map.of());
        fact(3, "SESSION_CANCELLED", "t2", Map.of());
        materialize();
        assertThat(session().getStatus()).isEqualTo("cancelled");
        assertThat(turns()).extracting(SessionTurn::getStatus).containsExactly("completed", "cancelled");
        assertThat(turns().get(1).getSequenceNo()).isEqualTo(3L);
        assertThat(turns().get(1).getTimestamp()).isEqualTo(START.plusSeconds(3));
    }

    @Test void sessionCancellationClosesAllOpenTurnsButRetainsCompletedOnes() throws Exception {
        fact(1, "TURN_COMPLETED", "t1", Map.of());
        fact(2, "TURN_STARTED", "t2", Map.of());
        fact(3, "TURN_STARTED", "t3", Map.of());
        fact(4, "SESSION_CANCELLED", null, Map.of());
        materialize();
        assertThat(turns()).extracting(SessionTurn::getStatus)
                .containsExactly("completed", "cancelled", "cancelled");
        assertThat(session().getTurnCount()).isEqualTo(3);
    }

    @Test void sampledTraceTokensDoNotFillMissingNativeDurableTotals() throws Exception {
        fact(1, "TURN_COMPLETED", "t1", Map.of());
        materialize();
        span("model", "{\"ai.token.output\":999}", "llm.call");
        assertThat(detail()).containsEntry("tokens", null);
    }

    @Test void actualModelAttributesSurviveEventsAndDoNotInventTtft() throws Exception {
        fact(1, "TURN_COMPLETED", "t1", Map.of());
        materialize();
        span("model", "{\"gen_ai.operation.name\":\"chat\",\"gen_ai.request.model\":\"real-request\","
                + "\"gen_ai.response.model\":\"real-response\",\"otel.events\":[]}", "llm.call");
        assertThat(turn()).containsEntry("model", "real-response").containsEntry("ttftMs", null);
    }

    @Test void legacyDemoTelemetryIsLabelledAndDoesNotCountAForeignTraceCollision() {
        Session demo = new Session();
        demo.setSystemKey("mbank-demo"); demo.setProducer(PRODUCER); demo.setSessionId(SID);
        demo.setStartTime(START); demo.setTurnCount(1); demo.setStatus("completed");
        sessions.saveAndFlush(demo);
        SessionTurn demoTurn = new SessionTurn();
        demoTurn.setSystemKey("mbank-demo"); demoTurn.setProducer(PRODUCER); demoTurn.setSessionId(SID);
        demoTurn.setTurnId("demo-turn"); demoTurn.setTurnNumber(1); demoTurn.setTraceId("semantics-trace");
        demoTurn.setTimestamp(START); demoTurn.setStatus("completed");
        turns.saveAndFlush(demoTurn);
        span("foreign", "{\"ai.token.output\":999}", "llm.call");
        span("demo", "{\"ai.token.output\":10}", "llm.call");
        SpanEntity own = spans.findByTraceIdOrderByStartTimeAsc("semantics-trace").stream()
                .filter(s -> "demo".equals(s.getSpanId())).findFirst().orElseThrow();
        own.setSystemKey("mbank-demo"); spans.saveAndFlush(own);
        assertThat(service.getSessionDetail(demo)).containsEntry("tokens", 10L)
                .containsEntry("tokenSource", "TRACE_TELEMETRY");
        var page = service.listSessions(START.minusSeconds(1), START.plusSeconds(60), null, null, null,
                SID, null, null, 0, 20, new SystemQueryScope("mbank-demo", Set.of("mbank-demo")));
        assertThat(((List<Map<String, Object>>) page.get("content")).get(0))
                .containsEntry("tokens", 10L).containsEntry("tokenSource", "TRACE_TELEMETRY");
    }

    @Test void springModelNameAndTurnTokensRecoverFromBusinessLlmSpan() {
        Session demo = new Session();
        demo.setSystemKey("mbank-demo"); demo.setProducer("mobile-ai-bank-agent"); demo.setSessionId("spring-model-sid");
        demo.setStartTime(START); demo.setTurnCount(1); demo.setStatus("waiting_user");
        sessions.saveAndFlush(demo);
        SessionTurn demoTurn = new SessionTurn();
        demoTurn.setSystemKey("mbank-demo"); demoTurn.setProducer("mobile-ai-bank-agent"); demoTurn.setSessionId("spring-model-sid");
        demoTurn.setTurnId("spring-turn-1"); demoTurn.setTurnNumber(1); demoTurn.setTraceId("spring-trace-001");
        demoTurn.setTimestamp(START); demoTurn.setStatus("waiting_user");
        turns.saveAndFlush(demoTurn);
        var llmSpan = new SpanEntity();
        llmSpan.setTraceId("spring-trace-001"); llmSpan.setSpanId("llm-1"); llmSpan.setSystemKey("mbank-demo");
        llmSpan.setServiceName("mobile-ai-bank-agent"); llmSpan.setOperationName("WealthRecommend-LLM:sensenova-6.8-flash-lite");
        llmSpan.setKind("INTERNAL"); llmSpan.setStartTime(START); llmSpan.setEndTime(START.plusMillis(300));
        llmSpan.setDurationMs(300L); llmSpan.setStatusCode("OK");
        llmSpan.setAttributes("{\"model.name\":\"sensenova-6.8-flash-lite\",\"ai.token.input\":120,\"ai.token.output\":56}");
        spans.saveAndFlush(llmSpan);

        Map<String, Object> detail = service.getSessionDetail(demo);
        @SuppressWarnings("unchecked")
        Map<String, Object> firstTurn = ((List<Map<String, Object>>) detail.get("turns")).get(0);
        assertThat(detail).containsEntry("tokens", 176L).containsEntry("tokenSource", "TRACE_TELEMETRY");
        assertThat(firstTurn).containsEntry("model", "sensenova-6.8-flash-lite").containsEntry("tokens", 176);
    }

    @Test void jiuwenDetailRecoversUserIdAndIntentFromTraceSpansWhenProjectionMissing() {
        Session jiuwen = new Session();
        jiuwen.setSystemKey("mobile-bank-jiuwen-java"); jiuwen.setProducer("mobile-bank-jiuwen-java-workflow");
        jiuwen.setSessionId("jiuwen-detail-sid"); jiuwen.setUserId("unknown");
        jiuwen.setStartTime(START); jiuwen.setTurnCount(1); jiuwen.setStatus("completed");
        sessions.saveAndFlush(jiuwen);
        SessionTurn jiuwenTurn = new SessionTurn();
        jiuwenTurn.setSystemKey("mobile-bank-jiuwen-java"); jiuwenTurn.setProducer("mobile-bank-jiuwen-java-workflow");
        jiuwenTurn.setSessionId("jiuwen-detail-sid"); jiuwenTurn.setTurnId("jw-turn-1"); jiuwenTurn.setTurnNumber(1);
        jiuwenTurn.setTraceId("jiuwen-trace-001"); jiuwenTurn.setIntent("UNKNOWN");
        jiuwenTurn.setTimestamp(START); jiuwenTurn.setStatus("completed");
        turns.saveAndFlush(jiuwenTurn);
        var rootSpan = new SpanEntity();
        rootSpan.setTraceId("jiuwen-trace-001"); rootSpan.setSpanId("jw-root"); rootSpan.setSystemKey("mobile-bank-jiuwen-java");
        rootSpan.setServiceName("mobile-bank-jiuwen-java-workflow"); rootSpan.setOperationName("workflow.input");
        rootSpan.setKind("SERVER"); rootSpan.setStartTime(START); rootSpan.setEndTime(START.plusMillis(500));
        rootSpan.setDurationMs(500L); rootSpan.setStatusCode("OK");
        rootSpan.setAttributes("{\"user.id\":\"user_888\",\"intent\":\"WEALTH_INTERPRET\"}");
        spans.saveAndFlush(rootSpan);

        Map<String, Object> detail = service.getSessionDetail(jiuwen);
        @SuppressWarnings("unchecked")
        Map<String, Object> firstTurn = ((List<Map<String, Object>>) detail.get("turns")).get(0);
        assertThat(detail).containsEntry("userId", "user_888");
        assertThat(firstTurn).containsEntry("intent", "WEALTH_INTERPRET");
    }

    @Test void sessionProjectionWithoutTurnsKeepsExplicitZeroAndNamesItsSource() {
        Session row = new Session();
        row.setSystemKey(SYSTEM); row.setProducer(PRODUCER); row.setSessionId(SID);
        row.setStartTime(START); row.setTurnCount(0); row.setStatus("completed"); row.setTotalTokens(0L);
        sessions.saveAndFlush(row);
        assertThat(service.getSessionDetail(row)).containsEntry("tokens", 0L)
                .containsEntry("tokenSource", "SESSION_PROJECTION");
    }

    @Test void foreignL0NameIsNotAModelOrAFirstTokenMeasurement() throws Exception {
        fact(1, "TURN_COMPLETED", "t1", Map.of());
        materialize();
        span("gateway", "{}", "HTTP");
        span("fake", "{}", "L0:process-default");
        assertThat(turn()).containsEntry("model", null).containsEntry("ttftMs", null);
    }

    @Test void cancelledTurnRejectsLaterCompletionAndItsInventedBusinessValues() throws Exception {
        cancelledThen("TURN_COMPLETED");
        assertCancelledProjection();
        assertThat(turn()).containsEntry("outputProjection", "cancel-boundary")
                .containsEntry("tokens", null).containsEntry("durationMs", null);
        assertThat(facts.count()).isEqualTo(4);
        materialize();
        assertCancelledProjection();
    }

    @Test void cancelledTurnRejectsLaterFailure() throws Exception {
        cancelledThen("TURN_FAILED");
        assertCancelledProjection();
    }

    @Test void cancelledTurnRejectsLaterSessionCompletion() throws Exception {
        cancelledThen("SESSION_COMPLETED");
        assertCancelledProjection();
        assertThat(turn()).containsEntry("outputProjection", "cancel-boundary");
        assertThat(facts.count()).isEqualTo(4);
        materialize();
        assertCancelledProjection();
    }

    @Test void completionWithoutTurnCannotEraseCancelledSessionWithoutANewTask() throws Exception {
        fact(1, "TURN_STARTED", "t1", Map.of());
        fact(2, "SESSION_CANCELLED", null, Map.of());
        fact(3, "SESSION_COMPLETED", null, Map.of());
        materialize();
        assertThat(session().getStatus()).isEqualTo("cancelled");
        assertThat(turns().get(0).getStatus()).isEqualTo("cancelled");
    }

    @Test void aDifferentTaskCanCompleteTheSessionAfterCancellation() throws Exception {
        fact(1, "TURN_STARTED", "t1", Map.of());
        fact(2, "SESSION_CANCELLED", "t1", Map.of());
        fact(3, "TURN_STARTED", "t2", Map.of());
        fact(4, "TURN_COMPLETED", "t2", Map.of());
        fact(5, "SESSION_COMPLETED", "t2", Map.of());
        materialize();
        assertThat(session().getStatus()).isEqualTo("completed");
        assertThat(turns()).extracting(SessionTurn::getStatus).containsExactly("cancelled", "completed");
    }

    @Test void cancelledTurnRejectsLaterGraphWait() throws Exception {
        cancelledThen("GRAPH_RUN_WAITING_USER");
        assertCancelledProjection();
    }

    @Test void cancelledTurnRejectsLaterStartWithoutMovingItsTerminalBoundary() throws Exception {
        cancelledThen("TURN_STARTED");
        assertCancelledProjection();
    }

    @Test void wholeSessionCancelAdvancesOnlyOpenTurnCancellationWatermark() throws Exception {
        fact(1, "TURN_COMPLETED", "t1", Map.of());
        fact(2, "TURN_STARTED", "t2", Map.of());
        fact(3, "SESSION_CANCELLED", null, Map.of());
        fact(4, "TURN_COMPLETED", "t2", Map.of());
        materialize();
        assertThat(turns()).extracting(SessionTurn::getStatus).containsExactly("completed", "cancelled");
        assertThat(turns().get(0).getSequenceNo()).isEqualTo(1L);
        assertThat(turns().get(1).getSequenceNo()).isEqualTo(3L);
        assertThat(turns().get(1).getTimestamp()).isEqualTo(START.plusSeconds(3));
        assertThat(session().getStatus()).isEqualTo("cancelled");
    }

    @Test void completionArrivingLastWithEarlierSourceSequenceIsNotALaterConflict() throws Exception {
        fact(1, "TURN_STARTED", "t1", Map.of());
        fact(3, "SESSION_CANCELLED", "t1", Map.of());
        fact(2, "TURN_COMPLETED", "t1", Map.of("output_summary", "before-cancel"));
        materialize();
        assertThat(turns().get(0).getStatus()).isEqualTo("cancelled");
        assertThat(turns().get(0).getAiResponse()).isEqualTo("before-cancel");
        assertThat(turns().get(0).getSequenceNo()).isEqualTo(3L);
    }

    @Test void aNewTurnCanCompleteWithoutReopeningItsCancelledSibling() throws Exception {
        fact(1, "TURN_STARTED", "t1", Map.of());
        fact(2, "SESSION_CANCELLED", "t1", Map.of());
        fact(3, "TURN_STARTED", "t2", Map.of());
        fact(4, "TURN_COMPLETED", "t2", Map.of("output_summary", "new-turn"));
        materialize();
        assertThat(turns()).extracting(SessionTurn::getStatus).containsExactly("cancelled", "completed");
        assertThat(session().getStatus()).isEqualTo("completed");
    }

    private void cancelledThen(String type) throws Exception {
        fact(1, "TURN_STARTED", "t1", Map.of("input_summary", "original"));
        fact(2, "SESSION_CANCELLED", "t1", Map.of("output_summary", "cancel-boundary"));
        fact(3, "USER_FEEDBACK_RECORDED", null, Map.of("feedback_rating", "positive"));
        fact(4, type, "t1", Map.of("output_summary", "conflicting-output", "tokens", 999, "duration_ms", 999));
        materialize();
    }

    private void assertCancelledProjection() {
        assertThat(session().getStatus()).isEqualTo("cancelled");
        assertThat(session().getSatisfactionRating()).isEqualTo("positive");
        assertThat(turns().get(0).getStatus()).isEqualTo("cancelled");
        assertThat(turns().get(0).getSequenceNo()).isEqualTo(2L);
        assertThat(turns().get(0).getTimestamp()).isEqualTo(START.plusSeconds(2));
    }

    private void fact(long sequence, String type, String turnId, Map<String, Object> projection) throws Exception {
        var request = new SessionEventIngestRequest("1.0", "replay-e" + sequence, type,
                START.plusSeconds(sequence), PRODUCER, SID, turnId, sequence,
                "semantics-trace", null, null, "native", "SESSION_CANCELLED".equals(type) ? "CANCELLED" : "COMPLETED",
                null, projection);
        var fact = new SessionFactEvent(request, mapper.writeValueAsString(projection), START.plusSeconds(30));
        fact.assignSystemKey(SYSTEM);
        facts.saveAndFlush(fact);
    }
    private void materialize() { materializer.rebuild(new SessionIdentity(SYSTEM, PRODUCER, SID)); }
    @Test void listProjectionReadsOnlySelectedIdentitiesAndKeepsTurnOrder() {
        var ids = new java.util.ArrayList<Long>();
        for (String producer : List.of("one", "two", "outside")) {
            var session = Session.builder().systemKey(SYSTEM).producer(producer).sessionId(SID)
                    .userId("demo").startTime(START).turnCount(2).status("completed").build();
            sessions.saveAndFlush(session);
            if (!producer.equals("outside")) ids.add(session.getId());
            for (int n : List.of(2, 1)) {
                turns.save(SessionTurn.builder().systemKey(SYSTEM).producer(producer).sessionId(SID)
                        .turnId(producer + n).turnNumber(n).timestamp(START).status("completed")
                        .tokens(n).durationMs(10L).agentPath("root/agent").intent("pay")
                        .traceId(producer + n).userMessage("private").aiResponse("answer").build());
            }
        }
        turns.flush();
        var rows = turns.findListFieldsForSessionRows(ids);
        assertThat(rows).extracting(row -> row.traceId()).containsExactly("one1", "two1", "one2", "two2");
        var turn = rows.get(0).asTurn();
        assertThat(turn.getAgentPath()).isEqualTo("root/agent");
        assertThat(turn.getTokens()).isEqualTo(1);
        assertThat(turn.getDurationMs()).isEqualTo(10L);
        assertThat(turn.getUserMessage()).isNull();
        assertThat(turn.getAiResponse()).isNull();
    }

    private Session session() { return sessions.findBySystemKeyAndProducerAndSessionId(SYSTEM, PRODUCER, SID).orElseThrow(); }
    private List<SessionTurn> turns() { return turns.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(SYSTEM, PRODUCER, SID); }
    private Map<String, Object> detail() { return service.getSessionDetail(session()); }
    private Map<String, Object> turn() { return ((List<Map<String, Object>>) detail().get("turns")).get(0); }
    private void span(String id, String attrs, String operation) {
        var span = new SpanEntity();
        span.setTraceId("semantics-trace"); span.setSpanId(id); span.setSystemKey(SYSTEM);
        span.setServiceName(PRODUCER); span.setOperationName(operation); span.setKind("CLIENT");
        span.setStartTime(START.plusMillis("gateway".equals(id) ? 0 : 100));
        span.setEndTime(START.plusMillis(300)); span.setDurationMs(200L); span.setStatusCode("OK");
        span.setAttributes(attrs); spans.saveAndFlush(span);
    }
}
