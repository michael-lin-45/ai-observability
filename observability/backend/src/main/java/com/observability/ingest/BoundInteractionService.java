/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 */
package com.observability.ingest;

import com.observability.model.BusinessEvent;
import com.observability.repository.BusinessEventRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Verifies and ingests server-bound card interactions (79 supplement §5).
 *
 * <p>The browser sends nothing but the binding and one allowed action; every identity
 * field comes from the HMAC-verified payload. The stable event id is SHA-256 of the
 * fixed nonce+action encoding, so each binding counts each action at most once: replays
 * return the same receipt, and a colliding id with different content is a conflict.</p>
 */
public class BoundInteractionService {

    /** Wire prefix fixed by the cross-framework contract. */
    public static final String PREFIX = "OBS_INTERACTION_BINDING_V1.";

    private static final Set<String> FIELDS = Set.of("schema", "keyId", "systemKey", "producer",
            "sessionId", "turnId", "cardId", "flowId", "actions", "nonce", "issuedAt", "expiresAt");
    private static final Set<String> ACTIONS = Set.of("shown", "clicked");
    private static final Map<String, String> ACTION_TO_EVENT = Map.of(
            "shown", "mbank_result_card_impression",
            "clicked", "mbank_result_card_click");
    private static final long CLOCK_SKEW_MS = 30_000;
    private static final int MAX_TOKEN_LENGTH = 4096;

    private final BusinessEventRepository repository;
    private final Map<String, byte[]> keys;

    public BoundInteractionService(BusinessEventRepository repository, Map<String, byte[]> keys) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.keys = Map.copyOf(Objects.requireNonNull(keys, "keys"));
    }

    /**
     * Verify one bound interaction and persist it exactly once.
     *
     * @param token  binding as issued to the page
     * @param action one allowed action
     * @return receipt with the stable event id
     */
    public Receipt accept(String token, String action) {
        Map<String, Object> payload = verify(token, action);
        String eventId = eventId(String.valueOf(payload.get("nonce")), action);
        BusinessEvent event = new BusinessEvent();
        event.setEventId(eventId);
        event.setSystemKey(text(payload, "systemKey", 64));
        event.setProducer(text(payload, "producer", 64));
        event.setSessionId(text(payload, "sessionId", 64));
        event.setTurnId(text(payload, "turnId", 128));
        event.setCardId(text(payload, "cardId", 128));
        event.setFlowId(text(payload, "flowId", 128));
        event.setEventType(ACTION_TO_EVENT.get(action));
        event.setSource("bound");
        event.setChannel("mobile");
        event.setCreatedAt(Instant.now());
        // Pre-check keeps replays and conflicts off the failed-flush path entirely; the
        // unique constraint still backstops a concurrent race (conservatively a conflict -
        // the deterministic id lets a legitimate client retry into the replay branch).
        BusinessEvent existing = repository.findByEventId(eventId).orElse(null);
        if (existing != null) {
            if (!sameContent(existing, event)) {
                throw new ConflictException();
            }
            return new Receipt(eventId, true);
        }
        try {
            repository.saveAndFlush(event);
        } catch (DataIntegrityViolationException concurrentRace) {
            throw new ConflictException();
        }
        return new Receipt(eventId, false);
    }

    /** Verified payload map, or an exception carrying the mapped HTTP semantics. */
    public Map<String, Object> verify(String token, String action) {
        if (token == null || token.length() > MAX_TOKEN_LENGTH || !token.startsWith(PREFIX)) {
            throw new BadRequestException();
        }
        String[] parts = token.substring(PREFIX.length()).split("\\.");
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            throw new BadRequestException();
        }
        if (action == null || !ACTIONS.contains(action)) {
            throw new BadRequestException();
        }
        byte[] payloadBytes;
        try {
            payloadBytes = java.util.Base64.getUrlDecoder().decode(parts[0]);
        } catch (IllegalArgumentException malformed) {
            throw new BadRequestException();
        }
        Map<String, Object> payload = parseStrict(payloadBytes);
        if (!FIELDS.equals(payload.keySet())) {
            throw new BadRequestException();
        }
        if (!"1".equals(payload.get("schema"))) {
            throw new BadRequestException();
        }
        byte[] key = keys.get(String.valueOf(payload.get("keyId")));
        if (key == null) {
            throw new UnauthorizedException();
        }
        if (!MessageDigest.isEqual(mac(parts[0], key),
                java.util.Base64.getUrlDecoder().decode(parts[1]))) {
            throw new UnauthorizedException();
        }
        List<?> actions = payload.get("actions") instanceof List<?> list ? list : null;
        if (actions == null || actions.isEmpty() || actions.size() > 4 || !actions.contains(action)) {
            throw new BadRequestException();
        }
        long issuedAt = whole(payload.get("issuedAt"));
        long expiresAt = whole(payload.get("expiresAt"));
        long now = System.currentTimeMillis();
        if (issuedAt > now + CLOCK_SKEW_MS || expiresAt < issuedAt || now > expiresAt + CLOCK_SKEW_MS) {
            throw new ExpiredException();
        }
        return payload;
    }

    private static boolean sameContent(BusinessEvent existing, BusinessEvent incoming) {
        return Objects.equals(existing.getEventType(), incoming.getEventType())
                && Objects.equals(existing.getCardId(), incoming.getCardId())
                && Objects.equals(existing.getSystemKey(), incoming.getSystemKey())
                && Objects.equals(existing.getProducer(), incoming.getProducer())
                && Objects.equals(existing.getSessionId(), incoming.getSessionId())
                && Objects.equals(existing.getTurnId(), incoming.getTurnId());
    }

    /** Stable id: SHA-256 of the fixed nonce NUL action encoding. */
    static String eventId(String nonce, String action) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(nonce.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(action.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static Map<String, Object> parseStrict(byte[] payloadBytes) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper =
                    new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            Object parsed = mapper.readValue(payloadBytes, Object.class);
            if (!(parsed instanceof Map<?, ?> map)) {
                throw new BadRequestException();
            }
            Map<String, Object> result = new java.util.LinkedHashMap<>();
            map.forEach((key, value) -> result.put(String.valueOf(key), value));
            return result;
        } catch (java.io.IOException malformed) {
            throw new BadRequestException();
        }
    }

    private static byte[] mac(String encodedPayload, byte[] key) {
        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(key, "HmacSHA256"));
            return hmac.doFinal(encodedPayload.getBytes(StandardCharsets.US_ASCII));
        } catch (java.security.GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static String text(Map<String, Object> payload, String key, int max) {
        Object value = payload.get(key);
        if (!(value instanceof String text) || text.isBlank() || text.length() > max) {
            throw new BadRequestException();
        }
        return text;
    }

    private static long whole(Object raw) {
        if (!(raw instanceof Number number) || !(number instanceof Integer || number instanceof Long)) {
            throw new BadRequestException();
        }
        return number.longValue();
    }

    /** Receipt returned to the page; identical for replays. */
    public record Receipt(String eventId, boolean replay) { }

    public static class BadRequestException extends RuntimeException { }

    public static class UnauthorizedException extends RuntimeException { }

    public static class ExpiredException extends RuntimeException { }

    public static class ConflictException extends RuntimeException { }
}
