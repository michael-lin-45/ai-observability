package com.observability.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;

import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.MetricRejectionLedger;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class SessionEventIngestService {

    static final String CURRENT_SCHEMA_VERSION = "1.0";

    private static final Set<String> EVENT_TYPES = Set.of(
            "SESSION_STARTED",
            "TURN_STARTED",
            "GRAPH_RUN_STARTED",
            "GRAPH_RUN_WAITING_USER",
            "GRAPH_RUN_COMPLETED",
            "GRAPH_RUN_FAILED",
            "TURN_COMPLETED",
            "TURN_FAILED",
            "USER_FEEDBACK_RECORDED",
            "SESSION_COMPLETED",
            "SESSION_CANCELLED");

    private static final Set<String> SESSION_LEVEL_EVENTS = Set.of(
            "SESSION_STARTED",
            "SESSION_COMPLETED",
            "SESSION_CANCELLED");

    private static final Set<String> GRAPH_EVENTS = Set.of(
            "GRAPH_RUN_STARTED",
            "GRAPH_RUN_WAITING_USER",
            "GRAPH_RUN_COMPLETED",
            "GRAPH_RUN_FAILED");

    private static final Set<String> SAFE_PROJECTION_FIELDS = Set.of(
            "input_summary",
            "output_summary",
            "intent",
            "agent_path",
            "confidence",
            "duration_ms",
            "tokens",
            "rerouted",
            "channel",
            "user_id_token",
            "business_result_code",
            "feedback_rating",
            "feedback_reason_code");

    private final SessionInboxEventRepository inboxRepository;
    private final SessionFactEventRepository factRepository;
    private final SessionEventQuarantineRepository quarantineRepository;
    private final SessionMaterializer materializer;
    private final ObjectMapper objectMapper;
    private final SystemResolver systemResolver;
    private final MetricRejectionLedger rejectionLedger;

    @org.springframework.beans.factory.annotation.Autowired
    public SessionEventIngestService(
            SessionInboxEventRepository inboxRepository,
            SessionFactEventRepository factRepository,
            SessionEventQuarantineRepository quarantineRepository,
            SessionMaterializer materializer,
            ObjectMapper objectMapper,
            @org.springframework.beans.factory.annotation.Autowired(required = false) SystemResolver systemResolver,
            @org.springframework.beans.factory.annotation.Autowired(required = false) MetricRejectionLedger rejectionLedger) {
        this.inboxRepository = inboxRepository;
        this.factRepository = factRepository;
        this.quarantineRepository = quarantineRepository;
        this.materializer = materializer;
        this.objectMapper = objectMapper;
        this.systemResolver = systemResolver;
        this.rejectionLedger = rejectionLedger;
    }

    @Transactional
    public SessionEventIngestResult ingest(SessionEventIngestRequest request) {
        String envelopeError = validateEnvelope(request);
        if (envelopeError != null) {
            return SessionEventIngestResult.invalid(request == null ? null : request.eventId(), envelopeError);
        }

        if (!CURRENT_SCHEMA_VERSION.equals(request.schemaVersion())) {
            quarantineUnsupportedSchema(request);
            log.warn(
                    "Session event quarantined: producer={}, eventId={}, schemaVersion={}",
                    request.producer(),
                    request.eventId(),
                    request.schemaVersion());
            return SessionEventIngestResult.unsupportedSchema(request.eventId());
        }

        String contractError = validateCurrentContract(request);
        if (contractError != null) {
            return SessionEventIngestResult.invalid(request.eventId(), contractError);
        }

        if (inboxRepository.existsByProducerAndEventId(request.producer(), request.eventId())) {
            return SessionEventIngestResult.duplicate(request.eventId());
        }

        var sequenceOwner = factRepository.findByProducerAndSessionIdAndSequenceNo(
                request.producer(),
                request.sessionId(),
                request.sequence());
        if (sequenceOwner.isPresent()) {
            return sequenceOwner.get().getEventId().equals(request.eventId())
                    ? SessionEventIngestResult.duplicate(request.eventId())
                    : SessionEventIngestResult.conflict(request.eventId());
        }

        Instant receivedAt = Instant.now();
        String systemKey = stampSystem(request.producer());
        SessionInboxEvent inbox = new SessionInboxEvent(
                request.producer(),
                request.eventId(),
                request.sessionId(),
                request.sequence(),
                "PROCESSED",
                receivedAt);
        inbox.assignSystemKey(systemKey);
        inboxRepository.saveAndFlush(inbox);
        SessionFactEvent fact = new SessionFactEvent(
                request,
                serializeProjection(request),
                receivedAt);
        fact.assignSystemKey(systemKey);
        factRepository.saveAndFlush(fact);
        materializer.rebuild(SessionIdentity.of(systemKey, request.producer(), request.sessionId()));

        log.debug(
                "Session event accepted: producer={}, eventId={}, sessionId={}, sequence={}",
                request.producer(),
                request.eventId(),
                request.sessionId(),
                request.sequence());
        return SessionEventIngestResult.accepted(request.eventId());
    }

    private String validateEnvelope(SessionEventIngestRequest request) {
        if (request == null) {
            return "REQUEST_REQUIRED";
        }
        if (blank(request.schemaVersion())) {
            return "SCHEMA_VERSION_REQUIRED";
        }
        if (blank(request.eventId()) || request.eventId().length() > 64) {
            return "EVENT_ID_INVALID";
        }
        if (blank(request.producer()) || request.producer().length() > 64) {
            return "PRODUCER_INVALID";
        }
        if (blank(request.sessionId()) || request.sessionId().length() > 128) {
            return "SESSION_ID_INVALID";
        }
        if (request.occurredAt() == null) {
            return "OCCURRED_AT_REQUIRED";
        }
        if (request.sequence() < 1) {
            return "SEQUENCE_INVALID";
        }
        return null;
    }

    private String validateCurrentContract(SessionEventIngestRequest request) {
        String eventType = normalize(request.eventType());
        if (!EVENT_TYPES.contains(eventType)) {
            return "EVENT_TYPE_INVALID";
        }
        if (!SESSION_LEVEL_EVENTS.contains(eventType) && blank(request.turnId())) {
            return "TURN_ID_REQUIRED";
        }
        if (GRAPH_EVENTS.contains(eventType) && blank(request.graphRunId())) {
            return "GRAPH_RUN_ID_REQUIRED";
        }
        if (!blank(request.traceId()) && !request.traceId().matches("[0-9a-fA-F]{32}")) {
            return "TRACE_ID_INVALID";
        }
        if (!blank(request.turnId()) && request.turnId().length() > 128) {
            return "TURN_ID_INVALID";
        }
        if (!blank(request.payloadRef()) && request.payloadRef().length() > 128) {
            return "PAYLOAD_REF_INVALID";
        }
        for (var entry : request.safeProjection().entrySet()) {
            if (!SAFE_PROJECTION_FIELDS.contains(entry.getKey())) {
                return "SAFE_PROJECTION_FIELD_NOT_ALLOWED";
            }
            Object value = entry.getValue();
            if (value != null
                    && !(value instanceof String)
                    && !(value instanceof Number)
                    && !(value instanceof Boolean)) {
                return "SAFE_PROJECTION_VALUE_INVALID";
            }
            if (value instanceof String text && text.length() > 512) {
                return "SAFE_PROJECTION_VALUE_TOO_LONG";
            }
        }
        return null;
    }

    private void quarantineUnsupportedSchema(SessionEventIngestRequest request) {
        if (quarantineRepository.existsByProducerAndEventId(request.producer(), request.eventId())) {
            return;
        }
        SessionEventQuarantine quarantine = new SessionEventQuarantine(
                request,
                digest(request),
                "UNSUPPORTED_SCHEMA",
                Instant.now());
        quarantine.assignSystemKey(stampSystem(request.producer()));
        quarantineRepository.save(quarantine);
    }

    private String serializeProjection(SessionEventIngestRequest request) {
        try {
            return objectMapper.writeValueAsString(request.safeProjection());
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Safe projection cannot be serialized", exception);
        }
    }

    private String digest(SessionEventIngestRequest request) {
        try {
            byte[] payload = objectMapper.writeValueAsBytes(request);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        } catch (Exception exception) {
            String fallback = request.producer() + ":" + request.eventId() + ":" + request.schemaVersion();
            try {
                return HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256")
                                .digest(fallback.getBytes(StandardCharsets.UTF_8)));
            } catch (Exception impossible) {
                throw new IllegalStateException("SHA-256 is unavailable", impossible);
            }
        }
    }

    private String stampSystem(String producer) {
        if (systemResolver == null) {
            return "mbank-demo";
        }
        SystemResolution resolution = systemResolver.resolveProducer(producer);
        if (!resolution.matched() && rejectionLedger != null) {
            rejectionLedger.record(resolution.systemKey(), producer, "UNREGISTERED_SYSTEM", null);
        }
        return resolution.systemKey();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }
}
