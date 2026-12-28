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

    /**
     * 本夹具的 span 全部写在 {@code openjiuwen-java} 上，因此它自己声明这一份授权集合。
     * 列表读路径的 {@code :systemKeys} 是必填项，服务端默认不是「全部系统」。
     */
    private static final List<String> GRANTED_SYSTEMS = List.of("openjiuwen-java");

    @Test
    void analyticsOmitsPayloadsAndPreservesModelAttributes() {
        SpanEntity model = span("analytics", "s1", "chat", "{\"ai.token.total\":42}");
        model.setIoPromptMasked("input");
        model.setGraphNodeOutput("output");
        repository.saveAndFlush(model);
        var rows = repository.findModelAnalyticsSpans(GRANTED_SYSTEMS, START.minusSeconds(60), START.plusSeconds(60));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getAttributes()).isEqualTo(model.getAttributes());
        assertThat(rows.get(0).getIoPromptMasked()).isNull();
        assertThat(rows.get(0).getGraphNodeOutput()).isNull();
        assertThat(repository.findModelAnalyticsSpans(List.of("other"), START.minusSeconds(60), START.plusSeconds(60))).isEmpty();
    }

    @Test
    void persistenceDerivesCandidateFromStoredValuesAndRecomputesWhenSemanticsChange() {
        SpanEntity business=repository.saveAndFlush(span("projection-business", "s1", "opaque", "{\"ai.span.kind\":\"RAG\"}"));
        SpanEntity noise=repository.saveAndFlush(span("projection-noise", "s2", "scheduler", "{}"));
        assertThat(business.getBusinessCandidateV1()).isTrue();
        assertThat(noise.getBusinessCandidateV1()).isFalse();
        business.setAttributes("{}"); repository.saveAndFlush(business);
        assertThat(business.getBusinessCandidateV1()).isFalse();
        assertThat(repository.findBusinessTraceIdsSince(Instant.EPOCH,100,GRANTED_SYSTEMS)).isEmpty();
        noise.setOperationName("L0:now-business"); repository.saveAndFlush(noise);
        assertThat(noise.getBusinessCandidateV1()).isTrue();
        assertThat(repository.findBusinessTraceIdsSinceLegacy(Instant.EPOCH,100,GRANTED_SYSTEMS))
                .containsExactly("projection-noise");
    }

    @Test
    void candidateQueriesIncludeOpenJiuwenInvokeSpansButNotUnmarkedComponents() {
        String jiuwenTraceId = "a8eb598e7dfd75e9b930742331acbe42";
        String genericTraceId = "c8eb598e7dfd75e9b930742331acbe42";
        repository.saveAll(List.of(
                // Match the Java tracer's actual underscore key plus the shared GenAI semantic marker.
                span(jiuwenTraceId, "jiuwen-tool", "component.81df", "{\"gen_ai.system\":\"openjiuwen\",\"openjiuwen.invoke_id\":\"81df\",\"gen_ai.operation.name\":\"execute_tool\"}"),
                span(genericTraceId, "generic-start", "component.start", "{}")));
        repository.flush();

        assertThat(repository.findBusinessTraceIdsSince(Instant.EPOCH, 100, GRANTED_SYSTEMS))
                .contains(jiuwenTraceId)
                .doesNotContain(genericTraceId);

        List<Object[]> page = repository.findBusinessTracePageSince(Instant.EPOCH, 20, 0, GRANTED_SYSTEMS);
        assertThat(page).hasSize(1);
        assertThat(page.get(0)[0]).isEqualTo(jiuwenTraceId);
        assertThat(((Number) page.get(0)[1]).longValue()).isEqualTo(1L);
    }

    /**
     * 同一形状的谓词收窄：授权集合里不含该系统的 span，其 traceId 不得被枚举出来（列表泄漏判据的
     * SQL 侧证明，由 Trace 纵切面的服务级用例配套覆盖）。
     */
    @Test
    void aGrantThatDoesNotCoverTheSpanSystemEnumeratesNothing() {
        repository.saveAndFlush(span("d8eb598e7dfd75e9b930742331acbe42", "other-tool", "component.9",
                "{\"gen_ai.operation.name\":\"execute_tool\"}"));

        assertThat(repository.findBusinessTraceIdsSince(Instant.EPOCH, 100, List.of("some-other-system")))
                .isEmpty();
        assertThat(repository.findBusinessTracePageSince(Instant.EPOCH, 20, 0, List.of("some-other-system")))
                .isEmpty();
        assertThat(repository.findTraceIdsByPrefix("d8eb598e", 10, List.of("some-other-system")))
                .isEmpty();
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
