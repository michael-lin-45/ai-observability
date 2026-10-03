package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** A bare session id or shared trace id must never pick another producer's user/IO/token facts. */
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class TraceAuxiliaryIdentityTest {
    private static final Instant AT = Instant.parse("2026-10-03T02:00:00Z");
    @Autowired SpanRepository spans;
    @Autowired SessionRepository sessions;
    @Autowired SessionTurnRepository turns;

    @Test
    void detailAndListEnrichOnlyTheExactSystemProducerSessionIdentity() {
        session("a", "p", "user-p");
        session("a", "q", "user-q");
        session("b", "p", "user-b");
        turn("a", "p", "input-p", 11, 1);
        turn("a", "q", "input-q", 22, 2);
        turn("b", "p", "input-b", 33, 3);
        SpanEntity own=span("p");
        SpanEntity http=span(null);http.setSpanId("http-root");http.setKind("SERVER");http.setOperationName("POST /api/bank/chat");
        http.setStartTime(AT.minusMillis(1));http.setAttributes("{}");spans.saveAndFlush(http);
        own.setParentSpanId("http-root");
        own.setAttributes("{\"session_id\":\"shared\",\"obs.producer\":\"p\",\"ai.token.input\":4,\"ai.token.output\":3}");
        spans.saveAndFlush(own);
        TraceQueryService service = service();

        var detail = service.findTraceDetailForRead("trace-a", new SystemQueryScope(null, Set.of("a"))).detail();
        assertThat(detail.getUserId()).isEqualTo("user-p");
        assertThat(detail.getInputText()).isEqualTo("input-p");
        assertThat(detail.getOutputText()).isEqualTo("output-input-p");
        assertThat(detail.getSpanTree()).singleElement().satisfies(httpRoot ->
        assertThat(httpRoot.getChildren()).filteredOn(node -> "root".equals(node.getSpanId())).singleElement().satisfies(node -> {
            assertThat(node.getTokenBreakdown().getInputTokens()).isEqualTo(4);
            assertThat(node.getTokenBreakdown().getOutputTokens()).isEqualTo(3);
        }));
        assertThat(service.listTraces(null, null, null, null, null, 50,
                new SystemQueryScope(null, Set.of("a")))).singleElement()
                .extracting(com.observability.dto.TraceListVO::getUserId).isEqualTo("user-p");
        assertThat(service.listTraces(null,null,null,null,null,50,new SystemQueryScope(null,Set.of("a"))))
                .singleElement().extracting(com.observability.dto.TraceListVO::getTokenTotal).isEqualTo(7L);
    }

    @Test
    void aStandaloneL0IsNotDuplicatedWhenItIsAlsoTheFallbackRoot() {
        session("a","p","user-p");session("a","q","user-q");session("b","p","user-b");
        turn("a","p","input-p",11,1);turn("a","q","input-q",22,2);turn("b","p","input-b",33,3);
        SpanEntity own=span("p");own.setAttributes("{\"session_id\":\"shared\",\"obs.producer\":\"p\",\"ai.token.input\":4,\"ai.token.output\":3}");
        spans.saveAndFlush(own);var service=service();var scope=new SystemQueryScope(null,Set.of("a"));
        var detail=service.findTraceDetailForRead("trace-a",scope).detail();
        assertThat(detail.getUserId()).isEqualTo("user-p");assertThat(detail.getInputText()).isEqualTo("input-p");
        assertThat(detail.getOutputText()).isEqualTo("output-input-p");
        assertThat(detail.getSpanTree()).singleElement().satisfies(node -> {
            assertThat(node.getSpanId()).isEqualTo("root");
            assertThat(node.getTokenBreakdown().getInputTokens()).isEqualTo(4);
            assertThat(node.getTokenBreakdown().getOutputTokens()).isEqualTo(3);
        });
        assertThat(service.listTraces(null,null,null,null,null,50,scope)).singleElement()
                .extracting(com.observability.dto.TraceListVO::getTokenTotal).isEqualTo(7L);
    }

    @Test
    void aTraceWithoutTrustedProducerDoesNotBorrowTheNearestSameSession() {
        session("a", "p", "secret-user");
        turn("a", "p", "secret-input", 99, 1);
        spans.saveAndFlush(span(null));

        var detail = service().findTraceDetailForRead("trace-a", new SystemQueryScope(null, Set.of("a"))).detail();
        assertThat(detail.getUserId()).isNotEqualTo("secret-user");
        assertThat(detail.getInputText()).isNotEqualTo("secret-input");
        assertThat(detail.getSpanTree()).allSatisfy(node -> assertThat(node.getTokenBreakdown()).isNull());
        assertThat(service().listTraces(null,null,null,null,null,50,new SystemQueryScope(null,Set.of("a"))))
                .singleElement().extracting(com.observability.dto.TraceListVO::getTokenTotal).isNull();
        assertThat(service().listTraces(null, null, null, null, null, 50,
                new SystemQueryScope(null, Set.of("a")))).singleElement()
                .extracting(com.observability.dto.TraceListVO::getUserId).isNotEqualTo("secret-user");
    }

    @Test
    void aProducerAttributeConflictingWithTheRegisteredResourceCannotBorrowSessionFacts() {
        session("a","p","secret-user");turn("a","p","secret-input",99,1);
        SpanEntity span=span("p");span.setServiceName("q");spans.saveAndFlush(span);
        var detail=service().findTraceDetailForRead("trace-a",new SystemQueryScope(null,Set.of("a"))).detail();
        assertThat(detail.getUserId()).isNotEqualTo("secret-user");
        assertThat(detail.getInputText()).isNotEqualTo("secret-input");
    }

    private TraceQueryService service() {
        TraceQueryService service=new TraceQueryService(spans, sessions, turns, mock(RedisMetricsService.class), new ObjectMapper());
        com.observability.ingest.SystemDirectory directory=mock(com.observability.ingest.SystemDirectory.class);
        org.mockito.Mockito.when(directory.systemKeyForProducer("p")).thenReturn(java.util.Optional.of("a"));
        org.mockito.Mockito.when(directory.systemKeyForProducer("q")).thenReturn(java.util.Optional.of("a"));
        org.springframework.test.util.ReflectionTestUtils.setField(service,"systemDirectory",directory);
        return service;
    }
    private void session(String system, String producer, String user) {
        sessions.saveAndFlush(Session.builder().systemKey(system).producer(producer).sessionId("shared")
                .userId(user).startTime(AT).build());
    }
    private void turn(String system, String producer, String input, int tokens, int number) {
        turns.saveAndFlush(SessionTurn.builder().systemKey(system).producer(producer).sessionId("shared")
                .turnId("turn-" + number).turnNumber(number).traceId("trace-a").userMessage(input)
                .aiResponse("output-" + input).tokens(tokens).timestamp(AT).build());
    }
    private SpanEntity span(String producer) {
        SpanEntity s = new SpanEntity();
        s.setTraceId("trace-a"); s.setSpanId("root"); s.setSystemKey("a");
        s.setOperationName("L0:Router"); s.setServiceName("unmapped-service"); s.setKind("INTERNAL");
        s.setStartTime(AT); s.setEndTime(AT.plusMillis(100)); s.setStatusCode("OK");
        s.setAttributes(producer == null ? "{\"session_id\":\"shared\"}"
                : "{\"session_id\":\"shared\",\"obs.producer\":\"" + producer + "\"}");
        return s;
    }
}
