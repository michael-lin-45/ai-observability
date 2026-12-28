package com.observability.studio;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.metrics.MetricRejectionLedger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Isolated Studio Phase-2 reader/projector. Database access and atomic persistence remain ports;
 * no Studio-specific frontend or live-source connection is implied by this service.
 */
public final class LowCodeTraceIngestService {
    private static final TypeReference<Map<String, Object>> ATTRIBUTE_MAP = new TypeReference<>() { };

    private final String sourceInstance;
    private final String expectedSchemaFingerprint;
    private final StudioTraceSource source;
    private final StudioProjectionStore store;
    private final IngestMaskingPolicy maskingPolicy;
    private final ObjectMapper objectMapper;
    private final SystemResolver systemResolver;
    private final MetricRejectionLedger rejectionLedger;

    public LowCodeTraceIngestService(String sourceInstance, String expectedSchemaFingerprint,
                                     StudioTraceSource source, StudioProjectionStore store) {
        this(sourceInstance, expectedSchemaFingerprint, source, store,
                new IngestMaskingPolicy(), new ObjectMapper().findAndRegisterModules(), null, null);
    }

    public LowCodeTraceIngestService(String sourceInstance, String expectedSchemaFingerprint,
                                     StudioTraceSource source, StudioProjectionStore store,
                                     SystemResolver systemResolver, MetricRejectionLedger rejectionLedger) {
        this(sourceInstance, expectedSchemaFingerprint, source, store,
                new IngestMaskingPolicy(), new ObjectMapper().findAndRegisterModules(),
                systemResolver, rejectionLedger);
    }

    public LowCodeTraceIngestService(String sourceInstance, String expectedSchemaFingerprint,
                                     StudioTraceSource source, StudioProjectionStore store,
                                     IngestMaskingPolicy maskingPolicy, ObjectMapper objectMapper) {
        this(sourceInstance, expectedSchemaFingerprint, source, store, maskingPolicy,
                objectMapper, null, null);
    }

    public LowCodeTraceIngestService(String sourceInstance, String expectedSchemaFingerprint,
                                     StudioTraceSource source, StudioProjectionStore store,
                                     IngestMaskingPolicy maskingPolicy, ObjectMapper objectMapper,
                                     SystemResolver systemResolver, MetricRejectionLedger rejectionLedger) {
        this.sourceInstance = requireText(sourceInstance, "sourceInstance");
        this.expectedSchemaFingerprint = requireText(expectedSchemaFingerprint, "expectedSchemaFingerprint");
        this.source = Objects.requireNonNull(source, "source");
        this.store = Objects.requireNonNull(store, "store");
        this.maskingPolicy = Objects.requireNonNull(maskingPolicy, "maskingPolicy");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.systemResolver = systemResolver;
        this.rejectionLedger = rejectionLedger;
    }

    public StudioIngestResult readBatch(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        long highWatermark = store.cursor(sourceInstance);
        if (!expectedSchemaFingerprint.equals(source.schemaFingerprint(sourceInstance))) {
            return new StudioIngestResult(0, 0, 0, true, "SOURCE_SCHEMA_DRIFT", highWatermark);
        }

        List<StudioTraceSummary> summaries = Objects.requireNonNull(
                source.readSummariesAfter(sourceInstance, highWatermark, limit), "summary rows");
        int projected = 0;
        int filtered = 0;
        int quarantined = 0;
        for (StudioTraceSummary summary : summaries) {
            if (summary == null || summary.traceId() == null || summary.traceId().isBlank()
                    || summary.sourceRowId() <= highWatermark) {
                throw new IllegalStateException("STUDIO_SOURCE_CURSOR_ORDER_OR_IDENTITY_INVALID");
            }
            if (summary.mode() != 1) {
                store.skipAndAdvance(sourceInstance, summary.sourceRowId());
                highWatermark = summary.sourceRowId();
                filtered++;
                continue;
            }

            String systemKey = null;
            if (systemResolver != null) {
                SystemResolution identity = systemResolver.resolveLowCode(summary.producer(), summary.spaceId());
                if (SystemResolution.CONFLICTING_IDENTITY.equals(identity.reasonCode())) {
                    recordIdentityRejection(identity.reasonCode());
                    store.quarantine(sourceInstance, summary.sourceRowId(), summary.traceId(),
                            identity.reasonCode());
                    quarantined++;
                    break;
                }
                systemKey = identity.systemKey();
                if (!identity.matched()) {
                    recordIdentityRejection(identity.reasonCode());
                }
            }

            List<StudioTraceDetail> details = Objects.requireNonNull(
                    source.readDetails(sourceInstance, summary.traceId()), "detail rows");
            if (details.isEmpty()) {
                store.quarantine(sourceInstance, summary.sourceRowId(), summary.traceId(), "MISSING_TRACE_DETAIL");
                quarantined++;
                break;
            }
            if (details.stream().anyMatch(detail -> detail == null
                    || !summary.traceId().equals(detail.traceId()))) {
                store.quarantine(sourceInstance, summary.sourceRowId(), summary.traceId(), "DETAIL_TRACE_MISMATCH");
                quarantined++;
                break;
            }

            StudioTraceProjection projection = project(summary, details, systemKey);
            store.projectAndAdvance(sourceInstance, summary.sourceRowId(), projection);
            highWatermark = summary.sourceRowId();
            projected++;
        }
        return new StudioIngestResult(projected, filtered, quarantined, false, null, highWatermark);
    }

