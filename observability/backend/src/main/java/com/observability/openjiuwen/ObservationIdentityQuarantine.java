package com.observability.openjiuwen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.metrics.catalog.GovernedKeyGroups;
import com.observability.metrics.catalog.SemanticMappingRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;
import java.util.TreeMap;

/** Durable, governed, non-public evidence. Storage failure propagates before any ACK. */
@Component
public class ObservationIdentityQuarantine {
    private static final Set<String> SECRETS = Set.of("password", "passwd", "authorization", "proxy_authorization",
            "cookie", "set_cookie", "api_key", "apikey", "access_token", "refresh_token", "secret", "token");
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final IngestMaskingPolicy masking;
    private final GovernedKeyGroups governedKeys;
    private final int maxPayloadBytes;

    public ObservationIdentityQuarantine(JdbcTemplate jdbc, ObjectMapper mapper, IngestMaskingPolicy masking,
            SemanticMappingRepository profiles,
            @Value("${observability.identity-quarantine.max-payload-bytes:1048576}") int maxPayloadBytes) {
        if (maxPayloadBytes < 1) throw new IllegalArgumentException("positive quarantine payload limit required");
        this.jdbc = jdbc; this.mapper = mapper; this.masking = masking; this.maxPayloadBytes = maxPayloadBytes;
        this.governedKeys = profiles.require("openjiuwen-v1").governedKeyGroups();
    }

    public void persist(String systemKey, String producer, String signal, String schema, String flavor,
                        String language, String reason, JsonNode raw) {
        String original = canonical(raw).toString();
        if (original.getBytes(StandardCharsets.UTF_8).length > maxPayloadBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "IDENTITY_EVIDENCE_TOO_LARGE");
        }
        String digest = sha256(original);
        String key = sha256(systemKey + "\n" + producer + "\n" + signal + "\n" + digest);
        String governed = govern(raw).toString();
        if (governed.getBytes(StandardCharsets.UTF_8).length > maxPayloadBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "IDENTITY_EVIDENCE_TOO_LARGE");
        }
        try {
            jdbc.update("INSERT INTO observation_identity_quarantine "
                            + "(identity_key,system_key,producer,signal,source_schema,producer_flavor,service_language,"
                            + "reason_code,payload_digest,payload_json,masking_policy_version,received_at) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                    key, systemKey, producer, signal, safeDeclaration(schema, OpenJiuwenCompatibilityRegistry.SCHEMAS),
                    safeDeclaration(flavor, OpenJiuwenCompatibilityRegistry.FLAVORS),
                    safeDeclaration(language, OpenJiuwenCompatibilityRegistry.LANGUAGES),
                    reason, digest, governed, "tier4-identity-v1", Instant.now());
        } catch (DuplicateKeyException duplicate) {
            // Only an actual identical row is an idempotent success, not an arbitrary constraint failure.
            Long matches = jdbc.queryForObject("SELECT COUNT(*) FROM observation_identity_quarantine "
                            + "WHERE identity_key=? AND system_key=? AND payload_digest=? AND reason_code=?",
                    Long.class, key, systemKey, digest, reason);
            if (matches == null || matches != 1) throw duplicate;
        }
    }

    private JsonNode govern(JsonNode node) {
        if (node.isTextual()) return TextNode.valueOf(masking.maskText(node.textValue()));
        if (node.isArray()) {
            ArrayNode out = mapper.createArrayNode();
            node.forEach(child -> out.add(govern(child))); return out;
        }
        if (node.isObject()) {
            ObjectNode out = mapper.createObjectNode();
            boolean secretAttribute = node.path("key").isTextual() && isSecret(node.path("key").textValue());
            boolean droppedAttribute = node.path("key").isTextual() && policyDrop(node.path("key").textValue());
            node.fields().forEachRemaining(entry -> out.set(entry.getKey(),
                    isSecret(entry.getKey()) || (secretAttribute && "value".equals(entry.getKey()))
                            ? TextNode.valueOf("[REDACTED_SECRET]")
                            : policyDrop(entry.getKey()) || (droppedAttribute && "value".equals(entry.getKey()))
                            ? TextNode.valueOf("[REDACTED_POLICY]") : govern(entry.getValue())));
            return out;
        }
        return node.deepCopy();
    }

    private boolean isSecret(String key) {
        String normalized = key.toLowerCase(java.util.Locale.ROOT).replace('-', '_');
        return SECRETS.stream().anyMatch(secret -> normalized.equals(secret)
                || normalized.endsWith("." + secret) || normalized.endsWith("_" + secret));
    }

    private boolean policyDrop(String key) {
        var action = governedKeys.classify(key);
        return action == GovernedKeyGroups.Action.DROP || action == GovernedKeyGroups.Action.UNCLASSIFIED;
    }

    private JsonNode canonical(JsonNode node) {
        if (node.isObject()) {
            var sorted = new TreeMap<String, JsonNode>();
            node.fields().forEachRemaining(entry -> sorted.put(entry.getKey(), canonical(entry.getValue())));
            ObjectNode out = mapper.createObjectNode(); sorted.forEach(out::set); return out;
        }
        if (node.isArray()) {
            ArrayNode out = mapper.createArrayNode(); node.forEach(child -> out.add(canonical(child))); return out;
        }
        return node;
    }

    private static String safeDeclaration(String text, Set<String> allowed) {
        return text == null ? null : allowed.contains(text) ? text : "UNSUPPORTED";
    }
    private static String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
