package com.observability.openjiuwen;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.util.TokenBuffer;
import com.observability.dto.OtlpLogPayload;
import com.observability.dto.OtlpMetricPayload;
import com.observability.dto.OtlpTracePayload;
import com.observability.service.OtlpParserService;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;
import java.io.IOException;

/** Both public machine paths share normalization before lossy typed deserialization. */
@Component
public class NormalizedOtlpIngest {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.observability.ingest.BankInputExecutionIdentity executionIdentity;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.observability.ingest.TelemetryIngestScope telemetryScope;
    @org.springframework.beans.factory.annotation.Value("${observability.ingest.fixed-batch-admission:false}")
    private boolean fixedAdmission;
    private final OpenJiuwenEnvelopeNormalizer normalizer;
    private final ObjectMapper mapper;
    private final OtlpParserService parser;
    private final com.observability.metrics.MetricRejectionLedger ledger;
    public NormalizedOtlpIngest(OpenJiuwenEnvelopeNormalizer normalizer, ObjectMapper mapper, OtlpParserService parser) {
        this(normalizer, mapper, parser, com.observability.metrics.MetricRejectionLedger.memoryOnly());
    }
    @org.springframework.beans.factory.annotation.Autowired
    public NormalizedOtlpIngest(OpenJiuwenEnvelopeNormalizer normalizer, ObjectMapper mapper, OtlpParserService parser,
                                com.observability.metrics.MetricRejectionLedger ledger) {
        this.normalizer = normalizer; this.mapper = mapper; this.parser = parser; this.ledger = ledger;
    }

    /**
     * OTLP buckets are uint64. A value outside the supported count range must reach
     * validateDistribution as an invalid point, not abort DTO binding for its peers.
     * Do this before both shape checks, after JSON/protobuf have converged.
     */
    static void isolateInvalidBucketCounts(JsonNode payload) {
        for (var resource : payload.path("resourceMetrics")) {
            for (var scope : resource.path("scopeMetrics")) {
                for (var metric : scope.path("metrics")) {
                    for (var point : metric.path("histogram").path("dataPoints")) {
                        if (!(point.path("bucketCounts") instanceof com.fasterxml.jackson.databind.node.ArrayNode buckets)) {
                            continue;
                        }
                        for (int i = 0; i < buckets.size(); i++) {
                            JsonNode bucket = buckets.get(i);
                            if (bucket.isIntegralNumber() && bucket.canConvertToLong()) continue;
                            if (bucket.isTextual()) {
                                try {
                                    Long.parseLong(bucket.textValue());
                                    continue;
                                } catch (NumberFormatException invalid) {
                                    // Includes the unsigned representation of a negative wire bucket.
                                }
                            }
                            buckets.set(i, com.fasterxml.jackson.databind.node.LongNode.valueOf(-1L));
                        }
                    }
                }
            }
        }
    }

