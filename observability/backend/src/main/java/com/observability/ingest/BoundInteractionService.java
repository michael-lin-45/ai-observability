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

    /** Wire prefixes fixed by the cross-framework contract. */
    public static final String PREFIX = "OBS_INTERACTION_BINDING_V1.";
    public static final String SEARCH_PREFIX = "OBS_INTERACTION_BINDING_V2.";

    private static final Set<String> FIELDS = Set.of("schema", "keyId", "systemKey", "producer",
            "sessionId", "turnId", "cardId", "flowId", "actions", "nonce", "issuedAt", "expiresAt");
    private static final Set<String> SEARCH_FIELDS = searchFields();
    private static final Set<String> ACTIONS = Set.of("shown", "clicked");
    private static final Map<String, String> ACTION_TO_EVENT = Map.of(
            "shown", "mbank_result_card_impression",
            "clicked", "mbank_result_card_click");
    private static final long CLOCK_SKEW_MS = 30_000;
    private static final long SEARCH_LIFETIME_MS = 300_000;
    private static final int MAX_TOKEN_LENGTH = 4096;

    private final BusinessEventRepository repository;
    private final Map<String, byte[]> keys;
    private final SystemDirectory directory;
    private final Map<String, IssuerScope> issuers;

    /** Trusted deployment identity, never taken from the signed payload itself. */
    public record IssuerScope(String systemKey, String producer) {
        public IssuerScope {
            if (systemKey == null || systemKey.isBlank() || producer == null || producer.isBlank()) {
                throw new IllegalArgumentException("bound interaction issuer scope is incomplete");
            }
        }
    }

    /**
     * @param repository business event store
     * @param keys       accepted key ids mapped to HMAC secrets
     * @param directory  system/producer registry; a verified binding may only write
     *                   inside the system its producer really belongs to
     */
    public BoundInteractionService(BusinessEventRepository repository, Map<String, byte[]> keys,
            SystemDirectory directory, Map<String, IssuerScope> issuers) {
        this.repository = Objects.requireNonNull(repository, "repository");
        Objects.requireNonNull(keys, "keys");
        this.issuers = Map.copyOf(Objects.requireNonNull(issuers, "issuers"));
        if (keys.isEmpty() || !keys.keySet().equals(this.issuers.keySet())) {
            throw new IllegalArgumentException("each bound interaction key requires one trusted issuer scope");
        }
        Map<String, byte[]> copied = new java.util.LinkedHashMap<>();
        keys.forEach((id, secret) -> {
            if (id == null || id.isBlank() || secret == null || secret.length < 32) {
                throw new IllegalArgumentException("bound interaction key is missing or weak");
            }
            copied.put(id, secret.clone());
        });
        this.keys = Map.copyOf(copied);
        this.directory = Objects.requireNonNull(directory, "directory");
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
        boolean search = "2".equals(payload.get("schema"));
        String systemKey = text(payload, "systemKey", 64);
        String producer = text(payload, "producer", 64);
        // A verified signature proves only that a key holder signed this payload. It
        // never grants the right to write another system's events: the producer must
        // resolve to the very system the payload claims (79 §6.2).
        IssuerScope issuer = issuers.get(String.valueOf(payload.get("keyId")));
        if (issuer == null || !issuer.systemKey().equals(systemKey) || !issuer.producer().equals(producer)) {
            throw new UnregisteredException();
        }
        requireRegistered(systemKey, producer);
        String nonce = text(payload, "nonce", 128);
        String eventId = eventId(nonce, action);
        BusinessEvent event = new BusinessEvent();
        event.setEventId(eventId);
        event.setSystemKey(systemKey);
        event.setProducer(producer);
        event.setSessionId(text(payload, "sessionId", 64));
        event.setTurnId(text(payload, "turnId", 128));
        event.setCardId(text(payload, "cardId", 128));
        event.setFlowId(text(payload, "flowId", 128));
        event.setEventType(ACTION_TO_EVENT.get(action));
        if (search) {
            event.setSearchId(text(payload, "searchId", 128));
            event.setExposureId(text(payload, "exposureId", 128));
            event.setCardType(text(payload, "cardType", 32));
            event.setPosition(position(payload.get("position")));
            if ("clicked".equals(action)) {
                event.setActionType("primary_action");
            }
        }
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
        if (search && "clicked".equals(action)) {
            BusinessEvent exposure = repository.findByEventId(eventId(nonce, "shown")).orElse(null);
            if (exposure == null || !ACTION_TO_EVENT.get("shown").equals(exposure.getEventType())
                    || !sameCard(exposure, event)) {
                throw new ConflictException();
            }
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
        if (token == null || token.length() > MAX_TOKEN_LENGTH) {
            throw new BadRequestException();
        }
        boolean search = token.startsWith(SEARCH_PREFIX);
        if (!search && !token.startsWith(PREFIX)) {
            throw new BadRequestException();
        }
        String prefix = search ? SEARCH_PREFIX : PREFIX;
        String[] parts = token.substring(prefix.length()).split("\\.", -1);
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            throw new BadRequestException();
        }
        if (action == null || !ACTIONS.contains(action)) {
            throw new BadRequestException();
        }
        byte[] payloadBytes;
        byte[] signature;
        try {
            payloadBytes = java.util.Base64.getUrlDecoder().decode(parts[0]);
            signature = java.util.Base64.getUrlDecoder().decode(parts[1]);
        } catch (IllegalArgumentException malformed) {
            throw new BadRequestException();
        }
        Map<String, Object> payload = parseStrict(payloadBytes);
        if (!(search ? SEARCH_FIELDS : FIELDS).equals(payload.keySet())) {
            throw new BadRequestException();
        }
        if (!(search ? "2" : "1").equals(payload.get("schema"))) {
            throw new BadRequestException();
        }
        byte[] key = keys.get(String.valueOf(payload.get("keyId")));
        if (key == null) {
            throw new UnauthorizedException();
        }
        if (!MessageDigest.isEqual(mac(parts[0], key), signature)) {
            throw new UnauthorizedException();
        }
        List<?> actions = payload.get("actions") instanceof List<?> list ? list : null;
        if (actions == null || actions.isEmpty() || actions.size() > 4 || !actions.contains(action)) {
            throw new BadRequestException();
        }
        long issuedAt = whole(payload.get("issuedAt"));
        long expiresAt = whole(payload.get("expiresAt"));
        long now = System.currentTimeMillis();
        if (issuedAt > now + CLOCK_SKEW_MS || expiresAt < issuedAt || expiresAt < now - CLOCK_SKEW_MS
                || (search && (issuedAt <= 0 || expiresAt - issuedAt > SEARCH_LIFETIME_MS))) {
            throw new ExpiredException();
        }
        return payload;
    }

    /**
     * Reject a correctly signed binding whose system is not active or whose producer
     * belongs to another system. Status is matched exactly as the OTLP ingest gate does
     * ({@code "ACTIVE"}), so a withdrawn system stops accepting bound interactions.
     */
    private void requireRegistered(String systemKey, String producer) {
        boolean active = directory.systems().stream()
                .anyMatch(system -> systemKey.equals(system.systemKey())
                        && "ACTIVE".equals(system.status()));
        if (!active) {
            throw new UnregisteredException();
        }
        String owner = directory.systemKeyForProducer(producer).orElse(null);
        if (!systemKey.equals(owner)) {
            throw new UnregisteredException();
        }
    }

    private static boolean sameContent(BusinessEvent existing, BusinessEvent incoming) {
        return Objects.equals(existing.getEventType(), incoming.getEventType())
                && Objects.equals(existing.getActionType(), incoming.getActionType())
                && sameCard(existing, incoming);
    }

    private static boolean sameCard(BusinessEvent existing, BusinessEvent incoming) {
        return Objects.equals(existing.getCardId(), incoming.getCardId())
                && Objects.equals(existing.getSystemKey(), incoming.getSystemKey())
                && Objects.equals(existing.getProducer(), incoming.getProducer())
                && Objects.equals(existing.getSessionId(), incoming.getSessionId())
                && Objects.equals(existing.getTurnId(), incoming.getTurnId())
                && Objects.equals(existing.getFlowId(), incoming.getFlowId())
                && Objects.equals(existing.getSearchId(), incoming.getSearchId())
                && Objects.equals(existing.getExposureId(), incoming.getExposureId())
                && Objects.equals(existing.getCardType(), incoming.getCardType())
                && Objects.equals(existing.getPosition(), incoming.getPosition());
    }

    private static Set<String> searchFields() {
        Set<String> fields = new java.util.HashSet<>(FIELDS);
        fields.addAll(Set.of("searchId", "exposureId", "cardType", "position"));
        return Set.copyOf(fields);
    }

    private static int position(Object value) {
        long position = whole(value);
        if (position < 0 || position > Integer.MAX_VALUE) {
            throw new BadRequestException();
        }
        return (int) position;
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

    /** Signed correctly, but the claimed system/producer pair is not an active registration. */
    public static class UnregisteredException extends RuntimeException { }
}
