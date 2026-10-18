package com.observability.session;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.SafeProjectionMasking;

/** The persisted source envelope, not the receipt, display summary or server attribution. */
final class SessionEnvelopeCanonicalizer {
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private final ObjectMapper mapper;
    private final SafeProjectionMasking masking = new SafeProjectionMasking();

    SessionEnvelopeCanonicalizer(ObjectMapper mapper) { this.mapper = mapper; }

    Envelope incoming(SessionEventIngestRequest request) {
        return new Envelope(request.schemaVersion(), request.eventId(), request.eventType(), timestamp(request.occurredAt()),
                request.producer(), request.sessionId(), request.turnId(), request.sequence(), request.traceId(),
                request.graphRunId(), request.resumeOfGraphRunId(), request.graphId(), request.status(),
                request.payloadRef(), projection(masking.mask(request.safeProjection())));
    }

    Envelope stored(SessionFactEvent fact) {
        try {
            return new Envelope(fact.getSchemaVersion(), fact.getEventId(), fact.getEventType(), timestamp(fact.getOccurredAt()),
                    fact.getProducer(), fact.getSessionId(), fact.getTurnId(), fact.getSequenceNo(), fact.getTraceId(),
                    fact.getGraphRunId(), fact.getResumeOfGraphRunId(), fact.getGraphId(), fact.getStatus(),
                    fact.getPayloadRef(), projection(mapper.readValue(fact.getSafeProjectionJson(), MAP)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalStateException("Stored session envelope is invalid", invalid);
        }
    }

    private static Map<String, Object> projection(Map<String, Object> source) {
        var normalized = new TreeMap<String, Object>();
        source.forEach((key, value) -> normalized.put(key,
                value instanceof Number number ? new BigDecimal(number.toString()).stripTrailingZeros() : value));
        return normalized;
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
