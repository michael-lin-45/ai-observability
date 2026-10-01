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
        RedisMetricsService redisMetrics = mock(RedisMetricsService.class);
        SessionService service = new SessionService(sessions, turns, spans, redisMetrics);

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
    }
}
