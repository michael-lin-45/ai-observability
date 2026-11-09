package com.observability.process;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.ingest.IngestMaskingPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 设计 v0.8 §6.4 推理内容层闭集校验（单测，不构成正控）。
 *
 * <p>本测试只证明 REASONING_OBSERVED 的 content_* 字段规则可执行：
 * VENDOR_SUMMARY / CAPTURE_SUMMARY 可进本事件，事后解释与非摘要原文不可进；哈希必须自洽。</p>
 */
@DisplayName("推理元数据事件内容层校验（§6.4）")
class ProcessReasoningContentTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final ProcessEventValidator validator = new ProcessEventValidator(
            mock(ProcessSourceProfile.class), mock(IngestMaskingPolicy.class));

    @Test
    @DisplayName("VENDOR_SUMMARY 四要素齐全且哈希自洽：接受")
    void acceptsVendorSummary() {
        assertThat(validator.validateReasoningContent(readable("VENDOR_SUMMARY", "供应商摘要：关注回撤与流动性。"))).isTrue();
    }

    @Test
    @DisplayName("CAPTURE_SUMMARY 同样可进本事件：接受")
    void acceptsCaptureSummary() {
        assertThat(validator.validateReasoningContent(readable("CAPTURE_SUMMARY", "采集端摘要：2 个关注点。"))).isTrue();
    }

    @Test
    @DisplayName("POSTHOC_MODEL_EXPLANATION 不得冒充摘要：拒收")
    void rejectsPosthocExplanation() {
        assertThat(validator.validateReasoningContent(readable("POSTHOC_MODEL_EXPLANATION", "事后解释。"))).isFalse();
    }

    @Test
    @DisplayName("哈希与 content_text 不一致：拒收")
    void rejectsHashMismatch() {
        ObjectNode data = readable("VENDOR_SUMMARY", "摘要文本");
        data.with("content_sha256").put("value", "0".repeat(64));
        assertThat(validator.validateReasoningContent(data)).isFalse();
    }

    @Test
    @DisplayName("METADATA_ONLY 时夹带内容键：拒收")
    void rejectsContentKeysUnderMetadataOnly() {
        ObjectNode data = metadataOnly();
        data.set("content_text", typed("TEXT", "偷渡的原文"));
        assertThat(validator.validateReasoningContent(data)).isFalse();
    }

    @Test
    @DisplayName("显式 METADATA_ONLY 且无内容键：接受")
    void acceptsExplicitMetadataOnly() {
        assertThat(validator.validateReasoningContent(metadataOnly())).isTrue();
    }

    @Test
    @DisplayName("未知 content_state：拒收")
    void rejectsUnknownState() {
        ObjectNode data = metadataOnly();
        data.with("content_state").put("value", "RAW_TEXT");
        assertThat(validator.validateReasoningContent(data)).isFalse();
    }

    @Test
    @DisplayName("content_text 超过 256 字符：拒收")
    void rejectsOversizedContent() {
        assertThat(validator.validateReasoningContent(readable("CAPTURE_SUMMARY", "字".repeat(300)))).isFalse();
    }

    @Test
    void controlledSummaryRequiresPinnedSourceAndRejectsDisguisedRawContent() {
        String ref = "a".repeat(64);
        var event = mapper.createObjectNode().put("implementation_ref", ref);
        var source = new ProcessSourceProfile.Source("demo", "producer", "service", "scope", "1", "SAA",
                java.util.Set.of("SPRING_MODEL"), java.util.Set.of("MODEL_STAGE"), ref,
                "CAPTURE_SUMMARY", "saa-recommend-topics-v1");
        var ctx = new ProcessEventValidator.SpanContext("demo", "service", "scope", "1", "span");
        var summary = readable("CAPTURE_SUMMARY", "推理片段提及：风险承受能力、波动风险。");
        summary.with("content_redaction_version").put("value", "saa-recommend-topics-v1");
        assertThat(validator.validateSummaryApproval(summary, event, source, ctx)).isTrue();
        assertThat(validator.validateSummaryApproval(summary, event.deepCopy().put("implementation_ref", "b".repeat(64)), source, ctx)).isFalse();
        summary.with("content_text").put("value", "推理片段提及：风险承受能力、TEST_ONLY_RAW。");
        assertThat(validator.validateSummaryApproval(summary, event, source, ctx)).isFalse();
    }

    private ObjectNode readable(String source, String text) {
        ObjectNode data = metadataOnly();
        data.set("content_state", typed("TEXT", "READABLE_SUMMARY"));
        data.set("content_source", typed("TEXT", source));
        data.set("content_text", typed("TEXT", text));
        data.set("content_sha256", typed("TEXT", sha256(text)));
        data.set("content_redaction_version", typed("TEXT", "rb-v1"));
        return data;
    }

    private ObjectNode metadataOnly() {
        ObjectNode data = mapper.createObjectNode();
        data.set("observed_fragments", typed("INTEGER", "3"));
        data.set("first_offset_ms", typed("INTEGER", "120"));
        data.set("last_offset_ms", typed("INTEGER", "450"));
        data.set("content_state", typed("TEXT", "METADATA_ONLY"));
        return data;
    }

    private ObjectNode typed(String type, String value) {
        ObjectNode node = mapper.createObjectNode();
        node.put("type", type);
        node.put("value", value);
        return node;
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
