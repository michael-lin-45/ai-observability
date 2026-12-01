package com.observability.ingest;

import com.observability.model.BusinessEvent;
import com.observability.repository.BusinessEventRepository;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "logging.level.org.hibernate.SQL=OFF"
})
class BoundInteractionContractTest {

    private static final byte[] KEY = "owned-interaction-key-0123456789ab".getBytes(StandardCharsets.UTF_8);

    @Autowired
    private BusinessEventRepository repository;

    private BoundInteractionService service;
    private SystemDirectory directory;

    private static Map<String, BoundInteractionService.IssuerScope> ownedIssuer() {
        return Map.of("owned-key", new BoundInteractionService.IssuerScope(
                "mobile-bank-jiuwen-java", "bank-vertical-root"));
    }

    @BeforeEach
    void setUp() {
        directory = registry("ACTIVE");
        service = new BoundInteractionService(repository, Map.of("owned-key", KEY), directory, ownedIssuer());
    }

    /** Bank system registered as ACTIVE (or with the given status) with one owned producer. */
    private static SystemDirectory registry(String status) {
        SystemDirectory registry = org.mockito.Mockito.mock(SystemDirectory.class);
        org.mockito.Mockito.when(registry.systems()).thenReturn(List.of(
                new RegisteredSystem("mobile-bank-jiuwen-java", "openjiuwen-v1",
                        java.util.Set.of("owned-model-agent"), null, status),
                new RegisteredSystem("other-registered-system", "openjiuwen-v1",
                        java.util.Set.of("other-agent"), null, "ACTIVE")));
        org.mockito.Mockito.when(registry.systemKeyForProducer("bank-vertical-root"))
                .thenReturn(java.util.Optional.of("mobile-bank-jiuwen-java"));
        org.mockito.Mockito.when(registry.systemKeyForProducer("unknown-producer"))
                .thenReturn(java.util.Optional.empty());
        org.mockito.Mockito.when(registry.systemKeyForProducer("other-producer"))
                .thenReturn(java.util.Optional.of("other-registered-system"));
        return registry;
    }

    @Test
    void ownedKeyCannotImpersonateAnotherRegisteredSystemAndProducer() {
        String foreign = bindingWithIdentity("other-registered-system", "other-producer",
                "nonce-foreign", "card-foreign", List.of("shown"), now() - 1000, now() + 300_000);
        assertThatThrownBy(() -> service.accept(foreign, "shown"))
                .isInstanceOf(BoundInteractionService.UnregisteredException.class);
        assertThat(repository.count()).isZero();
    }

    @Test
    void verifiedBindingCountsEachActionOnceWithCompositeAttribution() {
        String binding = binding("nonce-a", "card-1", List.of("shown", "clicked"),
                now() - 1000, now() + 300_000);

        BoundInteractionService.Receipt shown = service.accept(binding, "shown");
        BoundInteractionService.Receipt clicked = service.accept(binding, "clicked");

        assertThat(shown.replay()).isFalse();
        assertThat(clicked.replay()).isFalse();
        assertThat(shown.eventId()).isEqualTo(BoundInteractionService.eventId("nonce-a", "shown"));
        assertThat(clicked.eventId()).isNotEqualTo(shown.eventId());

        List<BusinessEvent> rows = repository.findAll();
        assertThat(rows).hasSize(2);
        for (BusinessEvent row : rows) {
            assertThat(row.getSystemKey()).isEqualTo("mobile-bank-jiuwen-java");
            assertThat(row.getProducer()).isEqualTo("bank-vertical-root");
            assertThat(row.getSessionId()).isEqualTo("sid-bound");
            assertThat(row.getTurnId()).isEqualTo("turn-bound");
            assertThat(row.getCardId()).isEqualTo("card-1");
            assertThat(row.getFlowId()).isEqualTo("flow-transfer");
            assertThat(row.getSource()).isEqualTo("bound");
        }
        assertThat(rows).extracting(BusinessEvent::getEventType)
                .containsExactlyInAnyOrder("mbank_result_card_impression", "mbank_result_card_click");
    }

