package com.observability.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpMetricPayload;
import com.observability.dto.OtlpTracePayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.model.SpanEntity;

/** Opt-in, versioned raw OTLP provenance. Never used for Root or money decisions. */
final class OtlpSpanSourceEnvelope {
    static final String KEY = "obs.otlp.source.v1";

    private OtlpSpanSourceEnvelope() {}

    static void store(ObjectMapper json, SpanEntity entity, OtlpTracePayload.Span span,
                      OtlpMetricPayload.Scope scope, boolean enabled, IngestMaskingPolicy masking)
            throws JsonProcessingException {
        ObjectNode attributes = (ObjectNode) json.readTree(entity.getAttributes());
        // This namespace is server-owned, including when the feature is disabled.
        attributes.remove(KEY);
        if (enabled && scope != null && safe(scope.getName(), 1024, masking)
                && (scope.getVersion() == null || scope.getVersion().isEmpty()
                    || safe(scope.getVersion(), 256, masking))
                && hex(span.getTraceId(), 32) && hex(span.getSpanId(), 16)
                && (span.getParentSpanId() == null || span.getParentSpanId().isEmpty()
                    || "0000000000000000".equals(span.getParentSpanId()) || hex(span.getParentSpanId(), 16))
                && nano(span.getStartTimeUnixNano()) && nano(span.getEndTimeUnixNano())) {
            if (span.getStatus() != null && (span.getStatus().getCode() < 0 || span.getStatus().getCode() > 2)) {
                entity.setAttributes(json.writeValueAsString(attributes));
                return;
            }
            String status = span.getStatus() == null ? "UNSET" : span.getStatus().codeName();
            if ("UNSET".equals(status) || "OK".equals(status) || "ERROR".equals(status)) {
                ObjectNode source = attributes.putObject(KEY);
                source.put("version", 1);
                source.put("trace_id", span.getTraceId());
                source.put("span_id", span.getSpanId());
                source.put("parent_span_id", span.getParentSpanId());
                source.put("instrumentation_scope", scope.getName());
                source.put("scope_version", scope.getVersion());
                source.put("start_time_unix_nano", span.getStartTimeUnixNano());
                source.put("end_time_unix_nano", span.getEndTimeUnixNano());
                source.put("status_code", status);
            }
        }
        entity.setAttributes(json.writeValueAsString(attributes));
    }

    private static boolean safe(String value, int limit, IngestMaskingPolicy masking) {
        return value != null && !value.isBlank() && value.equals(value.trim()) && value.length() <= limit
                && value.chars().noneMatch(Character::isISOControl) && value.equals(masking.maskText(value));
    }

    private static boolean hex(String value, int size) {
        return value != null && value.matches("[0-9a-f]{" + size + "}")
                && value.chars().anyMatch(character -> character != '0');
    }

    private static boolean nano(String value) {
        if (value == null || !value.matches("0|[1-9][0-9]{0,19}")) return false;
        try { Long.parseUnsignedLong(value); return true; }
        catch (NumberFormatException invalid) { return false; }
    }
}
