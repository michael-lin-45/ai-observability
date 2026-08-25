package com.observability.service;

import java.lang.reflect.Method;
import java.time.Instant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.SpanNodeVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TraceGraphSpanProjectionTest {

    @Test
    void graphSemanticAttributesAreExposedSeparatelyFromOtelSpanKind() throws Exception {
        TraceQueryService service = new TraceQueryService(
                mock(SpanRepository.class),
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                new ObjectMapper());
        SpanEntity entity = new SpanEntity();
        entity.setSpanId("node-span");
        entity.setParentSpanId("run-span");
        entity.setOperationName("agent.graph.node extractParams");
        entity.setKind("INTERNAL");
        entity.setStartTime(Instant.parse("2026-08-25T03:21:44Z"));
        entity.setEndTime(Instant.parse("2026-08-25T03:21:44.310Z"));
        entity.setDurationMs(310L);
        entity.setAttributes("{"
                + "\"ai.span.kind\":\"GRAPH_NODE\","
                + "\"graph.id\":\"bank.transfer\","
                + "\"graph.run.id\":\"graph-run-91\","
                + "\"graph.node.id\":\"extractParams\","
                + "\"graph.node.outcome\":\"OK\"}");

        Method mapper = TraceQueryService.class.getDeclaredMethod("entityToVO", SpanEntity.class);
        mapper.setAccessible(true);
        SpanNodeVO result = (SpanNodeVO) mapper.invoke(service, entity);

        assertThat(result.getKind()).isEqualTo("INTERNAL");
        assertThat(result.getSpanKind()).isEqualTo("GRAPH_NODE");
        assertThat(result.getGraphId()).isEqualTo("bank.transfer");
        assertThat(result.getGraphRunId()).isEqualTo("graph-run-91");
        assertThat(result.getNodeId()).isEqualTo("extractParams");
        assertThat(result.getOutcome()).isEqualTo("OK");
    }
}
