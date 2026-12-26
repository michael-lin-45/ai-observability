package com.observability.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionTurnRepository;
import com.observability.session.SessionFactEventRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Projects terminal outcomes from the registered credit-card gateway without borrowing session content. */
@Component
final class CreditCardTraceBusinessProjection {
    private static final String SYSTEM = "credit-card-jiuwen-java";
    private static final String GATEWAY = "card-gateway";
    private static final String OPERATION = "POST /api/bank/chat";
    private static final Map<String, String> TERMINALS = Map.of(
            "TURN_COMPLETED", "COMPLETED", "TURN_FAILED", "FAILED",
            "SESSION_CANCELLED", "CANCELLED", "TURN_CANCELLED", "CANCELLED");

    private final SystemDirectory directory;
    private final SessionFactEventRepository facts;
    private final SessionTurnRepository turns;
    private final ObjectMapper mapper;

    CreditCardTraceBusinessProjection(SystemDirectory directory, SessionFactEventRepository facts,
                                      SessionTurnRepository turns, ObjectMapper mapper) {
        this.directory = directory;
        this.facts = facts;
        this.turns = turns;
        this.mapper = mapper;
    }

    record Projection(String status, String eventId, String turnId) {}

    static boolean handles(List<SpanEntity> spans) {
        return spans.stream().anyMatch(span -> SYSTEM.equals(span.getSystemKey()));
    }

    Optional<Projection> resolve(String traceId, List<SpanEntity> spans) {
        SpanEntity root = gatewayRoot(traceId, spans);
        if (root == null || !ownsGateway()) return Optional.empty();
        try {
            JsonNode attrs = mapper.readTree(root.getAttributes());
            if (!attrs.isObject()) return Optional.empty();
            String sessionId = coordinate(attrs.path("session.id"));
            String turnId = coordinate(attrs.path("turn.id"));
            if (sessionId == null || turnId == null || !coordinatesAgree(spans, sessionId, turnId)) {
                return Optional.empty();
            }

            var terminalFacts = facts.findByTraceIdAndSystemKey(traceId, SYSTEM).stream()
                    .filter(fact -> SYSTEM.equals(fact.getSystemKey()) && GATEWAY.equals(fact.getProducer())
                            && sessionId.equals(fact.getSessionId()) && traceId.equals(fact.getTraceId())
                            && TERMINALS.containsKey(fact.getEventType()))
                    .toList();
            if (terminalFacts.size() != 1) return Optional.empty();
            var fact = terminalFacts.get(0);
            String status = TERMINALS.get(fact.getEventType());
            if (!"1.0".equals(fact.getSchemaVersion()) || !turnId.equals(fact.getTurnId())
                    || !status.equals(fact.getStatus()) || fact.getSequenceNo() == null
                    || fact.getSequenceNo() < 1 || fact.getEventId() == null || fact.getEventId().isBlank()) {
                return Optional.empty();
            }
            var exactTurns = turns.findBySystemKeyAndProducerAndSessionIdAndTraceId(SYSTEM, GATEWAY, sessionId, traceId);
            if (exactTurns.size() != 1) return Optional.empty();
            var turn = exactTurns.get(0);
            if (!SYSTEM.equals(turn.getSystemKey()) || !GATEWAY.equals(turn.getProducer())
                    || !sessionId.equals(turn.getSessionId()) || !traceId.equals(turn.getTraceId())
                    || !turnId.equals(turn.getTurnId()) || !Objects.equals(fact.getSequenceNo(), turn.getSequenceNo())
                    || turn.getStatus() == null || !status.equals(turn.getStatus().toUpperCase(Locale.ROOT))) {
                return Optional.empty();
            }
            return Optional.of(new Projection(status, fact.getEventId(), turnId));
        } catch (JsonProcessingException malformedCoordinates) {
            return Optional.empty();
        }
    }

    private boolean ownsGateway() {
        List<RegisteredSystem> owners = directory.systems().stream()
                .filter(system -> system.resourceServiceNames().contains(GATEWAY)).toList();
        return owners.size() == 1 && SYSTEM.equals(owners.get(0).systemKey())
                && "ACTIVE".equals(owners.get(0).status())
                && directory.systemKeyForProducer(GATEWAY).filter(SYSTEM::equals).isPresent();
    }

    private static SpanEntity gatewayRoot(String traceId, List<SpanEntity> spans) {
        Map<String, SpanEntity> byId = new HashMap<>();
        List<SpanEntity> roots = new ArrayList<>();
        for (SpanEntity span : spans) {
            if (!SYSTEM.equals(span.getSystemKey()) || !traceId.equals(span.getTraceId())
                    || span.getSpanId() == null || span.getSpanId().isBlank()
                    || byId.put(span.getSpanId(), span) != null) return null;
            String parent = span.getParentSpanId();
            if (parent == null || parent.isBlank() || parent.chars().allMatch(c -> c == '0')) roots.add(span);
        }
        if (roots.size() != 1) return null;
        SpanEntity root = roots.get(0);
        if (!GATEWAY.equals(root.getServiceName()) || !"SERVER".equals(root.getKind())
                || !(OPERATION.equals(root.getOperationName()) || (OPERATION + "/stream").equals(root.getOperationName()))
                || root.getAttributes() == null) return null;
        Set<String> connected = new HashSet<>(Set.of(root.getSpanId()));
        for (SpanEntity span : spans) {
            Set<String> path = new HashSet<>();
            SpanEntity cursor = span;
            while (!connected.contains(cursor.getSpanId())) {
                if (!path.add(cursor.getSpanId())) return null;
                cursor = byId.get(cursor.getParentSpanId());
                if (cursor == null) return null;
            }
            connected.addAll(path);
        }
        return root;
    }

    private boolean coordinatesAgree(List<SpanEntity> spans, String sessionId, String turnId)
            throws JsonProcessingException {
        for (SpanEntity span : spans) {
            String raw = span.getAttributes();
            if (raw == null || raw.isBlank()) continue;
            JsonNode attrs = mapper.readTree(raw);
            if (!attrs.isObject() || !matches(attrs, sessionId, "session.id", "session_id", "openjiuwen.session_id", "sessionId")
                    || !matches(attrs, turnId, "turn.id", "turn_id")
                    || !matches(attrs, GATEWAY, "obs.producer")) return false;
        }
        return true;
    }

    private static boolean matches(JsonNode attrs, String expected, String... keys) {
        for (String key : keys) {
            if (attrs.has(key) && !expected.equals(coordinate(attrs.get(key)))) return false;
        }
        return true;
    }

    private static String coordinate(JsonNode value) {
        if (!value.isTextual()) return null;
        String text = value.textValue();
        return !text.isBlank() && text.length() <= 128 && text.equals(text.trim()) ? text : null;
    }
}
