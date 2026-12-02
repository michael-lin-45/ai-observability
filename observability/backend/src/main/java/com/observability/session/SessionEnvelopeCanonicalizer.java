package com.observability.session;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.SafeProjectionMasking;

/** The persisted source envelope, not the receipt, display summary or server attribution. */
final class SessionEnvelopeCanonicalizer {
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private final ObjectMapper mapper;
    private final SafeProjectionMasking masking = new SafeProjectionMasking();

    SessionEnvelopeCanonicalizer(ObjectMapper mapper) { this.mapper = mapper; }

    Envelope incoming(SessionEventIngestRequest request) {
        return incoming(request, masking.mask(request.safeProjection()));
    }

    Envelope incoming(SessionEventIngestRequest request, Map<String, Object> safeProjection) {
        return new Envelope(request.schemaVersion(), request.eventId(), request.eventType(), timestamp(request.occurredAt()),
                request.producer(), request.sessionId(), request.turnId(), request.sequence(), request.traceId(),
                request.graphRunId(), request.resumeOfGraphRunId(), request.graphId(), request.status(),
                request.payloadRef(), projection(safeProjection));
    }

    Envelope stored(SessionFactEvent fact) {
        try {
            var reader = mapper.readerFor(MAP);
            if (SpringTransferSessionReceipt.VERSION.equals(fact.getSchemaVersion())) {
                reader = reader.with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
            }
            return new Envelope(fact.getSchemaVersion(), fact.getEventId(), fact.getEventType(), timestamp(fact.getOccurredAt()),
                    fact.getProducer(), fact.getSessionId(), fact.getTurnId(), fact.getSequenceNo(), fact.getTraceId(),
                    fact.getGraphRunId(), fact.getResumeOfGraphRunId(), fact.getGraphId(), fact.getStatus(),
                    fact.getPayloadRef(), projection(reader.readValue(fact.getSafeProjectionJson())));
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalStateException("Stored session envelope is invalid", invalid);
        }
    }

    private static Map<String, Object> projection(Map<String, Object> source) {
        var normalized = new TreeMap<String, Object>();
        source.forEach((key, value) -> {
            if ("business_result".equals(key)) {
                normalized.put(key, normalize(
                        com.observability.ingest.BusinessResultProjectionValidator.validate(value)));
            } else if ("presentation".equals(key)) {
                normalized.put(key, normalize(TurnPresentationValidator.validate(value)));
            } else {
                normalized.put(key, normalize(value));
            }
        });
        return normalized;
    }

    private static Object normalize(Object value) {
        if (value instanceof Number number) {
            return new BigDecimal(number.toString()).stripTrailingZeros();
        }
        if (value instanceof Map<?, ?> map) {
            var normalized = new TreeMap<String, Object>();
            map.forEach((key, nested) -> normalized.put(String.valueOf(key), normalize(nested)));
            return normalized;
        }
        if (value instanceof List<?> list) {
            var normalized = new java.util.ArrayList<Object>();
            for (Object item : list) normalized.add(normalize(item));
            return normalized;
        }
        return value;
    }

    private static Instant timestamp(Instant value) {
        // The current durable TIMESTAMP(6) contract rounds half up. Apply the same
        // normalization on both sides, including before the first persistence-context clear.
        return value.plusNanos(500).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    record Envelope(String schema, String eventId, String type, Instant time, String producer, String session,
            String turn, long sequence, String trace, String graphRun, String resumeRun, String graph,
            String status, String payload, Map<String, Object> projection) {}
}
