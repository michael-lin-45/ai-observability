package com.observability.session;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@org.springframework.context.annotation.Import(com.observability.ingest.IngestMutationCoordinator.class)
public class SessionMaterializer {

    private static final TypeReference<Map<String, Object>> PROJECTION_TYPE = new TypeReference<>() { };

    private final SessionFactEventRepository factRepository;
    private final SessionRepository sessionRepository;
    private final SessionTurnRepository turnRepository;
    private final ObjectMapper objectMapper;
    private final com.observability.ingest.IngestMutationCoordinator coordinator;

    public SessionMaterializer(
            SessionFactEventRepository factRepository,
            SessionRepository sessionRepository,
            SessionTurnRepository turnRepository,
            ObjectMapper objectMapper) {
        this(factRepository, sessionRepository, turnRepository, objectMapper, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SessionMaterializer(SessionFactEventRepository factRepository, SessionRepository sessionRepository,
                               SessionTurnRepository turnRepository, ObjectMapper objectMapper,
                               com.observability.ingest.IngestMutationCoordinator coordinator) {
        this.factRepository = factRepository;
        this.sessionRepository = sessionRepository;
        this.turnRepository = turnRepository;
        this.objectMapper = objectMapper;
        this.coordinator = coordinator;
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void rebuild(SessionIdentity identity) {
        if (coordinator == null) rebuild(identity, true);
        else coordinator.execute("session", identity.producer(), identity.sessionId(), () -> {
            rebuild(identity, true);
            return null;
        });
    }

    private void rebuild(SessionIdentity identity, boolean replaceTurns) {
        String sessionId = identity.sessionId();
        List<SessionFactEvent> facts = factRepository
                .findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                        identity.systemKey(), identity.producer(), sessionId);
        if (facts.isEmpty()) {
            return;
        }
        if (replaceTurns) removeStaleUnknownShellIfAny(identity);

        Session session = sessionRepository
                .findBySystemKeyAndProducerAndSessionId(identity.systemKey(), identity.producer(), sessionId)
                .orElseGet(Session::new);
        session.setSessionId(sessionId);
        session.setSystemKey(identity.systemKey());
        session.setProducer(identity.producer());

        Instant firstOccurredAt = null;
        Instant lastOccurredAt = null;
        Instant firstFeedbackAt = null;
        Instant lastFeedbackAt = null;
        String channel = session.getChannel() == null ? "chat" : session.getChannel();
        String userId = session.getUserId();
        String sessionStatus = "active";
        long explicitSessionTerminalSequence = 0;
        boolean wholeSessionCancelled = false;
        String satisfactionRating = session.getSatisfactionRating();
        boolean sessionRerouted = false;
        Map<String, TurnState> turnStates = new LinkedHashMap<>();

        for (SessionFactEvent fact : facts) {
            String eventType = fact.getEventType();
            if ("USER_FEEDBACK_RECORDED".equals(eventType)) {
                firstFeedbackAt = earlier(firstFeedbackAt, fact.getOccurredAt());
                lastFeedbackAt = later(lastFeedbackAt, fact.getOccurredAt());
            } else {
                firstOccurredAt = earlier(firstOccurredAt, fact.getOccurredAt());
                lastOccurredAt = later(lastOccurredAt, fact.getOccurredAt());
            }
            Map<String, Object> projection = readProjection(fact.getSafeProjectionJson());

            channel = text(projection.get("channel"), channel);
            userId = text(projection.get("user_id_token"), userId);
            sessionRerouted = sessionRerouted || bool(projection.get("rerouted"));

            TurnState existingTurn = fact.getTurnId() == null ? null : turnStates.get(fact.getTurnId());
            // Session lifecycle signals may carry a task/turn identity too. Check it before
            // setting the session status, otherwise a late SESSION_COMPLETED revives a
            // cancelled task while its turn remains cancelled. Facts are retained unchanged.
            if ("SESSION_COMPLETED".equals(eventType)
                    && ((existingTurn != null && "cancelled".equals(existingTurn.status))
                        || (fact.getTurnId() == null && "cancelled".equals(sessionStatus)))) {
                continue;
            }
            if ("SESSION_COMPLETED".equals(eventType)) {
                sessionStatus = "completed";
                explicitSessionTerminalSequence = fact.getSequenceNo();
            } else if ("SESSION_CANCELLED".equals(eventType)) {
                sessionStatus = "cancelled";
                explicitSessionTerminalSequence = fact.getSequenceNo();
                wholeSessionCancelled |= fact.getTurnId() == null;
            } else if ("USER_FEEDBACK_RECORDED".equals(eventType)) {
                satisfactionRating = text(projection.get("feedback_rating"), satisfactionRating);
            }

            if ("SESSION_CANCELLED".equals(eventType) && fact.getTurnId() == null) {
                for (TurnState open : turnStates.values()) {
                    if ("active".equals(open.status)) {
                        open.status = "cancelled";
                        open.sequenceNo = Math.max(open.sequenceNo, fact.getSequenceNo());
                        open.timestamp = later(open.timestamp, fact.getOccurredAt());
                    }
                }
            }
            if ((!isTurnOrGraphEvent(eventType) && !"SESSION_CANCELLED".equals(eventType))
                    || fact.getTurnId() == null) {
                continue;
            }

            TurnState state = turnStates.computeIfAbsent(
                    fact.getTurnId(),
                    ignored -> new TurnState(fact.getTurnId(), fact.getSequenceNo(), fact.getOccurredAt()));
            // A source conflict remains in the fact log, but must not reopen a cancelled turn
            // or replace its terminal boundary/content. Distinct turn ids remain independent.
            if ("cancelled".equals(state.status)) {
                continue;
            }
            if (state.inputSettled && !"1.1".equals(fact.getSchemaVersion())) {
                continue;
            }
            SessionRequestAttempt attempt = SessionRequestAttempt.from(fact, projection);
            if (attempt != null && !state.beginAttempt(attempt.attemptId())) {
                continue;
            }
            state.sequenceNo = Math.max(state.sequenceNo, fact.getSequenceNo());
            state.timestamp = later(state.timestamp, fact.getOccurredAt());
            state.traceId = text(fact.getTraceId(), state.traceId);
            state.graphRunId = text(fact.getGraphRunId(), state.graphRunId);
            state.payloadRef = text(fact.getPayloadRef(), state.payloadRef);
            state.inputSummary = text(projection.get("input_summary"), state.inputSummary);
            state.outputSummary = text(projection.get("output_summary"), state.outputSummary);
            state.intent = text(projection.get("intent"), state.intent);
            state.agentPath = text(projection.get("agent_path"), state.agentPath);
            state.confidence = decimal(projection.get("confidence"), state.confidence);
            state.durationMs = whole(projection.get("duration_ms"), state.durationMs);
            state.tokens = attempt == null ? integer(projection.get("tokens"), state.tokens) : attempt.tokens();
            state.rerouted = state.rerouted || bool(projection.get("rerouted"));

            if ("1.1".equals(fact.getSchemaVersion())) {
                state.inputSettled = true;
                state.terminalInput = true;
                state.status = switch (eventType) {
                    case "TURN_WAITING_USER" -> "waiting_user";
                    case "TURN_FAILED" -> "failed";
                    case "TURN_COMPLETED" -> "completed";
                    default -> throw new IllegalStateException("Unsupported stored input settlement");
                };
            } else if ("GRAPH_RUN_WAITING_USER".equals(eventType)) {
                state.status = "waiting_user";
            } else if ("GRAPH_RUN_FAILED".equals(eventType) || "TURN_FAILED".equals(eventType)) {
                state.status = "failed";
                state.terminalInput = "TURN_FAILED".equals(eventType);
                sessionStatus = "error";
            } else if ("TURN_COMPLETED".equals(eventType)) {
                state.status = normalizedStatus(fact.getStatus(), "completed");
                state.terminalInput = true;
                // Legacy Spring settles the HTTP attempt while its conversation waits for another input.
                state.springLegacyWaitingSequence = "1.0".equals(fact.getSchemaVersion())
                        && "mobile-ai-bank-agent".equals(fact.getProducer()) && "waiting".equals(state.status)
                        ? fact.getSequenceNo() : 0;
                if (!"error".equals(sessionStatus)) {
                    sessionStatus = "completed";
                }
            } else if ("SESSION_CANCELLED".equals(eventType)) {
                state.status = "cancelled";
                state.terminalInput = true;
            } else if ("TURN_STARTED".equals(eventType) && !"cancelled".equals(state.status)) {
                state.status = "active";
            }
        }

        List<TurnState> orderedTurns = new ArrayList<>(turnStates.values());
        orderedTurns.sort(Comparator
                .comparingLong((TurnState state) -> state.firstSequence)
                .thenComparing(state -> state.turnId));

        // New input settlements are final for that input, not for the whole conversation.
        // A global cancellation still overrides the latest governed input settlement.
        if (facts.stream().anyMatch(fact -> "1.1".equals(fact.getSchemaVersion()))) {
            if (wholeSessionCancelled) {
                sessionStatus = "cancelled";
            } else {
                TurnState latest = null;
                for (TurnState state : orderedTurns) {
                    if (state.terminalInput) latest = state;
                }
                if (latest != null) sessionStatus = "failed".equals(latest.status) ? "error" : latest.status;
            }
        } else if ("completed".equals(sessionStatus) && !wholeSessionCancelled && !orderedTurns.isEmpty()) {
            TurnState latest = orderedTurns.get(orderedTurns.size() - 1);
            if (latest.springLegacyWaitingSequence > explicitSessionTerminalSequence
                    && "waiting".equals(latest.status)) {
                sessionStatus = "waiting_user";
            }
        }

        // Feedback can arrive after a session has ended. Only feedback-only projections
        // need its timestamp, since they have no activity window of their own.
        if (firstOccurredAt == null) {
            firstOccurredAt = firstFeedbackAt;
            lastOccurredAt = lastFeedbackAt;
        }
        session.setUserId(userId == null ? "unknown" : userId);
        session.setChannel(channel);
        session.setStartTime(firstOccurredAt);
        session.setEndTime(lastOccurredAt);
        session.setDurationSeconds(durationSeconds(firstOccurredAt, lastOccurredAt));
        session.setDurationMs(sessionDuration(firstOccurredAt, lastOccurredAt, orderedTurns));
        session.setTurnCount(orderedTurns.size());
        session.setIntentFlow(intentFlow(orderedTurns));
        session.setTotalTokens(sessionTokens(orderedTurns));
        session.setStatus(sessionStatus);
        session.setSatisfactionRating(satisfactionRating);
        session.setRerouteTriggered(sessionRerouted || orderedTurns.stream().anyMatch(state -> state.rerouted));
        sessionRepository.saveAndFlush(session);

        // Restored turns may contain richer original content than the reliable summary.
        // Recovery can create a missing parent, but must never recreate those child rows.
        if (!replaceTurns) return;

        turnRepository.deleteByIdentity(identity.systemKey(), identity.producer(), sessionId);
        int turnNumber = 1;
        for (TurnState state : orderedTurns) {
            SessionTurn turn = new SessionTurn();
            turn.setSessionId(sessionId);
            turn.setSystemKey(identity.systemKey());
            turn.setProducer(identity.producer());
            turn.setTurnId(state.turnId);
            turn.setSequenceNo(state.sequenceNo);
            turn.setTurnNumber(turnNumber++);
            turn.setUserMessage(state.inputSummary == null ? "" : state.inputSummary);
            turn.setAiResponse(state.outputSummary == null ? "" : state.outputSummary);
            turn.setIntent(state.intent == null ? "UNKNOWN" : state.intent);
            turn.setAgentPath(state.agentPath == null ? "" : state.agentPath);
            turn.setConfidence(state.confidence);
            turn.setDurationMs(state.durationMs);
            turn.setTokens(state.tokens);
            turn.setStatus(state.status);
            turn.setTraceId(state.traceId == null ? "" : state.traceId);
            turn.setGraphRunId(state.graphRunId);
            turn.setPayloadRef(state.payloadRef);
            turn.setPayloadAvailable(state.payloadRef != null);
            turn.setRerouteTriggered(state.rerouted);
            turn.setTimestamp(state.timestamp);
            turnRepository.save(turn);
        }
        turnRepository.flush();
    }

    @Transactional
    public void rebuildMissingSession(SessionIdentity identity) {
        // Explicit stopped-writer recovery owns a SERIALIZABLE transaction and its content
        // fingerprint. Do not open a new lock-row initializer inside that frozen snapshot.
        // This maintenance-only method is not called by live ingest or exposed over HTTP.
        rebuildMissingLocked(identity);
    }

    private void rebuildMissingLocked(SessionIdentity identity) {
        if (sessionRepository.findBySystemKeyAndProducerAndSessionId(
                identity.systemKey(), identity.producer(), identity.sessionId()).isPresent()) {
            throw new IllegalStateException("PARENT_ALREADY_EXISTS");
        }
        if (factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                identity.systemKey(), identity.producer(), identity.sessionId()).isEmpty()) {
            throw new IllegalStateException("NO_RELIABLE_IDENTITY");
        }
        rebuild(identity, false);
    }

    /**
     * B1-R06 (design §N.1.2 item 5): a legacy {@code producer='unknown'} projection without fact
     * events of its own is a stale shell once real events arrive under the same system — it is
     * removed so the session never shows twice. An unknown identity backed by its own facts is a
     * genuine projection and is kept untouched.
     */
    private void removeStaleUnknownShellIfAny(SessionIdentity identity) {
        if ("unknown".equals(identity.producer())) {
            return;
        }
        boolean shellHasOwnFacts = !factRepository
                .findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                        identity.systemKey(), "unknown", identity.sessionId())
                .isEmpty();
        if (shellHasOwnFacts) {
            return;
        }
        turnRepository.deleteByIdentity(identity.systemKey(), "unknown", identity.sessionId());
        sessionRepository.deleteBySystemKeyAndProducerAndSessionId(
                identity.systemKey(), "unknown", identity.sessionId());
    }

