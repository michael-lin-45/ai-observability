package com.observability.process;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.ProcessEvidenceVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * typed Reader 的期限边界与同身份重复行规则（设计 §8.3、§9.2）。
 * 到期只表示不可读；CONFLICT / METADATA_UNAVAILABLE 均不返回过程内容。
 */
class ProcessEventReaderTest {

    private static final Instant NOW = Instant.parse("2026-11-08T10:00:00Z");
    private static final Instant EXPIRES = Instant.parse("2026-11-15T10:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper();
    private SpanRepository spanRepository;
    private ProcessEventValidator validator;
    private ProcessSourceProfile profile;
    private TraceProcessProperties properties;
    private ProcessEventReader reader;

    @BeforeEach
    void setUp() {
        spanRepository = mock(SpanRepository.class);
        validator = mock(ProcessEventValidator.class);
        profile = mock(ProcessSourceProfile.class);
        properties = mock(TraceProcessProperties.class);
        when(properties.isEnabled()).thenReturn(true);
        when(profile.isConfigured()).thenReturn(false);
        when(validator.validateForRead(any(), any(), any())).thenReturn(
                new ProcessEventValidator.ReadOutcome(List.of(record("rec-1")), List.of(), List.of(64)));
        reader = new ProcessEventReader(spanRepository, validator, profile, properties, mapper);
    }

    @Test
    void 到期前一毫秒可读_到期时刻与之后不可读() {
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet()))
                .thenReturn(List.of(row("span-1", EXPIRES, "ACTIVE")));

        ProcessEvidenceVO before = reader.read("trace-1", Set.of("crm"), EXPIRES.minusMillis(1));
        assertThat(before.captureState()).isEqualTo(ProcessEventReader.CAPTURED);
        assertThat(before.records()).hasSize(1);
        assertThat(before.reasonCodes()).contains(ProcessEventReader.NONE);

        ProcessEvidenceVO at = reader.read("trace-1", Set.of("crm"), EXPIRES);
        assertThat(at.captureState()).isEqualTo(ProcessEventReader.EXPIRED);
        assertThat(at.records()).isEmpty();
        assertThat(at.reasonCodes()).contains(ProcessEventValidator.RETENTION_EXPIRED);