    /** Keep number lexemes until point validation, including signed zero and huge exponents. */
    public Map<String, Object> ingestMetricsJson(byte[] payload) {
        try (JsonParser input = mapper.getFactory().createParser(payload == null ? new byte[0] : payload);
             TokenBuffer buffer = new TokenBuffer((com.fasterxml.jackson.core.ObjectCodec)null, false)) {
            JsonToken token;
            while ((token = input.nextToken()) != null) {
                if (token.isNumeric() && ("asInt".equals(input.currentName()) || "asDouble".equals(input.currentName()))) {
                    buffer.writeObject(new OtlpMetricPayload.RawNumber(input.getText(), token == JsonToken.VALUE_NUMBER_INT));
                } else {
                    buffer.copyCurrentEvent(input);
                }
            }
            try (JsonParser buffered = buffer.asParser(mapper)) {
                return ingest("metrics", mapper.readTree(buffered));
            }
        } catch (IOException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_OTLP_PAYLOAD");
        }
    }
    public Map<String, Object> ingest(String signal, JsonNode payload) {return ingest(signal,payload,null);}
    public Map<String, Object> ingest(String signal, JsonNode payload,com.observability.ingest.NativeDiagnosticIngress.RequestContext context) {
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_OTLP_PAYLOAD");
        }
        if ("traces".equals(signal) && OtlpProtobufDecoder.recordCount(signal, payload) > OtlpProtobufDecoder.MAX_SPANS) {
            ledger.record(null, "otlp.traces", "OTLP_SPAN_LIMIT", null);
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "OTLP_SPAN_LIMIT");
        }
        if (fixedAdmission && "metrics".equals(signal)) isolateInvalidBucketCounts(payload);
        int deniedPoints = 0;
        boolean partition = fixedAdmission && telemetryScope != null && "metrics".equals(signal)
                && payload.path("resourceMetrics").isArray() && payload.path("resourceMetrics").size() > 1;
        if (partition) {
            decode(payload, OtlpMetricPayload.class);
            var admitted = mapper.createArrayNode();
            for (var resource : payload.path("resourceMetrics")) {
                var single = mapper.createObjectNode();
                single.putArray("resourceMetrics").add(resource);
                try {
                    telemetryScope.check(signal, single);
                    admitted.add(resource);
                } catch (ResponseStatusException denied) {
                    if (denied.getStatusCode().value() != 403 || !"INGEST_SYSTEM_DENIED".equals(denied.getReason())) {
                        throw denied;
                    }
                    deniedPoints = Math.addExact(deniedPoints, Math.toIntExact(OtlpProtobufDecoder.recordCount(signal, single)));
                }
            }
            if (admitted.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "INGEST_SYSTEM_DENIED");
            var filtered = mapper.createObjectNode();
            filtered.setAll((com.fasterxml.jackson.databind.node.ObjectNode) payload);
            filtered.set("resourceMetrics", admitted);
            payload = filtered;
        }
        var executionValidator = executionIdentity == null ? new com.observability.ingest.BankInputExecutionIdentity(null) : executionIdentity;
        var executionPreflight = executionValidator.preflight(signal,payload);
        payload=executionPreflight.payload();
        Class<?> type = switch (signal) {
            case "metrics" -> OtlpMetricPayload.class;
            case "logs" -> OtlpLogPayload.class;
            case "traces" -> OtlpTracePayload.class;
            default -> throw new IllegalArgumentException("unsupported signal");
        };
        // Shape preflight only. Never replace the authoritative raw tree with this lossy temporary DTO.
        decode(payload, type);
        if (!partition && telemetryScope != null) telemetryScope.check(signal, payload);
        if("logs".equals(signal)&&executionPreflight.hasOwnedLogs()){
            if(!executionValidator.normalizerMatches(normalizer,mapper))throw com.observability.ingest.BankInputExecutionIdentity.error("INPUT_EXECUTION_NORMALIZER_UNAVAILABLE");
            var normalized=executionValidator.normalizeOwnedLogs(executionPreflight);
            var decoded=executionValidator.decodeNormalizedLogs(normalized);
            long parsed = parser.parseLogs(decoded.payload(), decoded.projection());
            long normalizedQuarantined = decoded.quarantined();
            long preflightRejected = executionPreflight.rejected();
            return logOutcome(parsed, normalizedQuarantined, preflightRejected);
        }
        var result = normalizer.normalize(signal, payload);
        return switch (signal) {
            case "metrics" -> {
                var outcome = parser.parseMetricsOutcome(decode(result.payload(), OtlpMetricPayload.class));
                yield Map.of("parsed", deniedPoints + outcome.traversed() + result.metricTraversalQuarantined(),
                        "accepted", outcome.accepted(), "quarantined", deniedPoints + result.quarantined() + executionPreflight.rejected());
            }
            case "logs" -> {
                long parsed = parser.parseLogs(decode(result.payload(), OtlpLogPayload.class));
                yield logOutcome(parsed, result.quarantined(), executionPreflight.rejected());
            }
            case "traces" -> {
                var bundle=context==null?null:context.materialize(mapper,result.payload());
                var outcome = bundle==null?parser.parseTracesOutcome(decode(result.payload(), OtlpTracePayload.class)):parser.parseDiagnosticTraces(bundle);
                yield Map.of("parsed", outcome.parsed(), "failed", outcome.failed(), "partial", outcome.partial(),
                        "quarantined", result.quarantined()+executionPreflight.rejected());
            }
            default -> throw new IllegalArgumentException("unsupported signal");
        };
    }

    private static Map<String, Object> logOutcome(long parsed, long normalizationQuarantined,
                                                    long preflightRejected) {
        return LogRejectionDiagnostics.outcome(parsed,
                normalizationQuarantined + preflightRejected,
                preflightRejected, normalizationQuarantined);
    }

    private <T> T decode(JsonNode payload, Class<T> type) {
        try { return mapper.treeToValue(payload, type); }
        catch (JsonProcessingException invalid) {
            // Raw-before-DTO must not turn the previous MVC 400 into a server failure or expose raw values.
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_OTLP_PAYLOAD");
        }
    }
}