    private Map<String, Object> readProjection(String json) {
        try {
            return objectMapper.readValue(json, PROJECTION_TYPE);
        } catch (Exception exception) {
            throw new IllegalStateException("Stored safe projection is invalid", exception);
        }
    }

    private static boolean isTurnOrGraphEvent(String eventType) {
        return eventType != null && (eventType.startsWith("TURN_") || eventType.startsWith("GRAPH_RUN_"));
    }

    private static Instant earlier(Instant current, Instant candidate) {
        if (current == null) {
            return candidate;
        }
        return candidate != null && candidate.isBefore(current) ? candidate : current;
    }

    private static Instant later(Instant current, Instant candidate) {
        if (current == null) {
            return candidate;
        }
        return candidate != null && candidate.isAfter(current) ? candidate : current;
    }

    /** 起止相同或缺失时没有测到时长，保持空，不写成 0。 */
    private static Long durationSeconds(Instant start, Instant end) {
        if (start == null || end == null || !end.isAfter(start)) {
            return null;
        }
        return Duration.between(start, end).getSeconds();
    }

    private static Long durationMillis(Instant start, Instant end) {
        if (start == null || end == null || !end.isAfter(start)) {
            return null;
        }
        return Duration.between(start, end).toMillis();
    }

    /** 每一轮都有 duration_ms 才求和；否则只用事实起止的实测跨度。两边都没有则空。 */
    private static Long sessionDuration(Instant start, Instant end, List<TurnState> turns) {
        boolean any = false;
        boolean missing = false;
        long known = 0;
        for (TurnState state : turns) {
            if (state.durationMs == null) {
                missing = true;
            } else {
                any = true;
                known += state.durationMs;
            }
        }
        Long eventSpan = durationMillis(start, end);
        if (any && !missing) {
            return eventSpan == null ? known : Math.max(eventSpan, known);
        }
        return eventSpan;
    }