    @Test
    void replayReturnsTheSameReceiptWithoutASecondRow() {
        String binding = binding("nonce-b", "card-2", List.of("shown"),
                now() - 1000, now() + 300_000);
        BoundInteractionService.Receipt first = service.accept(binding, "shown");
        BoundInteractionService.Receipt replay = service.accept(binding, "shown");
        assertThat(replay.eventId()).isEqualTo(first.eventId());
        assertThat(replay.replay()).isTrue();
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void searchClickRequiresTheSamePersistedExposureAndReplaysWithoutAddingRows() throws Exception {
        String first = searchBinding("search-exposure-1", 0, "mobile-bank-jiuwen-java",
                "bank-vertical-root", 300_000L);
        String changedExposure = searchBinding("search-exposure-2", 0, "mobile-bank-jiuwen-java",
                "bank-vertical-root", 300_000L);
        assertThatThrownBy(() -> service.accept(first, "clicked"))
                .isInstanceOf(BoundInteractionService.ConflictException.class);
        assertThat(repository.count()).isZero();

        assertThat(service.accept(first, "shown").replay()).isFalse();
        assertThatThrownBy(() -> service.accept(changedExposure, "clicked"))
                .isInstanceOf(BoundInteractionService.ConflictException.class);
        assertThatThrownBy(() -> service.accept(changedExposure, "shown"))
                .isInstanceOf(BoundInteractionService.ConflictException.class);
        var clicked = service.accept(first, "clicked");
        assertThat(clicked.replay()).isFalse();
        assertThat(service.accept(first, "clicked"))
                .isEqualTo(new BoundInteractionService.Receipt(clicked.eventId(), true));
        assertThat(repository.findAll()).hasSize(2)
                .allSatisfy(row -> {
                    assertThat(row.getSearchId()).isEqualTo("search-1");
                    assertThat(row.getExposureId()).isEqualTo("search-exposure-1");
                    assertThat(row.getCardId()).isEqualTo("product-1");
                    assertThat(row.getCardType()).isEqualTo("fund");
                    assertThat(row.getPosition()).isZero();
                });
        assertThat(repository.findByEventId(clicked.eventId())).get()
                .extracting(BusinessEvent::getActionType).isEqualTo("primary_action");
    }

    @Test
    void searchBindingEnforcesIssuerScopePositionAndLifetimeBeforeWriting() throws Exception {
        String foreign = searchBinding("exposure-1", 0,
                "other-registered-system", "other-producer", 300_000L);
        String missingPosition = searchBinding("exposure-1", -1,
                "mobile-bank-jiuwen-java", "bank-vertical-root", 300_000L);
        String tooLong = searchBinding("exposure-1", 0,
                "mobile-bank-jiuwen-java", "bank-vertical-root", 300_001L);

        assertThatThrownBy(() -> service.accept(foreign, "shown"))
                .isInstanceOf(BoundInteractionService.UnregisteredException.class);
        assertThatThrownBy(() -> service.accept(missingPosition, "shown"))
                .isInstanceOf(BoundInteractionService.BadRequestException.class);
        assertThatThrownBy(() -> service.accept(tooLong, "shown"))
                .isInstanceOf(BoundInteractionService.ExpiredException.class);
        assertThat(repository.count()).isZero();
    }

    @Test
    void tamperedMacIsUnauthorizedAndExpiredIsForbidden() {
        String valid = binding("nonce-c", "card-3", List.of("shown"),
                now() - 1000, now() + 300_000);
        String[] parts = valid.split("\\.");
        char tampered = parts[2].charAt(0) == 'A' ? 'B' : 'A';
        String broken = parts[0] + "." + parts[1] + "." + tampered + parts[2].substring(1);
        assertThatThrownBy(() -> service.accept(broken, "shown"))
                .isInstanceOf(BoundInteractionService.UnauthorizedException.class);

        String wrongKey = bindingWithKey("nonce-c", "card-3", List.of("shown"),
                now() - 1000, now() + 300_000, "attacker-key".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.accept(wrongKey, "shown"))
                .isInstanceOf(BoundInteractionService.UnauthorizedException.class);

        String expired = binding("nonce-d", "card-3", List.of("shown"),
                now() - 400_000, now() - 100_000);
        assertThatThrownBy(() -> service.accept(expired, "shown"))
                .isInstanceOf(BoundInteractionService.ExpiredException.class);
    }

    @Test
    void badShapesAndDisallowedActionsAreRejected() {
        String shownOnly = binding("nonce-e", "card-4", List.of("shown"),
                now() - 1000, now() + 300_000);
        assertThatThrownBy(() -> service.accept(shownOnly, "clicked"))
                .isInstanceOf(BoundInteractionService.BadRequestException.class);
        assertThatThrownBy(() -> service.accept("not-a-binding", "shown"))
                .isInstanceOf(BoundInteractionService.BadRequestException.class);
        assertThatThrownBy(() -> service.accept(shownOnly, "pwned"))
                .isInstanceOf(BoundInteractionService.BadRequestException.class);
        assertThatThrownBy(() -> service.accept(binding("nonce-f", "card-4", List.of("shown"),
                now() - 1000, now() + 300_000,
                ",\"extra\":\"field\""), "shown"))
                .isInstanceOf(BoundInteractionService.BadRequestException.class);
        assertThatThrownBy(() -> service.accept(bindingWithDuplicateKey("shown"), "shown"))
                .isInstanceOf(BoundInteractionService.BadRequestException.class);
    }

    @Test
    void sameEventIdWithDifferentContentConflicts() {        // Same nonce + action but a different card: stable id collides, content differs.
        String first = binding("nonce-g", "card-5", List.of("shown"),
                now() - 1000, now() + 300_000);
        String second = binding("nonce-g", "card-OTHER", List.of("shown"),
                now() - 1000, now() + 300_000);
        service.accept(first, "shown");
        assertThatThrownBy(() -> service.accept(second, "shown"))
                .isInstanceOf(BoundInteractionService.ConflictException.class);
    }

    /**
     * N9-UI06：签名正确不等于可以跨系统写。
     *
     * <p>旧的 `accept` 只验 MAC，于是任何持 key 的一方都能把事件写成别的 systemKey/producer；
     * 现在必须由 obs_system/obs_system_producer 登记解析，拒收时一行都不落。</p>
     */
    @Test
    void signedBindingForForeignProducerOrWrongSystemIsForbiddenAndAddsNothing() {
        String foreignProducer = bindingWithIdentity("mobile-bank-jiuwen-java", "unknown-producer",
                "nonce-h", "card-6", List.of("shown"), now() - 1000, now() + 300_000);
        assertThatThrownBy(() -> service.accept(foreignProducer, "shown"))
                .isInstanceOf(BoundInteractionService.UnregisteredException.class);

        String crossSystemProducer = bindingWithIdentity("mobile-bank-jiuwen-java", "other-producer",
                "nonce-i", "card-6", List.of("shown"), now() - 1000, now() + 300_000);
        assertThatThrownBy(() -> service.accept(crossSystemProducer, "shown"))
                .isInstanceOf(BoundInteractionService.UnregisteredException.class);

        String unregisteredSystem = bindingWithIdentity("made-up-system", "bank-vertical-root",
                "nonce-j", "card-6", List.of("shown"), now() - 1000, now() + 300_000);
        assertThatThrownBy(() -> service.accept(unregisteredSystem, "shown"))
                .isInstanceOf(BoundInteractionService.UnregisteredException.class);

        assertThat(repository.count()).isZero();
    }

    @Test
    void withdrawnSystemNoLongerAcceptsBoundInteractions() {
        BoundInteractionService withdrawn = new BoundInteractionService(
                repository, Map.of("owned-key", KEY), registry("DISABLED"), ownedIssuer());
        String binding = binding("nonce-k", "card-7", List.of("shown"),
                now() - 1000, now() + 300_000);
        assertThatThrownBy(() -> withdrawn.accept(binding, "shown"))
                .isInstanceOf(BoundInteractionService.UnregisteredException.class);
        assertThat(repository.count()).isZero();
    }

    @Test
    void productionCertificateIsStillAcceptedForItsOwnSystem() {
        String binding = bindingWithIdentity("mobile-bank-jiuwen-java", "bank-vertical-root",
                "nonce-l", "card-8", List.of("shown"), now() - 1000, now() + 300_000);
        BoundInteractionService.Receipt receipt = service.accept(binding, "shown");
        assertThat(receipt.replay()).isFalse();
        assertThat(repository.findAll()).singleElement()
                .satisfies(row -> assertThat(row.getSystemKey()).isEqualTo("mobile-bank-jiuwen-java"));
    }

    @Test
    void onlyBankPurchaseStagesCanConvertTheSamePersistedCardFlow() throws Exception {
        String card = productBinding();
        String started = purchaseStage("started", Map.of());
        assertThatThrownBy(() -> service.acceptPurchase(card))
                .isInstanceOf(BoundInteractionService.BadRequestException.class);
        assertThatThrownBy(() -> service.acceptPurchase(started.substring(0, started.lastIndexOf('.') + 1) + "AA"))
                .isInstanceOf(BoundInteractionService.UnauthorizedException.class);
        assertThatThrownBy(() -> service.acceptPurchase(started))
                .isInstanceOf(BoundInteractionService.ConflictException.class);
        service.accept(card, "shown");
        assertThatThrownBy(() -> service.acceptPurchase(started))
                .isInstanceOf(BoundInteractionService.ConflictException.class);
        service.accept(card, "clicked");
        for (Map<String, Object> mismatched : List.<Map<String, Object>>of(
                Map.of("sessionId", "sid-other"), Map.of("productCode", "fund-other"))) {
            assertThatThrownBy(() -> service.acceptPurchase(purchaseStage("started", mismatched)))
                    .isInstanceOf(BoundInteractionService.ConflictException.class);
        }
        assertThatThrownBy(() -> service.acceptPurchase(purchaseStage("started",
                Map.of("systemKey", "other-registered-system", "producer", "other-producer"))))
                .isInstanceOf(BoundInteractionService.UnregisteredException.class);
        var start = service.acceptPurchase(started);
        assertThat(start.flowId()).isEqualTo("flow-purchase");
        assertThat(service.acceptPurchase(started).replay()).isTrue();
        assertThatThrownBy(() -> service.acceptPurchase(purchaseStage("started", Map.of("turnId", "new-attempt"))))
                .isInstanceOf(BoundInteractionService.ConflictException.class);

        var completion = Map.<String, Object>of("flowId", start.flowId(), "orderId", "ORDER-1", "turnId", "submit");
        var foreignCompletion = new java.util.HashMap<>(completion);
        foreignCompletion.put("sessionId", "sid-other");
        assertThatThrownBy(() -> service.acceptPurchase(purchaseStage("accepted", foreignCompletion)))
                .isInstanceOf(BoundInteractionService.ConflictException.class);
        var accepted = purchaseStage("accepted", completion);
        var end = service.acceptPurchase(accepted);
        assertThat(service.acceptPurchase(accepted).replay()).isTrue();
        assertThat(repository.findAll()).hasSize(4).allSatisfy(event -> {
            assertThat(event.getFlowId()).isEqualTo(start.flowId());
            assertThat(event.getProductCode()).isEqualTo("fund-original");
            assertThat(event.getExposureId()).isEqualTo("exposure-1");
        });
        assertThat(repository.findByEventId(end.eventId()).orElseThrow().getResult()).isEqualTo("ACCEPTED");
    }

    @Test
    void delayedPurchaseUsesOriginalTimeAndDoesNotAttachToALaterClick() throws Exception {
        String card = productBinding();
        service.accept(card, "shown");
        var click = service.accept(card, "clicked");
        var originalClick = repository.findByEventId(click.eventId()).orElseThrow();
        long began = now() - 60_000;
        originalClick.setCreatedAt(java.time.Instant.ofEpochMilli(began - 1000));
        repository.saveAndFlush(originalClick);

        String later = productBindingWithNonce("later-card");
        service.accept(later, "shown");
        service.accept(later, "clicked");
        var start = service.acceptPurchase(purchaseStage("started", Map.of("occurredAt", began)));
        assertThat(start.flowId()).isEqualTo("flow-purchase");
        var started = repository.findByEventId(start.eventId()).orElseThrow();
        assertThat(started.getCreatedAt()).isEqualTo(java.time.Instant.ofEpochMilli(began));

        var fields = new java.util.HashMap<String, Object>(Map.of(
                "flowId", start.flowId(), "orderId", "ORDER-DELAYED", "turnId", "terminal",
                "occurredAt", began - 1));
        assertThatThrownBy(() -> service.acceptPurchase(purchaseStage("accepted", fields)))
                .isInstanceOf(BoundInteractionService.ConflictException.class);
        fields.put("occurredAt", began + 1000);
        var first = service.acceptPurchase(purchaseStage("accepted", fields));
        assertThat(service.acceptPurchase(purchaseStage("accepted", fields)).replay()).isTrue();
        assertThat(repository.findByEventId(first.eventId()).orElseThrow().getCreatedAt())
                .isEqualTo(java.time.Instant.ofEpochMilli(began + 1000));
    }

    private static String productBindingWithNonce(String nonce) throws Exception {
        String original = productBinding();
        String prefix = BoundInteractionService.SEARCH_PREFIX;
        String encoded = original.substring(prefix.length(), original.lastIndexOf('.'));
        String json = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)
                .replace("search-nonce", nonce)
                .replace("flow-purchase", "flow-" + nonce)
                .replace("exposure-1", "exposure-" + nonce);
        return signed(prefix, json, KEY);
    }

