package com.observability.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * 推理过程 typed 读取结果（设计 §8.3 固定顶层键）。
 *
 * <p>只在授权、期限与批量约束均满足时返回；到期只表示不可读，不表示已删除。</p>
 */
public record ProcessEvidenceVO(
        String schemaVersion,
        Capabilities capabilities,
        List<ProcessRecordVO> records,
        String captureState,
        List<String> reasonCodes,
        Limits limits,
        Retention retention) {

    public record Capabilities(
            boolean enabled,
            List<SystemStatus> systems,
            List<ChannelStatus> channels,
            String nativeReasoning,
            Boolean reasoningCaptureEnabled) {
    }

    public record SystemStatus(String systemKey, String status) {
    }

    public record ChannelStatus(String channel, String status) {
    }

    public record Limits(
            int maxRecordsPerTrace,
            int maxBytesPerTrace,
            int maxScanSpans,
            int maxScanBytes,
            int maxRecordsPerSpan,
            int maxBytesPerSpan) {
    }

    public record Retention(String evaluatedAt, String expiresAt, String templateVersion) {
    }

    public record ProcessRecordVO(
            String recordId,
            String spanId,
            String sourceChannel,
            String sourceKind,
            String recordKind,
            String invocationId,
            String sourceSequence,
            String summaryCode,
            String summary,
            String subjectLabel,
            String ruleId,
            String operator,
            String result,
            JsonNode actual,
            JsonNode expected,
            JsonNode data,
            String causeRecordId,
            List<EvidenceRefVO> evidenceRefs,
            String implementationRef,
            String occurredAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) JsonNode fragmentEvidence) {
    }

    public record EvidenceRefVO(String kind, String ref, boolean available) {
    }
}
