package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientTimingBindingVerifierTest {
    private static final String SYSTEM = "mbank-demo";
    private static final String PRODUCER = "mobile-ai-bank-agent";
    private static final String JIUWEN_SYSTEM = "mobile-bank-jiuwen-java";
    private static final String JIUWEN_PRODUCER = "mobile-bank-jiuwen-java-workflow";
    private static final Instant NOW = Instant.parse("2026-11-26T04:23:03Z");
    private static final byte[] KEY = new byte[32];
    private final ClientTimingBindingVerifier verifier = new ClientTimingBindingVerifier(
            Map.of("spring", KEY), Map.of("spring", new ClientTimingBindingVerifier.Issuer(SYSTEM, PRODUCER)),
            new SystemDirectory() {
                @Override
                public List<RegisteredSystem> systems() {
                    return List.of(new RegisteredSystem(SYSTEM, "", Set.of(), null, "ACTIVE"),
                            new RegisteredSystem(JIUWEN_SYSTEM, "", Set.of(), null, "ACTIVE"));
                }

                @Override
                public Optional<String> systemKeyForProducer(String producer) {
                    return Optional.ofNullable(Map.of(PRODUCER, SYSTEM, JIUWEN_PRODUCER, JIUWEN_SYSTEM).get(producer));
                }
            }, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void authenticatesTheExactIssuerAndTurn() throws Exception {
        var binding = signed(payload(SYSTEM, PRODUCER, NOW.plusSeconds(20)));
        assertThat(verifier.verify(binding)).isEqualTo(
                new ClientTimingEventWriter.VerifiedTurn(SYSTEM, PRODUCER, "session", "turn", null));
    }

    @Test
    void rejectsAnAuthenticSignatureForAnotherSystemOrExpiredTurn() throws Exception {
        var wrongIssuer = signed(payload(JIUWEN_SYSTEM, JIUWEN_PRODUCER, NOW.plusSeconds(20)));
        var expired = signed(payload(SYSTEM, PRODUCER, NOW));
        assertThatThrownBy(() -> verifier.verify(wrongIssuer))
                .isInstanceOf(ClientTimingBindingVerifier.InvalidBinding.class);
        assertThatThrownBy(() -> verifier.verify(expired))
                .isInstanceOf(ClientTimingBindingVerifier.InvalidBinding.class);
    }

    @Test
    void rejectsModifiedPayloadBeforeUsingItsIdentity() throws Exception {
        String binding = signed(payload(SYSTEM, PRODUCER, NOW.plusSeconds(20)));
        String[] parts = binding.split("\\.");
        parts[2] = Base64.getUrlEncoder().withoutPadding().encodeToString("{}".getBytes(StandardCharsets.US_ASCII));
        assertThatThrownBy(() -> verifier.verify(String.join(".", parts)))
                .isInstanceOf(ClientTimingBindingVerifier.InvalidBinding.class);
    }

    private static Map<String, Object> payload(String system, String producer, Instant expiry) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("systemKey", system);
        payload.put("producer", producer);
        payload.put("sessionId", "session");
        payload.put("turnId", "turn");
        payload.put("traceId", null);
        payload.put("issuedAt", NOW.minusSeconds(5).toEpochMilli());
        payload.put("expiresAt", expiry.toEpochMilli());
        return payload;
    }

    private static String signed(Map<String, Object> payload) throws Exception {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String unsigned = "OBS_CLIENT_TIMING_V1.spring." + encoder.encodeToString(new ObjectMapper().writeValueAsBytes(payload));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
        return unsigned + "." + encoder.encodeToString(mac.doFinal(unsigned.getBytes(StandardCharsets.US_ASCII)));
    }
}
