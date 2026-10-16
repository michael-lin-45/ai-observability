package com.observability.openjiuwen;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpLogPayload;
import com.observability.dto.OtlpMetricPayload;
import com.observability.dto.OtlpTracePayload;
import com.observability.service.OtlpParserService;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

/** Both public machine paths share normalization before lossy typed deserialization. */
@Component
public class NormalizedOtlpIngest {
    private final OpenJiuwenEnvelopeNormalizer normalizer;
    private final ObjectMapper mapper;
    private final OtlpParserService parser;
    public NormalizedOtlpIngest(OpenJiuwenEnvelopeNormalizer normalizer, ObjectMapper mapper, OtlpParserService parser) {
        this.normalizer = normalizer; this.mapper = mapper; this.parser = parser;
    }
    public Map<String, Object> ingest(String signal, JsonNode payload) {
        if (payload == null || !payload.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_OTLP_PAYLOAD");
        }
        Class<?> type = switch (signal) {
            case "metrics" -> OtlpMetricPayload.class;
            case "logs" -> OtlpLogPayload.class;
            case "traces" -> OtlpTracePayload.class;
            default -> throw new IllegalArgumentException("unsupported signal");
        };
        // Shape preflight only. Never replace the authoritative raw tree with this lossy temporary DTO.
        decode(payload, type);
        var result = normalizer.normalize(signal, payload);
        return switch (signal) {
            case "metrics" -> Map.of("parsed", parser.parseMetrics(decode(result.payload(), OtlpMetricPayload.class))
                    + result.metricTraversalQuarantined(), "quarantined", result.quarantined());
            case "logs" -> Map.of("parsed", parser.parseLogs(decode(result.payload(), OtlpLogPayload.class)),
                    "quarantined", result.quarantined());
            case "traces" -> {
                var outcome = parser.parseTracesOutcome(decode(result.payload(), OtlpTracePayload.class));
                yield Map.of("parsed", outcome.parsed(), "failed", outcome.failed(), "partial", outcome.partial(),
                        "quarantined", result.quarantined());
            }
            default -> throw new IllegalArgumentException("unsupported signal");
        };
    }

    private <T> T decode(JsonNode payload, Class<T> type) {
        try { return mapper.treeToValue(payload, type); }
        catch (JsonProcessingException invalid) {
            // Raw-before-DTO must not turn the previous MVC 400 into a server failure or expose raw values.
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_OTLP_PAYLOAD");
        }
    }
}
