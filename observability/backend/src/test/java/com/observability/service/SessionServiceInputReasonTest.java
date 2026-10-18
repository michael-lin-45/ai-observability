package com.observability.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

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
import static org.mockito.Mockito.*;

class SessionServiceInputReasonTest {
    @Test
    @SuppressWarnings("unchecked")
    void waitingListHasTheSameExplicitLabelAsDetailAndUi() {
        var sessions = mock(SessionRepository.class);
        var service = new SessionService(sessions, mock(SessionTurnRepository.class), mock(SpanRepository.class), mock(SessionFactEventRepository.class));
        var session = Session.builder().systemKey("p161-bank").producer("p161-owner")
                .sessionId("same-session").status("waiting_user").build();
        when(sessions.findAll(any(org.springframework.data.jpa.domain.Specification.class), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(session)));
        var result = service.listSessions(null, null, null, null, null, null, null, null, 0, 20,
                new com.observability.security.SystemQueryScope(null, java.util.Set.of("p161-bank")));
        var content = (List<Map<String,Object>>) result.get("content");
        assertThat(content.get(0)).containsEntry("status", "waiting_user").containsEntry("statusLabel", "等待用户补充");
    }
    @Test
    @SuppressWarnings("unchecked")
    void explicitWaitingReasonComesFromOneCompositeScopedFactReadForAllTurnsAndContextChain() {
        var turns = mock(SessionTurnRepository.class);
        var facts = mock(SessionFactEventRepository.class);
        var service = new SessionService(mock(SessionRepository.class), turns, mock(SpanRepository.class), facts);
        var session = Session.builder().systemKey("p161-bank").producer("p161-owner")
                .sessionId("same-session").status("waiting_user").build();
        when(turns.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc("p161-bank", "p161-owner", "same-session"))
                .thenReturn(List.of(turn("first", 1), turn("second", 2), turn("legacy", 3)));
        when(facts.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc("p161-bank", "p161-owner", "same-session"))
                .thenReturn(List.of(fact("first", "1.1", "TURN_WAITING_USER", "WAITING_USER", "{\"outcome_reason\":\"WAITING_USER\"}"),
                        fact("second", "1.1", "TURN_WAITING_USER", "WAITING_USER", "{\"outcome_reason\":\"WAITING_USER\"}"),
                        fact("legacy", "1.0", "TURN_COMPLETED", "COMPLETED", "{\"output_summary\":\"请选择？\"}")));

        var detail = service.getSessionDetail(session);
        var result = (List<Map<String, Object>>) detail.get("turns");
        assertThat(result.get(0)).containsEntry("outcomeReason", "WAITING_USER");
        assertThat(result.get(1)).containsEntry("outcomeReason", "WAITING_USER");
        assertThat(result.get(2).get("outcomeReason")).isNull();
        assertThat(detail.get("contextChain")).isEqualTo(List.of());
        verify(facts, times(1)).findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                "p161-bank", "p161-owner", "same-session");
        verify(facts, never()).findBySessionIdOrderBySequenceNoAsc(anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void proseQuestionWithoutExplicitReliableWaitingDoesNotInventReason() {
        var turns = mock(SessionTurnRepository.class);
        var facts = mock(SessionFactEventRepository.class);
        var service = new SessionService(mock(SessionRepository.class), turns, mock(SpanRepository.class), facts);
        var session = Session.builder().systemKey("p161-bank").producer("p161-owner")
                .sessionId("same-session").status("completed").build();
        when(turns.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc("p161-bank", "p161-owner", "same-session"))
                .thenReturn(List.of(turn("prose-only", 1)));
        when(facts.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc("p161-bank", "p161-owner", "same-session"))
                .thenReturn(List.of(fact("prose-only", "1.0", "TURN_COMPLETED", "COMPLETED", "{\"output_summary\":\"取消，请稍候？\"}")));
        var result = (List<Map<String, Object>>) service.getSessionDetail(session).get("turns");
        assertThat(result.get(0).get("outcomeReason")).isNull();
    }

    private static SessionTurn turn(String id, int number) {
        return SessionTurn.builder().systemKey("p161-bank").producer("p161-owner").sessionId("same-session")
                .turnId(id).turnNumber(number).status("waiting_user").aiResponse("请选择？").build();
    }

    private static SessionFactEvent fact(String turn, String schema, String type, String status, String projection) {
        var result = new SessionFactEvent(new SessionEventIngestRequest(schema, "a".repeat(64), type,
                Instant.parse("2026-10-18T01:00:00Z"), "p161-owner", "same-session", turn, 1,
                null, null, null, null, status, null, Map.of()), projection, Instant.parse("2026-10-18T01:00:01Z"));
        result.assignSystemKey("p161-bank");
        return result;
    }
}