    /** 每一轮都有 tokens 才求和。缺任何一轮就是缺数，不把缺的轮当成 0。 */
    private static Long sessionTokens(List<TurnState> turns) {
        if (turns.isEmpty()) {
            return null;
        }
        long known = 0;
        for (TurnState state : turns) {
            if (state.tokens == null) {
                return null;
            }
            known += state.tokens;
        }
        return known;
    }

    private static String intentFlow(List<TurnState> turns) {
        return turns.stream()
                .map(state -> state.intent)
                .filter(value -> value != null && !value.isBlank())
                .reduce((left, right) -> left + " → " + right)
                .orElse(null);
    }

    private static String text(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? fallback : text;
    }

    private static Double decimal(Object value, Double fallback) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return fallback;
    }

    private static Long whole(Object value, Long fallback) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return fallback;
    }

    private static Integer integer(Object value, Integer fallback) {
        if (value instanceof Number number) {
            long candidate = number.longValue();
            if (candidate < 0) {
                return 0;
            }
            return candidate > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) candidate;
        }
        return fallback;
    }

    private static boolean bool(Object value) {
        return value instanceof Boolean flag && flag;
    }

    private static String normalizedStatus(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static final class TurnState {

        private final String turnId;
        private final long firstSequence;
        private final Set<String> requestAttempts = new HashSet<>();
        private long sequenceNo;
        private Instant timestamp;
        private String inputSummary;
        private String outputSummary;
        private String intent;
        private String agentPath;
        private Double confidence;
        private Long durationMs;
        private Integer tokens;
        private String status = "active";
        private String traceId;
        private String graphRunId;
        private String payloadRef;
        private boolean rerouted;
        private boolean inputSettled;
        private boolean terminalInput;
        private long springLegacyWaitingSequence;

        private TurnState(String turnId, long firstSequence, Instant timestamp) {
            this.turnId = turnId;
            this.firstSequence = firstSequence;
            this.sequenceNo = firstSequence;
            this.timestamp = timestamp;
        }

        private boolean beginAttempt(String attemptId) {
            if (!requestAttempts.add(attemptId)) return false;
            // The producer reports a complete projection for each HTTP attempt.
            inputSummary = null;
            outputSummary = null;
            intent = null;
            agentPath = null;
            confidence = null;
            durationMs = null;
            tokens = null;
            traceId = null;
            graphRunId = null;
            payloadRef = null;
            rerouted = false;
            return true;
        }
    }
}
