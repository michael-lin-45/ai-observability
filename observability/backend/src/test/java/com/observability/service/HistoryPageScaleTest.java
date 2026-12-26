package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceListVO;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class HistoryPageScaleTest {
    @Autowired SessionRepository sessions;
    @Autowired SessionTurnRepository turns;
    @Autowired SpanRepository spans;
    @Autowired EntityManager em;

    @Test
    @SuppressWarnings("unchecked")
    void historyPagesKeepFullCountsAndLongSessionTokensAcrossSpanBatches() {
        var origin = Instant.parse("2025-01-01T00:00:00Z");
        var scope = new SystemQueryScope(null, Set.of("mbank-demo"));
        for (int i = 0; i < 1202; i++) {
            String system = i == 1201 ? "other" : "mbank-demo";
            String sid = "session-" + (i == 1201 ? 0 : i);
            var at = origin.plusSeconds(i * 600L);
            int count = i == 0 ? 300 : 1;
            sessions.save(Session.builder().systemKey(system).producer("bank").sessionId(sid)
                    .startTime(at).endTime(at.plusSeconds(count)).turnCount(count).userId("user")
                    .status("completed").build());
            for (int n = 1; n <= count; n++) {
                String trace = "%032x".formatted(i * 1000 + n);
                turns.save(SessionTurn.builder().systemKey(system).producer("bank").sessionId(sid)
                        .turnId("turn-" + i + "-" + n).turnNumber(n).timestamp(at.plusSeconds(n))
                        .status("completed").durationMs(10L).intent("WEALTH").traceId(trace)
                        .userMessage("x".repeat(512)).aiResponse("y".repeat(512)).build());
                var span = new SpanEntity();
                span.setSystemKey(system);
                span.setTraceId(trace);
                span.setSpanId(trace.substring(16));
                span.setStartTime(at.plusSeconds(n));
                span.setEndTime(at.plusSeconds(n).plusMillis(10));
                span.setDurationMs(10L);
                span.setOperationName("L0-DomainRouter");
                span.setServiceName("bank");
                span.setKind("INTERNAL");
                span.setStatusCode("OK");
                span.setAttributes("{\"intent\":\"WEALTH\",\"user_id\":\"user\",\"ai.token.input\":2,\"ai.token.output\":1}");
                spans.save(span);
            }
        }
        em.flush();
        em.clear();
        var sessionQuery = new SessionService(sessions, turns, spans);
        var traceQuery = new TraceQueryService(spans, sessions, turns, mock(RedisMetricsService.class), new ObjectMapper());
        long start = System.nanoTime();
        var page = sessionQuery.listSessions(null, null, null, null, null, null, null, null, 5, 200, scope);
        var tail = sessionQuery.listSessions(null, null, null, null, null, null, null, null, 6, 200, scope);
        long middle = System.nanoTime();
        assertThat(page.get("totalElements")).isEqualTo(1201L);
        assertThat((List<?>) page.get("content")).hasSize(200);
        var last = (List<Map<String, Object>>) tail.get("content");
        assertThat(last).hasSize(1);
        assertThat(last.get(0)).containsEntry("sessionId", "session-0")
                .containsEntry("tokens", 900L).containsEntry("tokenSource", "TRACE_TELEMETRY");
        var tracePage = traceQuery.listTracesPaginated(null, null, null, null, null,
                null, null, 500, 7, 200, scope);
        long end = System.nanoTime();
        assertThat(((Number) tracePage.get("totalElements")).longValue()).isEqualTo(1500L);
        var traceRows = (List<TraceListVO>) tracePage.get("content");
        assertThat(traceRows).hasSize(100).allMatch(t -> "mbank-demo".equals(t.getSystemKey()));
        assertThat(traceRows.get(99).getTraceId()).isEqualTo("%032x".formatted(1));
        System.out.printf("History H2 sessions=1201 pages=5,6 ms=%d traces=1500 page=7 ms=%d%n",
                (middle - start) / 1_000_000, (end - middle) / 1_000_000);
    }
}
