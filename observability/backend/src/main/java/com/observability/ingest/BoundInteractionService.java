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
import java.util.UUID;
import java.util.function.Function;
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

    static final String PURCHASE_PREFIX = "OBS_PURCHASE_FLOW_V1.";
    private static final String STARTED = "mbank_business_flow_started";
    private static final String COMPLETED = "mbank_business_flow_completed";
    private static final String PURCHASE = "fund_purchase";
    private static final long PURCHASE_WINDOW_SECONDS = 24 * 60 * 60;

    private static final Set<String> STAGE_FIELDS = Set.of("keyId", "systemKey", "producer", "sessionId",
            "turnId", "productCode", "stage", "issuedAt");
    private static final Set<String> COMPLETION_FIELDS = extension(STAGE_FIELDS, "flowId", "orderId");

    private static final Set<String> FIELDS = Set.of("schema", "keyId", "systemKey", "producer",
            "sessionId", "turnId", "cardId", "flowId", "actions", "nonce", "issuedAt", "expiresAt");
    private static final Set<String> SEARCH_FIELDS = searchFields();
    private static final Set<String> PRODUCT_FIELDS = extension(SEARCH_FIELDS, "productCode");
    private static final Set<String> DEMO_PRODUCT_FIELDS = extension(PRODUCT_FIELDS, "demoUserId");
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
        requireIssuer(payload, systemKey, producer);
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
            if (payload.containsKey("productCode")) {
                event.setProductCode(text(payload, "productCode", 128));
            }
            if (payload.containsKey("demoUserId")) {
                event.setUserId(currentDemoUser(systemKey, producer, event.getSessionId(),
                        text(payload, "demoUserId", 64), Instant.ofEpochMilli(whole(payload.get("issuedAt")))));
            }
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

    /** The bank signs actual purchase stages separately from browser card capabilities. */
    public PurchaseReceipt acceptPurchase(String token) {
        Map<String, Object> payload = verifiedPayload(token, PURCHASE_PREFIX);
        String stage = text(payload, "stage", 12);
        boolean start = "started".equals(stage);
        if ((!start && !"accepted".equals(stage))
                || !purchaseFieldsMatch(payload, start ? STAGE_FIELDS : COMPLETION_FIELDS)) {
            throw new BadRequestException();
        }
        long issuedAt = whole(payload.get("issuedAt"));
        Instant now = Instant.now();
        if (issuedAt < now.toEpochMilli() - CLOCK_SKEW_MS
                || issuedAt > now.toEpochMilli() + CLOCK_SKEW_MS) {
            throw new ExpiredException();
        }
        Instant occurred = payload.containsKey("occurredAt")
                ? Instant.ofEpochMilli(whole(payload.get("occurredAt"))) : now;
        if (occurred.isBefore(now.minusSeconds(PURCHASE_WINDOW_SECONDS))
                || occurred.isAfter(now.plusMillis(CLOCK_SKEW_MS))) {
            throw new ExpiredException();
        }
        String system = text(payload, "systemKey", 64);
        String producer = text(payload, "producer", 64);
        String session = text(payload, "sessionId", 64);
        String turn = text(payload, "turnId", 128);
        String product = text(payload, "productCode", 128);
        requireIssuer(payload, system, producer);

        BusinessEvent parent;
        if (start) {
            var clicks = repository.findTop2ByEventTypeAndSystemKeyAndProducerAndSessionIdAndProductCodeAndCreatedAtBetween(
                    ACTION_TO_EVENT.get("clicked"), system, producer, session, product,
                    occurred.minusMillis(SEARCH_LIFETIME_MS), occurred);
            if (clicks.size() != 1) {
                throw new ConflictException();
            }
            parent = clicks.get(0);
            if (!"bound".equals(parent.getSource()) || !"WEALTH_PRODUCT".equals(parent.getCardType())
                    || !"primary_action".equals(parent.getActionType())
                    || parent.getFlowId() == null || parent.getSearchId() == null || parent.getExposureId() == null) {
                throw new ConflictException();
            }
        } else {
            String flow = text(payload, "flowId", 128);
            parent = repository.findByEventId(eventId(flow, STARTED)).orElseThrow(ConflictException::new);
            if (!STARTED.equals(parent.getEventType()) || !PURCHASE.equals(parent.getBusinessType())
                    || !flow.equals(parent.getFlowId()) || !system.equals(parent.getSystemKey())
                    || !producer.equals(parent.getProducer()) || !session.equals(parent.getSessionId())
                    || !product.equals(parent.getProductCode())
                    || occurred.isBefore(parent.getCreatedAt())
                    || occurred.isAfter(parent.getCreatedAt().plusSeconds(PURCHASE_WINDOW_SECONDS))) {
                throw new ConflictException();
            }
        }
        String eventType = start ? STARTED : COMPLETED;
        String eventId = eventId(parent.getFlowId(), eventType);
        String orderKey = start ? null : eventId(system + "\0" + producer, text(payload, "orderId", 128));
        BusinessEvent event = new BusinessEvent();
        event.setEventId(eventId);
        event.setEventType(eventType);
        event.setSystemKey(system);
        event.setProducer(producer);
        event.setSessionId(session);
        event.setTurnId(turn);
        event.setUserId(start ? currentDemoUser(system, producer, session, parent.getUserId(), occurred)
                : parent.getUserId());
        event.setProductCode(product);
        event.setCardType(parent.getCardType());
        event.setCardId(parent.getCardId());
        event.setSearchId(parent.getSearchId());
        event.setExposureId(parent.getExposureId());
        event.setFlowId(parent.getFlowId());
        event.setChannel(parent.getChannel());
        event.setSource("bound");
        event.setBusinessType(PURCHASE);
        event.setActionType("primary_action");
        event.setPurchaseOrderKey(orderKey);
        event.setResult(start ? null : "ACCEPTED");
        event.setCreatedAt(occurred);
        var existing = repository.findByEventId(eventId).orElse(null);
        if (existing != null) {
            return purchaseReplay(existing, event);
        }
        try {
            repository.saveAndFlush(event);
        } catch (DataIntegrityViolationException conflict) {
            return purchaseReplay(repository.findByEventId(eventId).orElseThrow(ConflictException::new), event);
        }
        return new PurchaseReceipt(eventId, event.getFlowId(), false);
    }

    private static boolean purchaseFieldsMatch(Map<String, Object> payload, Set<String> fields) {
        return fields.equals(payload.keySet()) || extension(fields, "occurredAt").equals(payload.keySet());
    }

    private static PurchaseReceipt purchaseReplay(BusinessEvent stored, BusinessEvent event) {
        if (!sameContent(stored, event) || !Objects.equals(stored.getPurchaseOrderKey(), event.getPurchaseOrderKey())) {
            throw new ConflictException();
        }
        return new PurchaseReceipt(stored.getEventId(), stored.getFlowId(), true);
    }

    private void requireIssuer(Map<String, Object> payload, String system, String producer) {
        IssuerScope issuer = issuers.get(String.valueOf(payload.get("keyId")));
        if (issuer == null || !issuer.systemKey().equals(system) || !issuer.producer().equals(producer)) {
            throw new UnregisteredException();
        }
        requireRegistered(system, producer);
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
        if (action == null || !ACTIONS.contains(action)) {
            throw new BadRequestException();
        }
        String prefix = search ? SEARCH_PREFIX : PREFIX;
        Map<String, Object> payload = verifiedPayload(token, prefix);
        if (!(search ? SEARCH_FIELDS : FIELDS).equals(payload.keySet())
                && !(search && (PRODUCT_FIELDS.equals(payload.keySet()) || DEMO_PRODUCT_FIELDS.equals(payload.keySet())))) {
            throw new BadRequestException();
        }
        if (!(search ? "2" : "1").equals(payload.get("schema"))) {
            throw new BadRequestException();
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

    private Map<String, Object> verifiedPayload(String token, String prefix) {
        if (token == null || token.length() > MAX_TOKEN_LENGTH || !token.startsWith(prefix)) {
            throw new BadRequestException();
        }
        String[] parts = token.substring(prefix.length()).split("\\.", -1);
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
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
        byte[] key = keys.get(String.valueOf(payload.get("keyId")));
        if (key == null) {
            throw new UnauthorizedException();
        }
        if (!MessageDigest.isEqual(mac(PURCHASE_PREFIX.equals(prefix) ? prefix + parts[0] : parts[0], key), signature)) {
            throw new UnauthorizedException();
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

    /**
     * Rechecks the recorded same-tick parent for V2 recommendation cards issued by an authorized
     * producer. Their card, exposure and flow IDs carry the same nonce,
     * and V2 ingestion admitted the click only after the corresponding shown row existed.
     */
    public static boolean hasStoredSameTickSearchParent(
            BusinessEvent click, Function<String, BusinessEvent> findImpressionById) {
        String cardId = click.getCardId();
        if (!ACTION_TO_EVENT.get("clicked").equals(click.getEventType())
                || !"bound".equals(click.getSource()) || !"mobile".equals(click.getChannel())
                || click.getCreatedAt() == null || click.getSessionId() == null || click.getSessionId().isBlank()
                || click.getTurnId() == null || click.getTurnId().isBlank()
                || !"primary_action".equals(click.getActionType())
                || !"WEALTH_PRODUCT".equals(click.getCardType())
                || click.getSystemKey() == null || click.getSystemKey().isBlank()
                || click.getProducer() == null || click.getProducer().isBlank()
                || cardId == null || !cardId.startsWith("card-")) {
            return false;
        }

        String nonce = cardId.substring("card-".length());
        if (!isCanonicalUuid(nonce)
                || !("exposure-" + nonce).equals(click.getExposureId())
                || !("flow-" + nonce).equals(click.getFlowId())
                || !eventId(nonce, "clicked").equals(click.getEventId())) {
            return false;
        }

        String shownId = eventId(nonce, "shown");
        BusinessEvent shown = findImpressionById.apply(shownId);
        return shown != null && shownId.equals(shown.getEventId())
                && ACTION_TO_EVENT.get("shown").equals(shown.getEventType())
                && "bound".equals(shown.getSource()) && "mobile".equals(shown.getChannel())
                && click.getCreatedAt().equals(shown.getCreatedAt()) && sameCard(shown, click);
    }

    private static boolean isCanonicalUuid(String value) {
        if (value.length() != 36) {
            return false;
        }
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException invalid) {
            return false;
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
                && Objects.equals(existing.getUserId(), incoming.getUserId())
                && Objects.equals(existing.getTurnId(), incoming.getTurnId())
                && Objects.equals(existing.getFlowId(), incoming.getFlowId())
                && Objects.equals(existing.getSearchId(), incoming.getSearchId())
                && Objects.equals(existing.getExposureId(), incoming.getExposureId())
                && Objects.equals(existing.getCardType(), incoming.getCardType())
                && Objects.equals(existing.getProductCode(), incoming.getProductCode())
                && Objects.equals(existing.getPosition(), incoming.getPosition());
    }

    private String currentDemoUser(String system, String producer, String session, String claimedUser, Instant at) {
        if (claimedUser == null || !claimedUser.matches("[A-Za-z0-9_-]{1,64}")) return null;
        return repository
                .findFirstByEventTypeAndSourceAndSystemKeyAndProducerAndSessionIdAndCreatedAtLessThanEqualOrderByCreatedAtDescIdDesc(
                        "mbank_page_view", "demo-page-visit", system, producer, session, at)
                .map(BusinessEvent::getUserId)
                .filter(claimedUser::equals)
                .orElse(null);
    }

    private static Set<String> searchFields() {
        Set<String> fields = new java.util.HashSet<>(FIELDS);
        fields.addAll(Set.of("searchId", "exposureId", "cardType", "position"));
        return Set.copyOf(fields);
    }

    private static Set<String> extension(Set<String> fields, String... names) {
        Set<String> extended = new java.util.HashSet<>(fields);
        extended.addAll(List.of(names));
        return Set.copyOf(extended);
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

    public record PurchaseReceipt(String eventId, String flowId, boolean replay) { }

    public static class BadRequestException extends RuntimeException { }

    public static class UnauthorizedException extends RuntimeException { }

    public static class ExpiredException extends RuntimeException { }

    public static class ConflictException extends RuntimeException { }

    /** Signed correctly, but the claimed system/producer pair is not an active registration. */
    public static class UnregisteredException extends RuntimeException { }
}