    @Test
    void purchaseCarriesTheDemoUserWhosePageVisitOwnedTheCard() throws Exception {
        demoPageVisit("visit-a", "user_042", "mobile-bank-jiuwen-java", "bank-vertical-root");
        String card = productBinding("user_042");
        var impression = service.accept(card, "shown");
        var click = service.accept(card, "clicked");
        var startToken = purchaseStage("started", Map.of());
        var started = service.acceptPurchase(startToken);

        assertThat(service.acceptPurchase(startToken).replay()).isTrue();
        assertThat(repository.findAll().stream()
                .filter(row -> List.of(impression.eventId(), click.eventId(), started.eventId()).contains(row.getEventId())))
                .hasSize(3).allSatisfy(row -> assertThat(row.getUserId()).isEqualTo("user_042"));
    }

    @Test
    void aRefreshedPageAndForeignVisitCannotOwnAnOlderPurchaseCard() throws Exception {
        demoPageVisit("foreign", "user_042", "other-registered-system", "other-producer");
        demoPageVisit("first", "user_042", "mobile-bank-jiuwen-java", "bank-vertical-root");
        String card = productBinding("user_042");
        service.accept(card, "shown");
        service.accept(card, "clicked");
        demoPageVisit("refresh", "user_817", "mobile-bank-jiuwen-java", "bank-vertical-root");

        var started = service.acceptPurchase(purchaseStage("started", Map.of()));
        assertThat(repository.findByEventId(started.eventId()).orElseThrow().getUserId()).isNull();
    }