    private StudioTraceProjection project(StudioTraceSummary summary, List<StudioTraceDetail> details,
                                          String systemKey) {
        String status = summary.status() == null ? "unknown" : summary.status().toLowerCase(Locale.ROOT);
        boolean successEligible = "finish".equals(status);
        boolean failureEligible = "error".equals(status);
        boolean durationEligible = (successEligible || failureEligible)
                && summary.durationMillis() != null && summary.durationMillis() >= 0;
        List<StudioProjectedSpan> spans = new ArrayList<>(details.size());
        List<StudioTopologyNode> nodes = new ArrayList<>(details.size());
        List<StudioTopologyEdge> edges = new ArrayList<>();
        for (StudioTraceDetail detail : details) {
            Map<String, Object> safeAttributes = maskAttributes(detail.attributes());
            String componentType = attributeText(safeAttributes, "component_type", detail.spanType());
            String semanticKind = semanticKind(componentType);
            String parent = blankToNull(detail.parentSpanId());
            String sourceValue = mask(attributeText(safeAttributes, "source", null));
            String loopId = mask(attributeText(safeAttributes, "loop_id", null));
            Integer loopIndex = parseInteger(safeAttributes.get("loop_index"));
            Instant start = fromMicros(detail.startTimeMicros());
            Instant end = fromMicros(detail.endTimeMicros());
            Long duration = detail.startTimeMicros() == null || detail.endTimeMicros() == null
                    ? null : Math.subtractExact(detail.endTimeMicros(), detail.startTimeMicros()) / 1_000L;
            spans.add(new StudioProjectedSpan(summary.traceId(), detail.spanId(), parent,
                    mask(detail.spanName()), semanticKind, start, end, duration, detail.statusCode(),
                    mask(detail.input()), mask(detail.output()), safeAttributes));
            nodes.add(new StudioTopologyNode(detail.spanId(), parent, semanticKind,
                    mask(componentType), sourceValue, loopId, loopIndex));
            if (parent != null) {
                edges.add(new StudioTopologyEdge(parent, detail.spanId()));
            }
        }
        return new StudioTraceProjection(sourceInstance, summary.sourceRowId(), summary.traceId(),
                blankToNull(summary.sessionId()), summary.mode(),
                status, summary.durationMillis(), successEligible, failureEligible, durationEligible,
                spans, new StudioTopologyProjection(nodes, edges), systemKey, summary.producer());
    }

    private void recordIdentityRejection(String reason) {
        if (rejectionLedger != null) {
            String ledgerReason = SystemResolution.UNREGISTERED.equals(reason)
                    ? "UNREGISTERED_SYSTEM" : reason;
            rejectionLedger.record(SystemResolution.UNKNOWN, "studio.source_identity", ledgerReason, null);
        }
    }

    private Map<String, Object> maskAttributes(Map<String, Object> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return Map.of();
        }
        try {
            String json = objectMapper.writeValueAsString(attributes);
            String maskedJson = maskingPolicy.maskContent(json, false);
            return Collections.unmodifiableMap(new LinkedHashMap<>(objectMapper.readValue(maskedJson, ATTRIBUTE_MAP)));
        } catch (Exception invalidAttributes) {
            throw new IllegalArgumentException("STUDIO_ATTRIBUTES_NOT_PROJECTABLE", invalidAttributes);
        }
    }

    private String mask(String value) {
        return value == null ? null : maskingPolicy.maskContent(value, false);
    }

    private static Instant fromMicros(Long micros) {
        if (micros == null) return null;
        long seconds = Math.floorDiv(micros, 1_000_000L);
        long microRemainder = Math.floorMod(micros, 1_000_000L);
        return Instant.ofEpochSecond(seconds, microRemainder * 1_000L);
    }

    private static String attributeText(Map<String, Object> attributes, String key, String fallback) {
        Object value = attributes.get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    private static Integer parseInteger(Object value) {
        if (value == null) return null;
        try { return Integer.valueOf(String.valueOf(value)); }
        catch (NumberFormatException invalid) { return null; }
    }

    private static String semanticKind(String value) {
        String normalized = value == null ? "" : value.toLowerCase(Locale.ROOT);
        if (normalized.contains("llm") || normalized.contains("prompt")) return "GEN_AI";
        if (normalized.contains("tool") || normalized.contains("plugin")) return "TOOL";
        if (normalized.contains("agent")) return "AGENT";
        if (normalized.contains("loop") || normalized.contains("condition") || normalized.contains("branch")) {
            return "CONTROL_FLOW";
        }
        if (normalized.contains("workflow")) return "WORKFLOW";
        return "COMPONENT";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }
}
