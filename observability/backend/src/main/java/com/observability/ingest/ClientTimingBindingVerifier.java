package com.observability.ingest;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Verifies dedicated client timing bindings for one preconfigured bank issuer per key. */
public final class ClientTimingBindingVerifier {
    static final String VERSION = "OBS_CLIENT_TIMING_V1";
    private static final int MAX_BINDING_LENGTH = 2048;
    private static final long MAX_LIFETIME_MS = 120_000;
    private static final long MAX_FUTURE_MS = 5_000;
    private static final Set<String> PAYLOAD_FIELDS = Set.of(
            "systemKey", "producer", "sessionId", "turnId", "traceId", "issuedAt", "expiresAt");

    private final Map<String, byte[]> keys;
    private final Map<String, Issuer> issuers;
    private final SystemDirectory directory;
    private final Clock clock;
    private final ObjectMapper mapper = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    public ClientTimingBindingVerifier(Map<String, byte[]> keys, Map<String, Issuer> issuers,
            SystemDirectory directory, Clock clock) {
        if (keys.isEmpty() || !keys.keySet().equals(issuers.keySet())) {
            throw new IllegalArgumentException("each timing key requires an issuer");
        }
        Map<String, byte[]> copied = new LinkedHashMap<>();
        keys.forEach((id, key) -> {
            if (!id.matches("[A-Za-z0-9_-]{1,32}") || key == null || key.length < 32) {
                throw new IllegalArgumentException("invalid timing key");
            }
            copied.put(id, key.clone());
        });
        this.keys = Map.copyOf(copied);
        this.issuers = Map.copyOf(issuers);
        this.directory = directory;
        this.clock = clock;
    }

    public ClientTimingEventWriter.VerifiedTurn verify(String binding) {
        if (binding == null || binding.length() > MAX_BINDING_LENGTH) throw new InvalidBinding();
        String[] fields = binding.split("\\.", -1);
        if (fields.length != 4 || !VERSION.equals(fields[0]) || !base64Segment(fields[2]) ||
                !base64Segment(fields[3])) throw new InvalidBinding();
        byte[] key = keys.get(fields[1]);
        if (key == null) throw new InvalidBinding();

        JsonNode payload;
        try {
            byte[] signature = Base64.getUrlDecoder().decode(fields[3]);
            String signed = String.join(".", fields[0], fields[1], fields[2]);
            if (!MessageDigest.isEqual(sign(key, signed), signature)) throw new InvalidBinding();
            payload = mapper.readTree(Base64.getUrlDecoder().decode(fields[2]));
        } catch (IOException | IllegalArgumentException malformed) {
            throw new InvalidBinding();
        }
        if (payload == null || !payload.isObject() || payload.size() != PAYLOAD_FIELDS.size()
                || PAYLOAD_FIELDS.stream().anyMatch(field -> !payload.has(field))) throw new InvalidBinding();

        long issuedAt = integer(payload, "issuedAt");
        long expiresAt = integer(payload, "expiresAt");
        long now = clock.millis();
        if (issuedAt < now - MAX_LIFETIME_MS || issuedAt > now + MAX_FUTURE_MS
                || expiresAt <= now || expiresAt <= issuedAt || expiresAt - issuedAt > MAX_LIFETIME_MS) {
            throw new InvalidBinding();
        }

        String systemKey = text(payload, "systemKey");
        String producer = text(payload, "producer");
        Issuer issuer = issuers.get(fields[1]);
        if (!issuer.systemKey().equals(systemKey) || !issuer.producer().equals(producer)
                || !directory.systemKeyForProducer(producer).filter(systemKey::equals).isPresent()
                || directory.systems().stream().noneMatch(system ->
                        systemKey.equals(system.systemKey()) && "ACTIVE".equals(system.status()))) {
            throw new InvalidBinding();
        }

        try {
            return new ClientTimingEventWriter.VerifiedTurn(systemKey, producer, text(payload, "sessionId"),
                    text(payload, "turnId"), payload.get("traceId").isNull() ? null : text(payload, "traceId"));
        } catch (IllegalArgumentException malformedIdentity) {
            throw new InvalidBinding();
        }
    }

    private static boolean base64Segment(String value) {
        return value.matches("[A-Za-z0-9_-]+");
    }

    private static String text(JsonNode source, String key) {
        JsonNode value = source.get(key);
        if (!value.isTextual()) throw new InvalidBinding();
        return value.textValue();
    }

    private static long integer(JsonNode source, String key) {
        JsonNode value = source.get(key);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw new InvalidBinding();
        return value.longValue();
    }

    private static byte[] sign(byte[] key, String signed) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(signed.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is unavailable", e);
        }
    }

    public record Issuer(String systemKey, String producer) {
        public Issuer {
            if (systemKey == null || systemKey.isBlank() || producer == null || producer.isBlank()) {
                throw new IllegalArgumentException("timing key requires system and producer");
            }
        }
    }

    public static final class InvalidBinding extends RuntimeException {}
}
