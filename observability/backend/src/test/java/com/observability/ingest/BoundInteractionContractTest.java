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

    @BeforeEach
    void setUp() {
        service = new BoundInteractionService(repository, Map.of("owned-key", KEY));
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
    void sameEventIdWithDifferentContentConflicts() {
        // Same nonce + action but a different card: stable id collides, content differs.
        String first = binding("nonce-g", "card-5", List.of("shown"),
                now() - 1000, now() + 300_000);
        String second = binding("nonce-g", "card-OTHER", List.of("shown"),
                now() - 1000, now() + 300_000);
        service.accept(first, "shown");
        assertThatThrownBy(() -> service.accept(second, "shown"))
                .isInstanceOf(BoundInteractionService.ConflictException.class);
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
