package com.observability.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.observability.ingest.DemoSystemRegistrar;
import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.ingest.GraphIdentitySafety;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.security.IngestServicePrincipal;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@Service
@org.springframework.context.annotation.Import(com.observability.ingest.IngestMutationCoordinator.class)
public class SessionEventIngestService {

    static final String CURRENT_SCHEMA_VERSION = "1.0";
    static final String INPUT_SCHEMA_VERSION = "1.1";
    private static final java.util.Map<String, String> INPUT_SETTLEMENTS = java.util.Map.of(
            "TURN_WAITING_USER", "WAITING_USER", "TURN_COMPLETED", "COMPLETED", "TURN_FAILED", "FAILED");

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
            "SESSION_CANCELLED",
            "CONTEXT_COMMITTED",
            "CONTEXT_COMPACTED",
            "TRAJECTORY_RECORDED");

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
            "business_result",
            "business_result_state",
            "business_result_reason",
            "presentation",
            "feedback_rating",
            "feedback_reason_code",
            "context_version",
            "caused_by_event_id",
            "epoch");

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.observability.ingest.BankInputExecutionIdentity executionIdentity;

    private final SessionInboxEventRepository inboxRepository;
    private final SessionFactEventRepository factRepository;
    private final SessionEventQuarantineRepository quarantineRepository;
    private final SessionMaterializer materializer;
    private final ObjectMapper objectMapper;
    private final SystemResolver systemResolver;
    private final MetricRejectionLedger rejectionLedger;
    @org.springframework.beans.factory.annotation.Value("${observability.session.spring-product-receipt.enabled:false}")
    private boolean springProductReceiptEnabled;
    @org.springframework.beans.factory.annotation.Value("${observability.session.spring-transfer-receipt.enabled:false}")
    private boolean springTransferReceiptEnabled;
    @org.springframework.beans.factory.annotation.Value("#{environment.matchesProfiles('m3-dify | m3-dify-dual')}")
    private boolean m3Dify;

    private final TransactionTemplate transactionTemplate;
    private final com.observability.ingest.IngestMutationCoordinator coordinator;
    private final com.observability.ingest.SafeProjectionMasking projectionMasking =
            new com.observability.ingest.SafeProjectionMasking();

    public SessionEventIngestService(
            SessionInboxEventRepository inboxRepository,
            SessionFactEventRepository factRepository,
            SessionEventQuarantineRepository quarantineRepository,
            SessionMaterializer materializer,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            @org.springframework.beans.factory.annotation.Autowired(required = false) SystemResolver systemResolver,
            @org.springframework.beans.factory.annotation.Autowired(required = false) MetricRejectionLedger rejectionLedger) {
        this(inboxRepository, factRepository, quarantineRepository, materializer, objectMapper,
                transactionManager, systemResolver, rejectionLedger, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SessionEventIngestService(
            SessionInboxEventRepository inboxRepository, SessionFactEventRepository factRepository,
            SessionEventQuarantineRepository quarantineRepository, SessionMaterializer materializer,
            ObjectMapper objectMapper, PlatformTransactionManager transactionManager,
            @org.springframework.beans.factory.annotation.Autowired(required = false) SystemResolver systemResolver,
            @org.springframework.beans.factory.annotation.Autowired(required = false) MetricRejectionLedger rejectionLedger,
            com.observability.ingest.IngestMutationCoordinator coordinator) {
        this.inboxRepository = inboxRepository;
        this.factRepository = factRepository;
        this.quarantineRepository = quarantineRepository;
        this.materializer = materializer;
        this.objectMapper = objectMapper;
        this.systemResolver = systemResolver;
        this.rejectionLedger = rejectionLedger;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.coordinator = coordinator;
    }

    /**
     * B1-L9-03：并发守恒。同一事件并发重复投递、或两个不同事件抢占同一事实序号时，
     * 唯一键约束会让其中一个事务在落库处回滚（历史上表现为 500）。
     * 物理事务结束后在事务外核实到底是谁撞了谁，把竞态归类为 DUPLICATE / SEQUENCE_CONFLICT，
     * 而不是让调用方看到数据库异常。无法归类的异常原样上抛，绝不伪装成功。
     */
    public SessionEventIngestResult ingest(SessionEventIngestRequest rawRequest) {
        return ingest(rawRequest, false);
    }

    /** Transport capability is not an identity or authorization source. */
    public SessionEventIngestResult ingest(SessionEventIngestRequest rawRequest, boolean rootCancelBoundary) {
        SessionEventIngestRequest request = canonicalize(rawRequest);
        var replayAccess = new ReplayAccess();
        try {
            if (coordinator == null || request == null || validateEnvelope(request) != null) {
                return transactionTemplate.execute(status -> doIngest(request, rootCancelBoundary, replayAccess));
            }
            // Producer registration is unique; serialize the producer/session identity before
            // duplicate checks, fact writes and projection reads, including first-ever sessions.
            return coordinator.execute("session", request.producer(), request.sessionId(),
                    () -> transactionTemplate.execute(status -> doIngest(request, rootCancelBoundary, replayAccess)));
        } catch (DataAccessException race) {
            if (!replayAccess.allowed) {
                throw race;
            }
            SessionEventIngestResult classified = classifyIntegrityRace(request);
            if (classified != null) {
                log.warn(
                        "Session ingest race classified: producer={}, eventId={}, outcome={}, reason={}",
                        request == null ? null : request.producer(),
                        request == null ? null : request.eventId(),
                        classified.outcome(),
                        classified.reasonCode());
                return classified;
            }
            throw race;
        }
    }

    /**
     * B1-R10: the same canonical {@code (system_key, producer, session_id)} must reach the inbox,
     * the facts, the sequence checks and the projection. Trimming once up front keeps whitespace
     * variants from becoming distinct rows in any of them.
     */
    private SessionEventIngestRequest canonicalize(SessionEventIngestRequest request) {
        if (request == null
                || (request.producer() != null && request.producer().equals(request.producer().trim())
                        && request.sessionId() != null && request.sessionId().equals(request.sessionId().trim()))) {
            return request;
        }
        if (request.producer() == null || request.sessionId() == null) {
            return request;
        }
        return new SessionEventIngestRequest(
                request.schemaVersion(),
                request.eventId(),
                request.eventType(),
                request.occurredAt(),
                request.producer().trim(),
                request.sessionId().trim(),
                request.turnId(),
                request.sequence(),
                request.traceId(),
                request.graphRunId(),
                request.resumeOfGraphRunId(),
                request.graphId(),
                request.status(),
                request.payloadRef(),
                request.safeProjection());
    }

    private SessionEventIngestResult classifyIntegrityRace(SessionEventIngestRequest request) {
        if (request == null) {
            return null;
        }
        if (inboxRepository.existsByProducerAndEventId(request.producer(), request.eventId())) {
            return classifyDuplicate(request);
        }
        var sequenceOwner = factRepository.findByProducerAndSessionIdAndSequenceNo(
                request.producer(),
                request.sessionId(),
                request.sequence());
        if (sequenceOwner.isPresent()) {
            return sequenceOwner.get().getEventId().equals(request.eventId())
                    ? classifyDuplicate(request)
                    : SessionEventIngestResult.conflict(request.eventId());
        }
        return null;
    }

    private SessionEventIngestResult doIngest(
            SessionEventIngestRequest request, boolean rootCancelBoundary, ReplayAccess replayAccess) {
        String envelopeError = validateEnvelope(request);
        if (envelopeError != null) {
            return SessionEventIngestResult.invalid(request == null ? null : request.eventId(), envelopeError);
        }

        // Only an explicit new-root capability opts the old cancellation into this check.
        // Pure legacy 1.0, including SEC-03 UNKNOWN behavior, is unchanged.
        String registeredOwnerSystem = null;
        if (rootCancelBoundary) {
            if (!CURRENT_SCHEMA_VERSION.equals(request.schemaVersion())
                    || !"SESSION_CANCELLED".equals(request.eventType()) || !"CANCELLED".equals(request.status())) {
                return SessionEventIngestResult.invalid(request.eventId(), "ROOT_CANCEL_CAPABILITY_MISMATCH");
            }
            registeredOwnerSystem = stampSystem(request.producer());
            if (systemResolver == null || registeredOwnerSystem == null || registeredOwnerSystem.isBlank()
                    || SystemResolution.UNKNOWN.equalsIgnoreCase(registeredOwnerSystem)) {
                return SessionEventIngestResult.invalid(request.eventId(), "REGISTERED_OWNER_REQUIRED");
            }
        }

        boolean springProductReceipt = springProductReceiptEnabled
                && SpringProductSessionReceipt.VERSION.equals(request.schemaVersion());
        boolean springTransferReceipt = springTransferReceiptEnabled
                && SpringTransferSessionReceipt.VERSION.equals(request.schemaVersion());
        if (!CURRENT_SCHEMA_VERSION.equals(request.schemaVersion()) && !isInputSchema(request)
                && !springProductReceipt && !springTransferReceipt) {
            quarantineUnsupportedSchema(request);
            log.warn(
                    "Session event quarantined: producer={}, eventId={}, schemaVersion={}",
                    request.producer(),
                    request.eventId(),
                    request.schemaVersion());
            return SessionEventIngestResult.unsupportedSchema(request.eventId());
        }

        com.observability.ingest.BankInputExecutionIdentity.Group inputExecution;
        try {
            inputExecution = com.observability.ingest.BankInputExecutionIdentity.group(request.safeProjection(), true);
            com.observability.ingest.BankInputExecutionIdentity.sessionShape(request.schemaVersion(),request.eventType(),request.status(),inputExecution);
            if (inputExecution != null) {
                if (executionIdentity == null) throw new com.observability.ingest.BankInputExecutionIdentity.ScopeDenied();
                executionIdentity.authorize(request.producer());
                registeredOwnerSystem = com.observability.ingest.BankInputExecutionIdentity.SYSTEM;
                if(objectMapper.writeValueAsBytes(request).length > 65536)
                    return SessionEventIngestResult.invalid(request.eventId(),"EVENT_TOO_LARGE");
                var canonical = objectMapper.valueToTree(request);
                ((com.fasterxml.jackson.databind.node.ObjectNode)canonical).set("safe_projection",objectMapper.valueToTree(maskProjection(request.safeProjection())));
                if(objectMapper.writeValueAsBytes(canonical).length > 65536)
                    return SessionEventIngestResult.invalid(request.eventId(),"EVENT_TOO_LARGE");
            }
        } catch(com.observability.ingest.BankInputExecutionIdentity.ScopeDenied denied) { throw denied; }
          catch(org.springframework.web.server.ResponseStatusException invalid) { return SessionEventIngestResult.invalid(request.eventId(),invalid.getReason()); }
          catch(com.fasterxml.jackson.core.JsonProcessingException invalid) { return SessionEventIngestResult.invalid(request.eventId(),"SAFE_PROJECTION_VALUE_INVALID"); }
        String contractError = validateCurrentContract(request);
        if (contractError != null) {
            return SessionEventIngestResult.invalid(request.eventId(), contractError);
        }

        if (request.safeProjection().containsKey(SessionRequestAttempt.ID_FIELD)) {
            var resolution = systemResolver == null ? SystemResolution.unregistered() : systemResolver.resolveProducer(request.producer());
            if (!resolution.matched() || !DemoSystemRegistrar.DEMO_SYSTEM_KEY.equals(resolution.systemKey())) {
                return SessionEventIngestResult.invalid(request.eventId(), "REGISTERED_OWNER_REQUIRED");
            }
            registeredOwnerSystem = resolution.systemKey();
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !authentication.isAuthenticated()
                    || !(authentication.getPrincipal() instanceof IngestServicePrincipal principal)
                    || !principal.allowsSystem(registeredOwnerSystem)) {
                throw new SpringAttemptScopeDenied();
            }
        }

        SystemResolution resolution = registeredOwnerSystem == null ? resolveSystem(request.producer()) : null;
        String systemKey = resolution == null ? registeredOwnerSystem : resolution.systemKey();
        if (resolution != null && !resolution.matched()) {
            recordUnregistered(request.producer(), resolution);
            return SessionEventIngestResult.invalid(request.eventId(), "REGISTERED_OWNER_REQUIRED");
        }
        var machineAuthentication = SecurityContextHolder.getContext().getAuthentication();
        if (machineAuthentication != null && machineAuthentication.getPrincipal() instanceof IngestServicePrincipal machine
                && (!machine.allowsSystem(systemKey) || !machine.allowsWriter(request.producer()))) {
            recordUnregistered(request.producer(), resolution);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "INGEST_SYSTEM_DENIED");
        }
        if (isInputSchema(request) && (systemResolver == null || systemKey == null || systemKey.isBlank()
                || SystemResolution.UNKNOWN.equalsIgnoreCase(systemKey))) {
            recordUnregistered(request.producer(), resolution);
            return SessionEventIngestResult.invalid(request.eventId(), "REGISTERED_OWNER_REQUIRED");
        }

        if (online != null && online.applies(systemKey)) {
            var result = persistAuthorized(request, replayAccess, resolution, systemKey);
            online.session(request.producer(), request.eventId(), result);
            return result;
        }
        return persistAuthorized(request, replayAccess, resolution, systemKey);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.observability.metrics.OnlineSignalLedger online;

    private SessionEventIngestResult persistAuthorized(SessionEventIngestRequest request, ReplayAccess replayAccess,
                                                        SystemResolution resolution, String systemKey) {
        // Only an authorized attempt may inspect stored events, including after a rolled-back write.
        replayAccess.allowed = true;
        if (inboxRepository.existsByProducerAndEventId(request.producer(), request.eventId())) {
            return classifyDuplicate(request);
        }

        var sequenceOwner = factRepository.findByProducerAndSessionIdAndSequenceNo(
                request.producer(),
                request.sessionId(),
                request.sequence());
        if (sequenceOwner.isPresent()) {
            return sequenceOwner.get().getEventId().equals(request.eventId())
                    ? classifyDuplicate(request)
                    : SessionEventIngestResult.conflict(request.eventId());
        }

        Instant receivedAt = Instant.now();
        recordUnregistered(request.producer(), resolution);
        var existingFacts = factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                systemKey, request.producer(), request.sessionId());
        for (SessionFactEvent existing : existingFacts) {
            if (request.turnId() != null && isSettlement(request.eventType()) && conflictsWithSettlement(request, existing)) {
                return SessionEventIngestResult.eventConflict(request.eventId(), "INPUT_SETTLEMENT_CONFLICT");
            }
        }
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
        boolean springProductReceipt = SpringProductSessionReceipt.VERSION.equals(request.schemaVersion());
        boolean springTransferReceipt = SpringTransferSessionReceipt.VERSION.equals(request.schemaVersion());
        if (springProductReceipt) {
            String receiptError = SpringProductSessionReceipt.validate(request);
            if (receiptError != null) return receiptError;
        }
        if (springTransferReceipt) {
            String receiptError = SpringTransferSessionReceipt.validate(request);
            if (receiptError != null) return receiptError;
        }
        boolean hasAttempt = request.safeProjection().containsKey(SessionRequestAttempt.ID_FIELD);
        if (hasAttempt) {
            if (!SessionRequestAttempt.isSource(request.schemaVersion(), request.producer(), request.eventType())) {
                return "SAFE_PROJECTION_FIELD_NOT_ALLOWED";
            }
            if (!SessionRequestAttempt.validId(request.safeProjection().get(SessionRequestAttempt.ID_FIELD))) {
                return "ATTEMPT_ID_INVALID";
            }
        }
        if (request.safeProjection().containsKey(SessionRequestAttempt.TOKENS_MEASURED_FIELD)
                && (!hasAttempt || !Boolean.TRUE.equals(request.safeProjection().get(SessionRequestAttempt.TOKENS_MEASURED_FIELD))
                    || !(request.safeProjection().get("tokens") instanceof Integer tokens) || tokens < 0)) {
            return "ATTEMPT_TOKEN_EVIDENCE_INVALID";
        }
        if (isInputSchema(request)) {
            if (!request.eventId().matches("[0-9a-f]{64}")) return "EVENT_ID_INVALID";
            if (blank(request.eventType()) || !INPUT_SETTLEMENTS.containsKey(request.eventType())) return "EVENT_TYPE_INVALID";
            if (!INPUT_SETTLEMENTS.get(request.eventType()).equals(request.status())) return "STATUS_INVALID";
            if ("TURN_WAITING_USER".equals(eventType)) {
                if (!"WAITING_USER".equals(request.safeProjection().get("outcome_reason"))) {
                    return "OUTCOME_REASON_REQUIRED";
                }
            } else if (request.safeProjection().containsKey("outcome_reason")) {
                return "OUTCOME_REASON_INVALID";
            }
        }
        if (GraphIdentitySafety.isUnsafeIdentifier(request.graphRunId())
                || GraphIdentitySafety.isUnsafeIdentifier(request.resumeOfGraphRunId())
                || GraphIdentitySafety.isUnsafeIdentifier(request.graphId())) {
            return "GRAPH_IDENTIFIER_SENSITIVE";
        }
        if (!EVENT_TYPES.contains(eventType) && !(isInputSchema(request) && "TURN_WAITING_USER".equals(eventType))) {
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
            if (!SAFE_PROJECTION_FIELDS.contains(entry.getKey())
                    && !SessionRequestAttempt.ID_FIELD.equals(entry.getKey())
                    && !SessionRequestAttempt.TOKENS_MEASURED_FIELD.equals(entry.getKey())
                    && !(isInputSchema(request) && "outcome_reason".equals(entry.getKey()))
                    && !com.observability.ingest.BankInputExecutionIdentity.reserved(entry.getKey(),true)) {
                return "SAFE_PROJECTION_FIELD_NOT_ALLOWED";
            }
            if ("presentation".equals(entry.getKey())) {
                if (!isInputSchema(request)) return "SAFE_PROJECTION_FIELD_NOT_ALLOWED";
                try {
                    TurnPresentationValidator.validate(entry.getValue());
                } catch (IllegalArgumentException invalid) {
                    return invalid.getMessage();
                }
                continue;
            }
            if ("business_result".equals(entry.getKey())
                    || "business_result_state".equals(entry.getKey())
                    || "business_result_reason".equals(entry.getKey())) {
                if (!isInputSchema(request) && !springProductReceipt && !springTransferReceipt) {
                    return "SAFE_PROJECTION_FIELD_NOT_ALLOWED";
                }
                try {
                    com.observability.ingest.BusinessResultProjectionValidator.validateEnvelope(
                            request.safeProjection());
                    if (objectMapper.writeValueAsBytes(request).length
                            > com.observability.ingest.BusinessResultProjectionValidator.MAX_EVENT_BYTES) {
                        return "EVENT_TOO_LARGE";
                    }
                } catch (IllegalArgumentException invalid) {
                    return invalid.getMessage();
                } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
                    return "SAFE_PROJECTION_VALUE_INVALID";
                }
                continue;
            }
            Object value = entry.getValue();
            if ((isInputSchema(request) || springProductReceipt || springTransferReceipt) && value instanceof Number number) {
                try { new java.math.BigDecimal(number.toString()); }
                catch (NumberFormatException invalid) { return "SAFE_PROJECTION_VALUE_INVALID"; }
            }
            if (value != null
                    && !(value instanceof String)
                    && !(value instanceof Number)
                    && !(value instanceof Boolean)) {
                return "SAFE_PROJECTION_VALUE_INVALID";
            }
            int maxLength = hasAttempt && ("input_summary".equals(entry.getKey()) || "output_summary".equals(entry.getKey()))
                    ? 8192 : 512;
            if (value instanceof String text && text.length() > maxLength) {
                return "SAFE_PROJECTION_VALUE_TOO_LONG";
            }
        }
        try { maskProjection(request.safeProjection()); }
        catch (IllegalArgumentException unsafe) { return unsafe.getMessage(); }
        return null;
    }

    private boolean conflictsWithSettlement(SessionEventIngestRequest request, SessionFactEvent existing) {
        if (!request.turnId().equals(existing.getTurnId()) || !isSettlement(existing.getEventType())) return false;

        boolean incomingReceipt = isSpringReceiptSchema(request.schemaVersion());
        boolean existingReceipt = isSpringReceiptSchema(existing.getSchemaVersion());
        if (!incomingReceipt && !existingReceipt) {
            return isInputSchema(request) || INPUT_SCHEMA_VERSION.equals(existing.getSchemaVersion());
        }
        if (incomingReceipt == existingReceipt) return true;

        String legacyVersion = incomingReceipt ? existing.getSchemaVersion() : request.schemaVersion();
        String legacyType = incomingReceipt ? existing.getEventType() : request.eventType();
        if (!CURRENT_SCHEMA_VERSION.equals(legacyVersion)
                || !SessionRequestAttempt.isSource(legacyVersion, request.producer(), legacyType)) return true;

        Object incomingAttempt = request.safeProjection().get(SessionRequestAttempt.ID_FIELD);
        try {
            String existingAttempt = objectMapper.readTree(existing.getSafeProjectionJson())
                    .path(SessionRequestAttempt.ID_FIELD).asText(null);
            // Distinct legacy attempts retain their original meaning within the turn.
            return !SessionRequestAttempt.validId(incomingAttempt) || !SessionRequestAttempt.validId(existingAttempt)
                    || existingAttempt.equals(incomingAttempt);
        } catch (JsonProcessingException invalidStoredProjection) {
            return true;
        }
    }

    private static boolean isInputSchema(SessionEventIngestRequest request) {
        return INPUT_SCHEMA_VERSION.equals(request.schemaVersion());
    }

    private static boolean isSpringReceiptSchema(String version) {
        return SpringProductSessionReceipt.VERSION.equals(version) || SpringTransferSessionReceipt.VERSION.equals(version);
    }

    private static boolean isSettlement(String type) {
        return INPUT_SETTLEMENTS.containsKey(type) || "SESSION_CANCELLED".equals(type);
    }

    private SessionEventIngestResult classifyDuplicate(SessionEventIngestRequest request) {
        var existing = factRepository.findByProducerAndEventId(request.producer(), request.eventId());
        if (existing.isEmpty()) {
            throw new IllegalStateException("Session inbox has no corresponding fact");
        }
        if ((online == null || !online.applies(existing.get().getSystemKey()))
                && CURRENT_SCHEMA_VERSION.equals(request.schemaVersion())
                && CURRENT_SCHEMA_VERSION.equals(existing.get().getSchemaVersion())) {
            return SessionEventIngestResult.duplicate(request.eventId());
        }
        var canonicalizer = new SessionEnvelopeCanonicalizer(objectMapper);
        var incoming = SpringTransferSessionReceipt.VERSION.equals(request.schemaVersion())
                ? canonicalizer.incoming(request, springTransferProjection(request.safeProjection()))
                : canonicalizer.incoming(request);
        return incoming.equals(canonicalizer.stored(existing.get()))
                ? SessionEventIngestResult.duplicate(request.eventId())
                : SessionEventIngestResult.eventConflict(request.eventId(), "EVENT_CONTENT_CONFLICT");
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

    /** A malformed batch sibling must not poison healthy siblings or store raw body/exception text. */
    public String quarantineMalformedPayload(com.fasterxml.jackson.databind.JsonNode payload, String reason) {
        final String digest;
        try {
            digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(objectMapper.writeValueAsBytes(payload)));
        } catch (Exception impossible) {
            throw new IllegalStateException("Payload digest unavailable", impossible);
        }
        String producer = safeMetadata(payload, "producer", 64, "unattributed");
        String eventId = safeMetadata(payload, "event_id", 64, "malformed-" + digest.substring(0, 48));
        String session = safeMetadata(payload, "session_id", 128, null);
        String schema = safeMetadata(payload, "schema_version", 16, null);
        SessionEventIngestRequest envelope = new SessionEventIngestRequest(schema, eventId, null, null,
                producer, session, null, 0, null, null, null, null, null, null, java.util.Map.of());
        // Same local coordinator as normal facts; database uniqueness is still the final guard.
        java.util.function.Supplier<String> action = () -> transactionTemplate.execute(status -> {
            if (!quarantineRepository.existsByProducerAndEventId(producer, eventId)) {
                SessionEventQuarantine row = new SessionEventQuarantine(envelope, digest, reason, Instant.now());
                row.assignSystemKey(stampSystem(producer));
                quarantineRepository.saveAndFlush(row);
            }
            return eventId;
        });
        return coordinator == null ? action.get() : coordinator.execute("session", producer,
                session == null ? eventId : session, action);
    }

    private static String safeMetadata(com.fasterxml.jackson.databind.JsonNode payload, String key, int max, String fallback) {
        if (payload == null || !payload.path(key).isTextual()) return fallback;
        String value = payload.path(key).asText().trim();
        if (value.isBlank() || value.length() > max || !value.matches("[A-Za-z0-9_.:-]+")
                || com.observability.ingest.IngestMaskingPolicy.wouldMaskText(value)) return fallback;
        return value;
    }

    private String serializeProjection(SessionEventIngestRequest request) {
        try {
            if (SpringTransferSessionReceipt.VERSION.equals(request.schemaVersion())) {
                return objectMapper.writeValueAsString(springTransferProjection(request.safeProjection()));
            }
            Map<String, Object> projection = new LinkedHashMap<>(request.safeProjection());
            Object businessResult = projection.get("business_result");
            if (businessResult != null) {
                projection.put("business_result",
                        com.observability.ingest.BusinessResultProjectionValidator.validate(businessResult));
            }
            return objectMapper.writeValueAsString(maskProjection(projection));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Safe projection cannot be serialized", exception);
        }
    }

    private Map<String, Object> springTransferProjection(Map<String, Object> projection) {
        // The allowlisted receipt validates all text. Generic text masking could turn part
        // of an invocation UUID into a masked phone and sever the receipt's execution identity.
        var scalars = new LinkedHashMap<>(projection);
        scalars.remove("business_result");
        var masked = maskProjection(scalars);
        masked.put("business_result", SpringTransferSessionReceipt.validateProjection(projection));
        return masked;
    }

    private Map<String, Object> maskProjection(Map<String, Object> projection) {
        var group = com.observability.ingest.BankInputExecutionIdentity.group(projection,true);
        var content = group == null ? new LinkedHashMap<>(projection) : com.observability.ingest.BankInputExecutionIdentity.without(projection,true);
        boolean hasAttempt = content.containsKey(SessionRequestAttempt.ID_FIELD);
        Object attemptId = content.remove(SessionRequestAttempt.ID_FIELD);
        var masked = projectionMasking.mask(content);
        // The isolated writer carries an opaque HMAC. An incidental run of digits is not a phone.
        if (m3Dify && content.get("user_id_token") instanceof String actor && actor.matches("[a-f0-9]{64}"))
            masked.put("user_id_token", actor);
        if(hasAttempt) masked.put(SessionRequestAttempt.ID_FIELD,attemptId);
        if(group != null) masked.putAll(group.values(true));
        return masked;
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
        SystemResolution resolution = resolveSystem(producer);
        recordUnregistered(producer, resolution);
        return resolution.systemKey();
    }

    private SystemResolution resolveSystem(String producer) {
        return systemResolver == null ? SystemResolution.unregistered()
                : systemResolver.resolveProducer(producer);
    }

    private void recordUnregistered(String producer, SystemResolution resolution) {
        if (resolution != null && !resolution.matched() && rejectionLedger != null) {
            rejectionLedger.record(resolution.systemKey(), producer, "UNREGISTERED_SYSTEM", null);
        }
    }

    private static final class ReplayAccess {
        private boolean allowed;
    }

    static final class SpringAttemptScopeDenied extends ResponseStatusException {
        SpringAttemptScopeDenied() {
            super(HttpStatus.FORBIDDEN, "INGEST_SYSTEM_DENIED");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }
}
