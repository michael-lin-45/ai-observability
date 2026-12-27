package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import com.observability.session.SessionEventIngestRequest;
import com.observability.session.SessionFactEvent;
import com.observability.session.SessionFactEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExactEntryTurnTest {
    @Test void joinsOnlyOneConnectedRegisteredEntryAndCarriesEveryStart() {
        var turns = mock(SessionTurnRepository.class);
        var repo = mock(SpanRepository.class);
        var service = new TraceQueryService(repo, mock(SessionRepository.class), turns,
                mock(RedisMetricsService.class), new ObjectMapper());
        var directory = mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(new RegisteredSystem("demo", "p", Set.of("edge"), "demo", "ACTIVE")));
        when(directory.systemKeyForProducer("edge")).thenReturn(Optional.of("demo"));
        ReflectionTestUtils.setField(service, "systemDirectory", directory);
        SpanEntity root = span("r", "edge", null, 0);
        root.setAttributes("{\"session.id\":\"sid\",\"session_id\":\"sid\",\"turn.id\":\"turn\",\"obs.producer\":\"edge\"}");
        SpanEntity child = span("c", "worker", "r", 4258);
        var spans = List.of(root, child);
        when(repo.findByTraceIdOrderByStartTimeAsc("trace")).thenReturn(spans);
        var one = new SessionTurn();
        one.setSystemKey("demo");
        one.setProducer("edge");
        one.setSessionId("sid");
        one.setTurnId("turn");
        one.setTraceId("trace");
        one.setUserMessage("original");
        when(turns.findBySystemKeyAndProducerAndSessionIdAndTraceId("demo","edge","sid","trace")).thenReturn(List.of(one));
        assertThat(service.exactEntryTurn(spans, "trace", "sid")).isSameAs(one);
        var detail = service.findTraceDetailForRead("trace", new SystemQueryScope(null, Set.of("demo"))).detail();
        assertThat(detail.getInputText()).isEqualTo("original");
        assertThat(detail.getCollectedSpans()).extracting("startEpochMs").containsExactly(100000L, 104258L);
        child.setAttributes("{\"turn_id\":\"other\"}");
        assertThat(service.exactEntryTurn(spans, "trace", "sid")).isNull();
        child.setAttributes("{}");
        child.setParentSpanId("lost");
        assertThat(service.exactEntryTurn(spans, "trace", "sid")).isNull();
        child.setParentSpanId("r");
        child.setSystemKey("other");
        assertThat(service.exactEntryTurn(spans, "trace", "sid")).isNull();
        child.setSystemKey("demo");
        when(turns.findBySystemKeyAndProducerAndSessionIdAndTraceId("demo","edge","sid","trace")).thenReturn(List.of(one,one));
        assertThat(service.exactEntryTurn(spans, "trace", "sid")).isNull();
    }

    private SpanEntity span(String id, String service, String parent, long start) {
        var span = new SpanEntity();
        span.setServiceName(service);
        span.setSystemKey("demo");
        span.setTraceId("trace");
        span.setSpanId(id);
        span.setParentSpanId(parent);
        span.setKind("SERVER");
        span.setOperationName("POST /chat");
        span.setStartTime(Instant.ofEpochMilli(100000 + start));
        span.setDurationMs(parent == null ? 4486L : 184L);
        span.setEndTime(span.getStartTime().plusMillis(span.getDurationMs()));
        return span;
    }
}
