package com.observability.ingest;

import com.observability.model.BusinessEvent;
import com.observability.repository.BusinessEventRepository;
import com.observability.service.BusinessEventMetricProjector;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;

/** Writes the client timing event and its metric facts after ingress has verified the turn. */
@Service
public class ClientTimingEventWriter {
    private final BusinessEventRepository events;
    private final BusinessEventMetricProjector projector;

    public ClientTimingEventWriter(BusinessEventRepository events, BusinessEventMetricProjector projector) {
        this.events = events;
        this.projector = projector;
    }

    @Transactional
    public Receipt write(VerifiedTurn turn, long durationMs, Instant receivedAt) {
        if (durationMs < 0 || durationMs > 3_600_000 || receivedAt == null) {
            throw new IllegalArgumentException("invalid client timing");
        }
        String eventId = eventId(turn);
        BusinessEvent existing = events.findByEventId(eventId).orElse(null);
        if (existing != null) {
            if (!sameSample(existing, turn, durationMs)) {
                throw new ConflictingTiming();
            }
            return new Receipt(eventId, true);
        }

        BusinessEvent event = new BusinessEvent();
        event.setEventId(eventId);
        event.setSystemKey(turn.systemKey());
        event.setProducer(turn.producer());
        event.setSessionId(turn.sessionId());
        event.setTurnId(turn.turnId());
        event.setTraceId(turn.traceId());
        event.setEventType("mbank_turn_client_timing");
        event.setSource("bound-client-timing");
        event.setChannel("mobile");
        event.setDurationMs(durationMs);
        event.setResult("completed");
        event.setCreatedAt(receivedAt);
        // The unique event ID backstops concurrent submissions. A losing transaction
        // rolls back before any facts are published, and can be retried as a readback.
        events.saveAndFlush(event);
        projector.project(event);
        return new Receipt(eventId, false);
    }

    private static boolean sameSample(BusinessEvent existing, VerifiedTurn turn, long durationMs) {
        return "bound-client-timing".equals(existing.getSource())
                && "mbank_turn_client_timing".equals(existing.getEventType())
                && "completed".equals(existing.getResult())
                && turn.systemKey().equals(existing.getSystemKey())
                && turn.producer().equals(existing.getProducer())
                && turn.sessionId().equals(existing.getSessionId())
                && turn.turnId().equals(existing.getTurnId())
                && Objects.equals(turn.traceId(), existing.getTraceId())
                && Objects.equals(durationMs, existing.getDurationMs());
    }

    private static String eventId(VerifiedTurn turn) {
        String identity = String.join("\u0000", "client-timing-v1", turn.systemKey(), turn.producer(),
                turn.sessionId(), turn.turnId());
        try {
            return "timing:" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    /** Created by the trusted ingress admission step, never deserialized from the browser. */
    public record VerifiedTurn(String systemKey, String producer, String sessionId, String turnId, String traceId) {
        public VerifiedTurn {
            requireId(systemKey, 64);
            requireId(producer, 64);
            requireId(sessionId, 64);
            requireId(turnId, 128);
            if (traceId != null) requireId(traceId, 64);
        }

        private static void requireId(String id, int max) {
            if (id == null || id.isBlank() || id.length() > max || id.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("invalid verified turn identity");
            }
        }
    }

    public record Receipt(String eventId, boolean replay) {}

    public static final class ConflictingTiming extends RuntimeException {}
}
