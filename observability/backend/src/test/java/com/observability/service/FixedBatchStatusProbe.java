package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceDetailVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Explicit M1 acceptance probe. Do not weaken the assertion to match the existing projection. */
class FixedBatchStatusProbe {
    @ParameterizedTest
    @ValueSource(strings={"unknown-a1","unknown-a2","unknown-b1","unknown-b2","WAITING_USER","CANCELLED","disconnected"})
    void unconfirmedRootMustNotBeDisplayedAsNormal(String state) {
        var service = new TraceQueryService(mock(SpanRepository.class),mock(SessionRepository.class),
                mock(SessionTurnRepository.class),mock(RedisMetricsService.class),new ObjectMapper());
        var root = new SpanEntity();
        root.setTraceId(state);
        root.setSpanId("root");
        root.setKind("SERVER");
        root.setOperationName("chat");
        root.setStatusCode("UNSET");
        root.setStartTime(Instant.EPOCH);
        root.setEndTime(Instant.ofEpochMilli(10));
        root.setDurationMs(10L);
        root.setAttributes(state.startsWith("unknown") ? "{}" : "{\"workflow.status\":\""+state+"\"}");
        TraceDetailVO detail = ReflectionTestUtils.invokeMethod(service,"assembleTraceDetail",state,List.of(root));
        assertThat(root.getStatusCode()).isEqualTo("UNSET");
        assertThat(detail.getStatus()).as(state).doesNotContain("正常");
    }
}
