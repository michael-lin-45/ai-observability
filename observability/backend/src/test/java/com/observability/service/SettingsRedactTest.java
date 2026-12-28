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
import org.springframework.core.env.Environment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SettingsRedactTest {

    @Test
    void redactUserDataDefaultsFalseAndRoundTrips() {
        SettingsService settings = new SettingsService(mock(Environment.class));
        assertThat(settings.isRedactUserData()).isFalse();
        settings.setRedactUserData(true);
        assertThat(settings.isRedactUserData()).isTrue();
        assertThat(settings.getCollectionConfig().get("redactUserData")).isEqualTo(true);
    }

    @Test
    void privacySettingSurvivesServiceRestart() {
        var database = new org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder()
                .setType(org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType.H2)
                .generateUniqueName(true).build();
        try {
            var jdbc = new org.springframework.jdbc.core.JdbcTemplate(database);
            var first = new SettingsService(null);
            first.setJdbcTemplate(jdbc);
            first.loadExcludedFromAll();
            first.setRedactUserData(true);

            var restarted = new SettingsService(null);
            restarted.setJdbcTemplate(jdbc);
            restarted.loadExcludedFromAll();
            assertThat(restarted.isRedactUserData()).isTrue();

            restarted.setRedactUserData(false);
            first.loadExcludedFromAll();
            assertThat(first.isRedactUserData()).isFalse();
        } finally {
            database.shutdown();
        }
    }

    @Test
    void prodProfileDefaultRedactUserDataTrue() {
        Environment env = mock(Environment.class);
        org.mockito.Mockito.when(env.getProperty("obs.redact-user-data", Boolean.class, Boolean.FALSE))
                .thenReturn(Boolean.TRUE);
        SettingsService settings = new SettingsService(env);
        assertThat(settings.isRedactUserData()).isTrue();
    }

    @Test
    void traceQueryAlwaysProtectsIdentitiesAndRedactsAmountWhenEnabled() throws Exception {
        SettingsService settings = new SettingsService(mock(Environment.class));
        TraceQueryService service = new TraceQueryService(
                mock(SpanRepository.class),
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                new ObjectMapper(),
                settings);
        SpanEntity entity = ioSpan("帮我给 13800138000 转账");
        entity.setIoPromptMasked("帮我给 13800138000 转账金额 20000 元");

        Method mapper = TraceQueryService.class.getDeclaredMethod("entityToVO", SpanEntity.class);
        mapper.setAccessible(true);

        SpanNodeVO raw = (SpanNodeVO) mapper.invoke(service, entity);
        assertThat(raw.getIoPrompt()).contains("138****8000", "20000").doesNotContain("13800138000");

        settings.setRedactUserData(true);
        SpanNodeVO masked = (SpanNodeVO) mapper.invoke(service, entity);
        assertThat(masked.getIoPrompt()).contains("138****8000");
        assertThat(masked.getIoPrompt()).doesNotContain("13800138000", "20000");
        assertThat(masked.getAttributes().get("ai.io.prompt")).contains("138****8000");
        assertThat(masked.getAttributes().get("ai.io.prompt")).doesNotContain("13800138000", "20000");
    }

    @Test
    void graphNodeInputFallsBackWhenAiIoPromptMissing() throws Exception {
        TraceQueryService service = new TraceQueryService(
                mock(SpanRepository.class),
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                new ObjectMapper());
        SpanEntity entity = new SpanEntity();
        entity.setSpanId("n1");
        entity.setOperationName("agent.graph.node executeTransfer");
        entity.setKind("INTERNAL");
        entity.setStartTime(Instant.parse("2026-09-06T00:00:00Z"));
        entity.setEndTime(Instant.parse("2026-09-06T00:00:00.003Z"));
        entity.setDurationMs(3L);
        entity.setAttributes("{\"graph.node.id\":\"executeTransfer\","
                + "\"graph.node.input\":\"{\\\"receiver\\\":\\\"张三\\\",\\\"amount\\\":\\\"100\\\"}\","
                + "\"graph.node.output\":\"{\\\"outcome\\\":\\\"OK\\\"}\"}");

        Method mapper = TraceQueryService.class.getDeclaredMethod("entityToVO", SpanEntity.class);
        mapper.setAccessible(true);
        SpanNodeVO vo = (SpanNodeVO) mapper.invoke(service, entity);
        assertThat(vo.getIoPrompt()).contains("张三");
        assertThat(vo.getIoResponse()).contains("OK");
    }

    private static SpanEntity ioSpan(String prompt) {
        SpanEntity entity = new SpanEntity();
        entity.setSpanId("llm-1");
        entity.setOperationName("L1:qwen3-30b-a3b");
        entity.setKind("INTERNAL");
        entity.setStartTime(Instant.parse("2026-09-06T00:00:00Z"));
        entity.setEndTime(Instant.parse("2026-09-06T00:00:02Z"));
        entity.setDurationMs(2000L);
        entity.setAttributes("{\"ai.io.prompt\":\"" + prompt + "\",\"ai.io.response\":\"好的\"}");
        return entity;
    }
}
