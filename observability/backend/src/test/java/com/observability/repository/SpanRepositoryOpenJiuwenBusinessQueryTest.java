package com.observability.repository;

import com.observability.model.SpanEntity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class SpanRepositoryOpenJiuwenBusinessQueryTest {

    private static final Instant START = Instant.parse("2026-09-28T10:00:00Z");

    @Autowired
    private SpanRepository repository;

    @Test
    void candidateQueriesIncludeOpenJiuwenInvokeSpansButNotUnmarkedComponents() {
        String jiuwenTraceId = "a8eb598e7dfd75e9b930742331acbe42";
        String genericTraceId = "c8eb598e7dfd75e9b930742331acbe42";
        repository.saveAll(List.of(
                // Match the Java tracer's actual underscore key plus the shared GenAI semantic marker.
                span(jiuwenTraceId, "jiuwen-tool", "component.81df", "{\"gen_ai.system\":\"openjiuwen\",\"openjiuwen.invoke_id\":\"81df\",\"gen_ai.operation.name\":\"execute_tool\"}"),
                span(genericTraceId, "generic-start", "component.start", "{}")));
        repository.flush();

        assertThat(repository.findBusinessTraceIdsSince(Instant.EPOCH, 100))
                .contains(jiuwenTraceId)
                .doesNotContain(genericTraceId);

        List<Object[]> page = repository.findBusinessTracePageSince(Instant.EPOCH, 20, 0);
        assertThat(page).hasSize(1);
        assertThat(page.get(0)[0]).isEqualTo(jiuwenTraceId);
        assertThat(((Number) page.get(0)[1]).longValue()).isEqualTo(1L);
    }

    private static SpanEntity span(String traceId, String spanId, String operationName, String attributes) {
        SpanEntity span = new SpanEntity();
        span.setTraceId(traceId);
        span.setSpanId(spanId);
        span.setSystemKey("openjiuwen-java");
        span.setServiceName("openjiuwen-java-e2e");
        span.setOperationName(operationName);
        span.setKind("INTERNAL");
        span.setStartTime(START);
        span.setEndTime(START.plusMillis(20));
        span.setDurationMs(20L);
        span.setStatusCode("OK");
        span.setAttributes(attributes);
        return span;
    }
}
