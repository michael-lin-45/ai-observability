package com.observability.service;

import com.observability.model.*;
import com.observability.repository.*;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class SessionServiceDurationAvailabilityTest {
    private final SessionRepository sessions=mock(SessionRepository.class);
    private final SessionTurnRepository turns=mock(SessionTurnRepository.class);
    private final SessionService service=new SessionService(sessions,turns,mock(SpanRepository.class));
    private Session session;
    @BeforeEach void setup() {
        session=Session.builder().id(7L).systemKey("bank").producer("owner").sessionId("same-session")
                .startTime(Instant.parse("2026-11-07T22:04:45Z")).endTime(Instant.parse("2026-11-07T22:04:50.893Z"))
                .durationMs(5893L).durationSeconds(5L).turnCount(2).status("completed").build();
    }
    private SessionTurn turn(int number,Long duration) {
        return SessionTurn.builder().systemKey("bank").producer("owner").sessionId("same-session")
                .turnId("turn-"+number).turnNumber(number).durationMs(duration).tokens(1).status("completed").build();
    }
    @SuppressWarnings("unchecked") private void assertDuration(Long expected,List<SessionTurn> rows) {
        when(turns.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc("bank","owner","same-session")).thenReturn(rows);
        when(turns.findListFieldsForSessionRows(List.of(7L))).thenReturn(rows.stream()
                .map(t -> new SessionListTurn(t.getSystemKey(), t.getProducer(), t.getSessionId(), t.getIntent(),
                        t.getDurationMs(), t.getTokens(), t.getTraceId(), t.getAgentPath())).toList());
        when(sessions.findAll(any(Specification.class),any(Pageable.class))).thenReturn(new PageImpl<>(List.of(session)));
        var detail=service.getSessionDetail(session);
        var result=service.listSessions(session.getStartTime(),session.getEndTime(),null,null,null,null,null,null,0,10,new SystemQueryScope("bank",Set.of("bank")));
        var item=((List<Map<String,Object>>)result.get("content")).get(0);
        assertThat(detail.get("totalDurationMs")).isEqualTo(expected);assertThat(detail.get("duration")).isEqualTo(expected);
        assertThat(item.get("totalDurationMs")).isEqualTo(expected);assertThat(item.get("duration")).isEqualTo(expected);
        var evidence=(Map<String,Object>)detail.get("fieldEvidence");var duration=(Map<String,Object>)evidence.get("duration");
        assertThat(duration.get("status")).isEqualTo(expected==null?"NOT_RECEIVED":"AVAILABLE");
        if(expected==null)assertThat(detail.get("durationText")).isEqualTo("缺数");
    }
    @Test void receivedEventSpanCannotHideOneUnknownTurn() { assertDuration(null,List.of(turn(1,6604L),turn(2,null)));assertThat(session.getDurationMs()).isEqualTo(5893L);assertThat(session.getDurationSeconds()).isEqualTo(5L); }
    @Test void missingFirstTurnAlsoCannotUseTheSecondOrSecondsFallback() { assertDuration(null,List.of(turn(1,null),turn(2,600L))); }
    @Test void allMissingTurnsCannotUseTheEventSpan() { assertDuration(null,List.of(turn(1,null),turn(2,null))); }
    @Test void missingProjectedTurnRefusesEvenIfTheReturnedOneIsKnown() { assertDuration(null,List.of(turn(1,600L))); }
    @Test void declaredTurnsCannotFallBackWhenNoRowsWereReturned() { assertDuration(null,List.of()); }
    @Test void negativeTurnIsNotMeasuredZero() { assertDuration(null,List.of(turn(1,-1L),turn(2,10L))); }
    @Test void sumOverflowIsUnavailableInsteadOfWrapping() { session.setDurationMs(Long.MAX_VALUE);assertDuration(null,List.of(turn(1,Long.MAX_VALUE),turn(2,1L))); }
    @Test void aggregateBelowKnownSumIsNotSilentlyRaised() { assertDuration(null,List.of(turn(1,6604L),turn(2,100L)));assertThat(session.getDurationMs()).isEqualTo(5893L); }
    @Test void completeSourceKeepsExistingAggregateIncludingItsEstablishedIdleSpan() { assertDuration(5893L,List.of(turn(1,600L),turn(2,700L))); }
    @Test void explicitAllZeroRemainsAvailableZero() { session.setDurationMs(0L);assertDuration(0L,List.of(turn(1,0L),turn(2,0L)));assertThat(service.getSessionDetail(session).get("durationText")).isEqualTo("0ms"); }
    @Test void noAggregateDoesNotInventTheKnownSum() { session.setDurationMs(null);session.setDurationSeconds(null);assertDuration(null,List.of(turn(1,600L),turn(2,700L))); }
    @Test void secondsCompatibilityRequiresCompleteTurns() { session.setDurationMs(null);assertDuration(5000L,List.of(turn(1,600L),turn(2,700L))); }
    @Test void invalidSecondsCannotOverflowIntoAnAvailableNumber() { session.setDurationMs(null);session.setDurationSeconds(Long.MAX_VALUE);assertDuration(null,List.of(turn(1,1L),turn(2,1L))); }
    @Test void negativeAggregateRemainsUnavailable() { session.setDurationMs(-1L);assertDuration(null,List.of(turn(1,0L),turn(2,0L))); }
    @Test void aForeignProducerCannotSupplyThisIdentityDuration() { var foreign=turn(2,1L);foreign.setProducer("foreign");assertDuration(null,List.of(turn(1,1L),foreign)); }
    @Test void independentLegacyProjectionWithoutDeclaredTurnsIsRetained() { session.setTurnCount(0);assertDuration(5893L,List.of()); }
}