    private void demoPageVisit(String eventId, String user, String system, String producer) {
        var event = new com.observability.model.BusinessEvent();
        event.setEventId(eventId);
        event.setEventType("mbank_page_view");
        event.setSource("demo-page-visit");
        event.setSystemKey(system);
        event.setProducer(producer);
        event.setSessionId("sid-bound");
        event.setUserId(user);
        event.setCreatedAt(java.time.Instant.ofEpochMilli(now()));
        repository.saveAndFlush(event);
    }

    private static String productBinding() throws Exception {
        return productBinding(null);
    }

    private static String productBinding(String demoUserId) throws Exception {
        String search = searchBinding("exposure-1", 0, "mobile-bank-jiuwen-java", "bank-vertical-root", 300_000);
        String encoded = search.substring(BoundInteractionService.SEARCH_PREFIX.length(), search.lastIndexOf('.'));
        String payload = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)
                .replace("\"cardType\":\"fund\"", "\"cardType\":\"WEALTH_PRODUCT\",\"productCode\":\"fund-original\"");
        if (demoUserId != null) payload = "{\"demoUserId\":\"" + demoUserId + "\"," + payload.substring(1);
        return signed(BoundInteractionService.SEARCH_PREFIX, payload, KEY);
    }

    private static String purchaseStage(String stage, Map<String, Object> extra) throws Exception {
        var fields = new java.util.LinkedHashMap<String, Object>(Map.of(
                "keyId", "owned-key", "systemKey", "mobile-bank-jiuwen-java", "producer", "bank-vertical-root",
                "sessionId", "sid-bound", "turnId", "buy-attempt", "productCode", "fund-original",
                "stage", stage, "issuedAt", now()));
        fields.putAll(extra);
        String prefix = BoundInteractionService.PURCHASE_PREFIX;
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(
                new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(fields));
        return prefix + encoded + "." + mac(prefix + encoded, KEY);
    }

    private static String bindingWithIdentity(String systemKey, String producer, String nonce,
            String cardId, List<String> actions, long issuedAt, long expiresAt) {
        return signed("{\"schema\":\"1\",\"keyId\":\"owned-key\",\"systemKey\":\"" + systemKey + "\""
                + ",\"producer\":\"" + producer + "\",\"sessionId\":\"sid-bound\""
                + ",\"turnId\":\"turn-bound\",\"cardId\":\"" + cardId + "\""
                + ",\"flowId\":\"flow-transfer\",\"actions\":[" + actions.stream()
                        .map(action -> "\"" + action + "\"").reduce((a, b) -> a + "," + b).orElse("")
                + "],\"nonce\":\"" + nonce + "\",\"issuedAt\":" + issuedAt
                + ",\"expiresAt\":" + expiresAt + "}", KEY);
    }

    private static String signed(String payload, byte[] key) {
        return signed(BoundInteractionService.PREFIX, payload, key);
    }

    private static String signed(String prefix, String payload, byte[] key) {
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return prefix + encoded + "." + mac(encoded, key);
    }

    private static String searchBinding(String exposure, int position, String system, String producer,
            long durationMs) throws Exception {
        long issuedAt = now();
        Map<String, Object> fields = Map.ofEntries(
                Map.entry("schema", "2"), Map.entry("keyId", "owned-key"),
                Map.entry("systemKey", system), Map.entry("producer", producer),
                Map.entry("sessionId", "sid-bound"), Map.entry("turnId", "turn-bound"),
                Map.entry("cardId", "product-1"), Map.entry("flowId", "flow-purchase"),
                Map.entry("actions", List.of("shown", "clicked")), Map.entry("nonce", "search-nonce"),
                Map.entry("issuedAt", issuedAt), Map.entry("expiresAt", issuedAt + durationMs),
                Map.entry("searchId", "search-1"), Map.entry("exposureId", exposure),
                Map.entry("cardType", "fund"), Map.entry("position", position));
        String payload = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(fields);
        return signed(BoundInteractionService.SEARCH_PREFIX, payload, KEY);
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    private static String binding(String nonce, String cardId, List<String> actions,
            long issuedAt, long expiresAt) {
        return binding(nonce, cardId, actions, issuedAt, expiresAt, "", KEY);
    }

    private static String binding(String nonce, String cardId, List<String> actions,
            long issuedAt, long expiresAt, String extraJson) {
        return binding(nonce, cardId, actions, issuedAt, expiresAt, extraJson, KEY);
    }

    private static String bindingWithKey(String nonce, String cardId, List<String> actions,
            long issuedAt, long expiresAt, byte[] key) {
        return binding(nonce, cardId, actions, issuedAt, expiresAt, "", key);
    }

    private static String binding(String nonce, String cardId, List<String> actions,
            long issuedAt, long expiresAt, String extraJson, byte[] key) {
        StringBuilder json = new StringBuilder("{");
        json.append("\"keyId\":\"owned-key\",\"systemKey\":\"mobile-bank-jiuwen-java\"");
        json.append(",\"producer\":\"bank-vertical-root\",\"sessionId\":\"sid-bound\"");
        json.append(",\"turnId\":\"turn-bound\",\"cardId\":\"").append(cardId).append("\"");
        json.append(",\"flowId\":\"flow-transfer\",\"actions\":[");
        for (int i = 0; i < actions.size(); i++) {
            if (i > 0) json.append(',');
            json.append('"').append(actions.get(i)).append('"');
        }
        json.append("],\"nonce\":\"").append(nonce).append("\"");
        json.append(",\"issuedAt\":").append(issuedAt);
        json.append(",\"expiresAt\":").append(expiresAt);
        json.append(extraJson).append("}");
        String payload = "{\"schema\":\"1\"," + json.substring(1);
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return BoundInteractionService.PREFIX + encoded + "." + mac(encoded, key);
    }

    private static String bindingWithDuplicateKey(String action) {
        String payload = "{\"schema\":\"1\",\"keyId\":\"owned-key\",\"systemKey\":\"s\",\"producer\":\"p\""
                + ",\"sessionId\":\"sid\",\"turnId\":\"t\",\"cardId\":\"c\",\"flowId\":\"f\""
                + ",\"actions\":[\"" + action + "\"],\"nonce\":\"n-dup\",\"issuedAt\":1,\"issuedAt\":2"
                + ",\"expiresAt\":" + (now() + 300_000) + "}";
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return BoundInteractionService.PREFIX + encoded + "." + mac(encoded, KEY);
    }

    private static String mac(String encodedPayload, byte[] key) {
        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(key, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(hmac.doFinal(encodedPayload.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }
}
