package com.observability.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.session.SessionEventIngestRequest;
import com.observability.session.SessionFactEvent;
import com.observability.session.SessionFactEventRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SessionServiceEventProjectionTest {

    @Test
    @SuppressWarnings("unchecked")
    void detailExposesEventIdentityGraphLinkAndPayloadAvailability() {
        SessionRepository sessions = mock(SessionRepository.class);
        SessionTurnRepository turns = mock(SessionTurnRepository.class);
        SpanRepository spans = mock(SpanRepository.class);
        SessionService service = new SessionService(sessions, turns, spans);

        Session session = Session.builder()
                .sessionId("session-contract")
                .userId("tok_u_7")
                .channel("mobile_bank")
                .startTime(Instant.parse("2026-08-25T03:21:40Z"))
                .endTime(Instant.parse("2026-08-25T03:21:45Z"))
                .turnCount(1)
                .totalTokens(128L)
                .status("completed")
                .build();
        SessionTurn turn = SessionTurn.builder()
                .sessionId("session-contract")
                .turnId("turn-7")
                .sequenceNo(18L)
                .turnNumber(1)
                .userMessage("向尾号 1234 的收款人转账")
                .aiResponse("需要补充收款人信息")
                .intent("transfer")
                .agentPath("L2:transfer")
                .durationMs(860L)
                .tokens(128)
                .status("waiting_user")
                .traceId("4bf92f3577b34da6a3ce929d0e0e4736")
                .graphRunId("graph-run-91")
                .payloadRef("payload-91")
                .payloadAvailable(true)
                .timestamp(Instant.parse("2026-08-25T03:21:45Z"))
                .build();
        when(turns.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                session.getSystemKey(), session.getProducer(), "session-contract"))
                .thenReturn(List.of(turn));
        when(spans.findByTraceIdOrderByStartTimeAsc(turn.getTraceId())).thenReturn(List.of());

        Map<String, Object> detail = service.getSessionDetail(session);
        Map<String, Object> projectedTurn = ((List<Map<String, Object>>) detail.get("turns")).get(0);

        assertThat(projectedTurn)
                .containsEntry("turnId", "turn-7")
                .containsEntry("sequence", 18L)
                .containsEntry("graphRunId", "graph-run-91")
                .containsEntry("payloadAvailable", true)
                .containsEntry("inputProjection", "向尾号 1234 的收款人转账")
                .containsEntry("outputProjection", "需要补充收款人信息")
                .containsEntry("outcome", "waiting_user");
        assertThat(detail.get("contextChain")).isEqualTo(List.of());
    }

    @Test
    @SuppressWarnings("unchecked")
    void detailReplaysContextCommitCompactionAndTheNextTurnReference() {
        SessionRepository sessions = mock(SessionRepository.class);
        SessionTurnRepository turns = mock(SessionTurnRepository.class);
        SpanRepository spans = mock(SpanRepository.class);
        SessionFactEventRepository facts = mock(SessionFactEventRepository.class);
        SessionService service = new SessionService(sessions, turns, spans, facts);
        Session session = Session.builder().sessionId("session-context").systemKey("native-jiuwen")
                .producer("native-jiuwen-e2e").status("completed").build();
        when(turns.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                "native-jiuwen", "native-jiuwen-e2e", "session-context")).thenReturn(List.of());
        when(facts.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "native-jiuwen", "native-jiuwen-e2e", "session-context")).thenReturn(List.of(
                fact("ctx-commit", 2, "CONTEXT_COMMITTED", "turn-1",
                        "{\"context_version\":\"v1\",\"epoch\":1}"),
                fact("ctx-compact", 3, "CONTEXT_COMPACTED", "turn-1",
                        "{\"context_version\":\"v2\",\"caused_by_event_id\":\"ctx-commit\",\"epoch\":2}"),
                fact("ctx-next", 4, "TURN_STARTED", "turn-2",
                        "{\"context_version\":\"v2\",\"caused_by_event_id\":\"ctx-compact\",\"epoch\":2}")));

        List<Map<String, Object>> chain = (List<Map<String, Object>>) service.getSessionDetail(session).get("contextChain");

        assertThat(chain).extracting(row -> row.get("eventId")).containsExactly("ctx-commit", "ctx-compact", "ctx-next");
        assertThat(chain.get(1)).containsEntry("contextVersion", "v2").containsEntry("causedByEventId", "ctx-commit");
        assertThat(chain.get(2)).containsEntry("causedByEventId", "ctx-compact").containsEntry("turnId", "turn-2");
    }

    private static SessionFactEvent fact(String eventId, long sequence, String eventType, String turnId, String projection) {
        SessionFactEvent fact = new SessionFactEvent(new SessionEventIngestRequest(
                "1.0", eventId, eventType, Instant.parse("2026-08-25T03:21:45Z"),
                "native-jiuwen-e2e", "session-context", turnId, sequence,
                "4bf92f3577b34da6a3ce929d0e0e4736", null, null, null, "COMPLETED", null, Map.of()),
                projection, Instant.parse("2026-08-25T03:21:46Z"));
        fact.assignSystemKey("native-jiuwen");
        return fact;
    }
}
