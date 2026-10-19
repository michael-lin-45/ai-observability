package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.SourceCapabilityRegistry;
import com.observability.model.Session;
import com.observability.repository.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FieldEvidenceReadProjectionTest {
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