        ProcessEvidenceVO after = reader.read("trace-1", Set.of("crm"), EXPIRES.plusMillis(1));
        assertThat(after.captureState()).isEqualTo(ProcessEventReader.EXPIRED);
        assertThat(after.records()).isEmpty();
    }

    @Test
    void reasoningCaptureRequiresModelStageForTheActualTraceSystem() {
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet()))
                .thenReturn(List.of(row("span-1", "{}")));
        var callOnly = new ProcessSourceProfile.Source("crm", "crm", "crm", "scope", "1", "SAA",
                Set.of("SPRING_MODEL"), Set.of("MODEL_CALL"), null);
        var otherSystem = new ProcessSourceProfile.Source("other", "other", "other", "scope", "1", "SAA",
                Set.of("SPRING_MODEL"), Set.of("MODEL_STAGE"), null);
        when(profile.sources()).thenReturn(List.of(callOnly, otherSystem));
        var noStage = reader.read("trace-1", Set.of("crm", "other"), NOW);
        assertThat(noStage.capabilities().reasoningCaptureEnabled()).isFalse();
        assertThat(noStage.records()).isEmpty();

        var registered = new ProcessSourceProfile.Source("crm", "crm", "crm", "scope", "1", "SAA",
                Set.of("SPRING_MODEL"), Set.of("MODEL_STAGE"), null);
        when(profile.sources()).thenReturn(List.of(registered));
        assertThat(reader.read("trace-1", Set.of("crm"), NOW).capabilities().reasoningCaptureEnabled()).isTrue();
        when(properties.isEnabled()).thenReturn(false);
        var disabled = reader.read("trace-1", Set.of("crm"), NOW);
        assertThat(disabled.capabilities().reasoningCaptureEnabled()).isFalse();
        assertThat(disabled.captureState()).isEqualTo(ProcessEventReader.DISABLED);
    }

    @Test
    void 同身份重复行即使内容一致也始终冲突且不返回内容() {
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet()))
                .thenReturn(List.of(
                        row("span-1", EXPIRES, "ACTIVE"),
                        row("span-1", EXPIRES.plusSeconds(3600), "ACTIVE")));

        ProcessEvidenceVO result = reader.read("trace-1", Set.of("crm"), NOW);

        assertThat(result.captureState()).isEqualTo(ProcessEventReader.CONFLICT);
        assertThat(result.records()).isEmpty();
        assertThat(result.reasonCodes()).contains(ProcessEventReader.IDENTITY_CONFLICT);
    }

    @Test
    void 重复行中任一行到期优先判定为到期() {
        Instant earlier = NOW.minusSeconds(1);
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet()))
                .thenReturn(List.of(
                        row("span-1", earlier, "ACTIVE"),
                        row("span-1", EXPIRES, "ACTIVE")));

        ProcessEvidenceVO result = reader.read("trace-1", Set.of("crm"), NOW);

        assertThat(result.captureState()).isEqualTo(ProcessEventReader.EXPIRED);
        assertThat(result.records()).isEmpty();
        assertThat(result.reasonCodes()).contains(ProcessEventValidator.RETENTION_EXPIRED);
    }

    @Test
    void 重复行缺元数据时不返回过程内容() {
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet()))
                .thenReturn(List.of(
                        row("span-1", EXPIRES, "ACTIVE"),
                        rowWithoutMetadata("span-1")));

        ProcessEvidenceVO result = reader.read("trace-1", Set.of("crm"), NOW);

        assertThat(result.records()).isEmpty();
        assertThat(result.reasonCodes()).contains(ProcessEventReader.METADATA_UNAVAILABLE);
    }

    @Test
    void 清理状态CLEANED视为到期而非已删除() {
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet()))
                .thenReturn(List.of(row("span-1", EXPIRES, "CLEANED")));

        ProcessEvidenceVO result = reader.read("trace-1", Set.of("crm"), NOW);

        assertThat(result.captureState()).isEqualTo(ProcessEventReader.EXPIRED);
        assertThat(result.records()).isEmpty();
    }

    @Test
    void 元数据标记冲突时不返回内容() throws Exception {
        ObjectNode meta = metadata(EXPIRES, "ACTIVE");
        meta.set("conflicts", mapper.createArrayNode().add(mapper.createObjectNode().put("reason", "IDENTITY_CONFLICT")));
        String attributes = wrap(meta);
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet()))
                .thenReturn(List.of(row("span-1", attributes)));

        ProcessEvidenceVO result = reader.read("trace-1", Set.of("crm"), NOW);

        assertThat(result.captureState()).isEqualTo(ProcessEventReader.CONFLICT);
        assertThat(result.records()).isEmpty();
        assertThat(result.reasonCodes()).contains(ProcessEventReader.IDENTITY_CONFLICT);
    }

    @Test
    void 无过程行时按开关给出禁用或源端未上报() {
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet())).thenReturn(List.of());

        ProcessEvidenceVO enabled = reader.read("trace-1", Set.of("crm"), NOW);
        assertThat(enabled.captureState()).isEqualTo(ProcessEventReader.UNAVAILABLE);
        assertThat(enabled.reasonCodes()).contains(ProcessEventReader.SOURCE_NOT_EMITTED);

        when(properties.isEnabled()).thenReturn(false);
        ProcessEvidenceVO disabled = reader.read("trace-1", Set.of("crm"), NOW);
        assertThat(disabled.captureState()).isEqualTo(ProcessEventReader.DISABLED);
        assertThat(disabled.reasonCodes()).contains(ProcessEventReader.CAPTURE_DISABLED);
    }

    @Test
    void 原生推理能力恒为NOT_PROVEN() {
        when(spanRepository.findByTraceIdInAndSystemKeyIn(anyList(), anySet()))
                .thenReturn(List.of(row("span-1", EXPIRES, "ACTIVE")));

        ProcessEvidenceVO result = reader.read("trace-1", Set.of("crm"), NOW);

        assertThat(result.capabilities().nativeReasoning()).isEqualTo("NOT_PROVEN");
        assertThat(result.retention().expiresAt()).isEqualTo(EXPIRES.toString());
        assertThat(result.retention().evaluatedAt()).isEqualTo(NOW.toString());
    }

    private SpanEntity row(String spanId, Instant expiresAt, String cleanupState) {
        return row(spanId, attributesOf(expiresAt, cleanupState));
    }

    private SpanEntity row(String spanId, String attributes) {
        SpanEntity row = new SpanEntity();
        row.setTraceId("trace-1");
        row.setSpanId(spanId);
        row.setSystemKey("crm");
        row.setServiceName("svc");
        row.setStartTime(NOW);
        row.setAttributes(attributes);
        return row;
    }

    private SpanEntity rowWithoutMetadata(String spanId) {
        return row(spanId, "{\"http.method\":\"POST\"}");
    }

    private String attributesOf(Instant expiresAt, String cleanupState) {
        try {
            return wrap(metadata(expiresAt, cleanupState));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private ObjectNode metadata(Instant expiresAt, String cleanupState) {
        ObjectNode meta = mapper.createObjectNode();
        meta.put("schema_version", ProcessVocabulary.SCHEMA_VERSION);
        meta.put("expires_at", expiresAt.toString());
        meta.put("process_payload_sha256", "0123456789abcdef".repeat(4));
        meta.put("template_version", ProcessVocabulary.TEMPLATE_VERSION);
        meta.put("cleanup_state", cleanupState);
        meta.set("conflicts", mapper.createArrayNode());
        return meta;
    }

    private String wrap(ObjectNode meta) throws Exception {
        ObjectNode root = mapper.createObjectNode();
        root.put(ProcessVocabulary.SERVER_METADATA_KEY, mapper.writeValueAsString(meta));
        return mapper.writeValueAsString(root);
    }

    private ProcessEventValidator.ValidatedRecord record(String recordId) {
        return new ProcessEventValidator.ValidatedRecord(
                recordId, "SPRING_RULE", "RULE_RESULT", "RULE_EVALUATED", "inv-1", "1", "RULE_EVALUATED",
                "subject", "R-TRANSFER-LIMIT", "GREATER_THAN", "MATCH", null, null, null,
                null, null, null, 0L, "{}");
    }
}
