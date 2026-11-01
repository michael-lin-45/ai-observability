package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.SourceCapabilityRegistry;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.repository.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class FieldEvidenceReadProjectionTest {
    @Test void receivedSessionZeroDurationIsNotMissingEvidence() {
        var row=row("system-a"); row.setDurationMs(0L);
        var detail=new ObjectMapper().valueToTree(service().getSessionDetail(row));
        assertThat(detail.path("duration").asLong()).isZero();
        assertThat(detail.at("/fieldEvidence/duration/status").asText()).isEqualTo("AVAILABLE");
        assertThat(detail.at("/fieldEvidence/tokens/status").asText()).isEqualTo("NOT_RECEIVED");
    }

    @Test void receivedTurnIdentityDurationAndRealZeroTokenHaveAvailableEvidence() {
        var turns=mock(SessionTurnRepository.class);
        var service=new SessionService(mock(SessionRepository.class),turns,mock(SpanRepository.class));
        var turn=SessionTurn.builder().systemKey("system-a").producer("fixture-owner").sessionId("same-id")
                .turnId("trusted-turn").turnNumber(1).traceId("a".repeat(32)).durationMs(12L).tokens(0).build();
        when(turns.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc("system-a","fixture-owner","same-id"))
                .thenReturn(java.util.List.of(turn));
        var detail=new ObjectMapper().valueToTree(service.getSessionDetail(row("system-a")));
        for(String field:java.util.List.of("traceId","duration","tokens"))
            assertThat(detail.at("/turns/0/fieldEvidence/"+field+"/status").asText()).as(field).isEqualTo("AVAILABLE");
        assertThat(detail.at("/turns/0/fieldEvidence/ttft/status").asText()).isEqualTo("NOT_RECEIVED");
    }

    @Test void invalidNegativeDurationDoesNotBecomeAvailable() {
        var row=row("system-a");row.setDurationMs(-1L);
        var detail=new ObjectMapper().valueToTree(service().getSessionDetail(row));
        assertThat(detail.at("/fieldEvidence/duration/status").asText()).isNotEqualTo("AVAILABLE");
    }

    @Test void receivedAuthorizedValueWinsOverAnOldUnsupportedDeclarationOnlyForThatField() {
        var service=service();
        ReflectionTestUtils.setField(service,"sourceCapabilities",new SourceCapabilityRegistry(
                "{\"system-a\":{\"sessions\":{\"status\":\"NOT_IMPLEMENTED\",\"reason\":\"UPSTREAM_SIGNAL_ABSENT\"}}}",new ObjectMapper()));
        var row=row("system-a"); row.setDurationMs(5L);
        var detail=new ObjectMapper().valueToTree(service.getSessionDetail(row));
        assertThat(detail.at("/fieldEvidence/duration/status").asText()).isEqualTo("AVAILABLE");
        assertThat(detail.at("/fieldEvidence/tokens/status").asText()).isEqualTo("NOT_IMPLEMENTED");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"", "bad", "99999999"})
    void fallbackTtftWithoutValidFirstTokenSourceIsNotUpgraded(String firstToken) throws Exception {
        var spans=mock(SpanRepository.class);
        var root=new com.observability.model.SpanEntity();
        root.setTraceId("evidence-trace");root.setSystemKey("system-a");root.setSpanId("root");
        root.setOperationName("HTTP POST");root.setKind("SERVER");
        root.setStartTime(java.time.Instant.EPOCH);root.setEndTime(java.time.Instant.EPOCH.plusMillis(1000));root.setDurationMs(1000L);root.setAttributes("{}");
        var llm=new com.observability.model.SpanEntity();
        llm.setTraceId("evidence-trace");llm.setSystemKey("system-a");llm.setSpanId("llm");llm.setParentSpanId("root");
        llm.setOperationName("llm:x");llm.setKind("INTERNAL");
        llm.setStartTime(java.time.Instant.EPOCH.plusMillis(100));llm.setEndTime(java.time.Instant.EPOCH.plusMillis(300));llm.setDurationMs(200L);
        llm.setAttributes(new ObjectMapper().writeValueAsString(firstToken.isEmpty()?Map.of():Map.of("llm.first_token_time",firstToken)));
        when(spans.findByTraceIdOrderByStartTimeAsc("evidence-trace")).thenReturn(java.util.List.of(root,llm));
        var service=new TraceQueryService(spans,mock(SessionRepository.class),mock(SessionTurnRepository.class),mock(RedisMetricsService.class),new ObjectMapper());
        var detail=service.getTraceDetail("evidence-trace");
        assertThat(detail.getTtftMs()).as("existing lower-bound formula is preserved").isEqualTo(100L);
        assertThat(new ObjectMapper().valueToTree(detail).at("/fieldEvidence/ttft/status").asText()).isNotEqualTo("AVAILABLE");
    }
    @Test void missingSupportedSamplesHaveExplicitNotReceivedEvidence() {
        var service = service();
        Session row = row("system-a");
        Map<String,Object> detail = service.getSessionDetail(row);
        assertThat(detail.get("fieldEvidence")).isNotNull();
        assertThat(new ObjectMapper().valueToTree(detail).at("/fieldEvidence/tokens/status").asText())
                .isEqualTo("NOT_RECEIVED");
        assertThat(detail.get("tokens")).isNull();
    }

    @Test void explicitUnsupportedDeclarationSurvivesWithoutGuessingFromSystemName() {
        var service = service();
        ReflectionTestUtils.setField(service, "sourceCapabilities", new SourceCapabilityRegistry(
                "{\"system-a\":{\"sessions\":{\"status\":\"NOT_IMPLEMENTED\",\"reason\":\"UPSTREAM_SIGNAL_ABSENT\"}}}", new ObjectMapper()));
        var json = new ObjectMapper().valueToTree(service.getSessionDetail(row("system-a")));
        assertThat(json.at("/fieldEvidence/tokens/status").asText()).isEqualTo("NOT_IMPLEMENTED");
        assertThat(json.at("/fieldEvidence/tokens/reason").asText()).isEqualTo("UPSTREAM_SIGNAL_ABSENT");
    }

    @Test void equalMissingReasonsAreStableAcrossTwoSystemIdentities() {
        var service = service();
        assertThat(service.getSessionDetail(row("system-a")).get("fieldEvidence")).isNotNull()
                .isEqualTo(service.getSessionDetail(row("system-b")).get("fieldEvidence"));
    }

    @Test void absentTokenSideIsNotTurnedIntoZero() {
        var service = new TraceQueryService(mock(SpanRepository.class), mock(SessionRepository.class),
                mock(SessionTurnRepository.class), mock(RedisMetricsService.class), new ObjectMapper());
        com.observability.dto.TokenBreakdownVO token = ReflectionTestUtils.invokeMethod(service, "parseTokenBreakdown",
                "{\"gen_ai.usage.input_tokens\":7}");
        assertThat(token.getInputTokens()).isEqualTo(7);
        assertThat(token.getOutputTokens()).isNull();
    }

    private SessionService service() {return new SessionService(mock(SessionRepository.class), mock(SessionTurnRepository.class), mock(SpanRepository.class));}
    private Session row(String key) {
        Session row = new Session();row.setSystemKey(key);row.setProducer("fixture-owner");row.setSessionId("same-id");
        row.setTotalTokens(null);row.setDurationMs(null);return row;
    }
}
