package com.observability.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * Server-bound HMAC-SHA256 query context token ({@code obs_qctx}) binding
 * {@code (userId, operation, appliedSystems, accessRevision, expiresAt)} so list-to-detail
 * drill-through links carry verified context and fail closed on user, revision, or system mismatch (Topic 87 §4.2).
 */
@Service
public class QueryContextTokenService {

    public static final String QUERY_PARAM = "obs_qctx";
    public static final Duration DEFAULT_TTL = Duration.ofMinutes(15);

    private final byte[] secretKey;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public QueryContextTokenService(
            ObjectMapper objectMapper,
            @Value("${observability.security.query-context-secret:}") String configuredSecret) {
        this(objectMapper, Clock.systemUTC(), resolveSecret(configuredSecret));
    }

    QueryContextTokenService(ObjectMapper objectMapper, Clock clock, byte[] secretKey) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.secretKey = secretKey.clone();
    }

    public record QueryContextPayload(
            Long userId,
            String operation,
            List<String> appliedSystems,
            long accessRevision,
            long expiresAtEpochSeconds) {

        public QueryContextPayload {
            appliedSystems = appliedSystems == null ? List.of() : List.copyOf(appliedSystems);
        }
    }

    public String issue(CurrentUserPrincipal principal, SystemQueryScope scope) {
        return issue(principal, scope, DEFAULT_TTL);
    }

    public String issue(CurrentUserPrincipal principal, SystemQueryScope scope, Duration ttl) {
        if (principal == null || principal.getUserId() == null || scope == null) {
            throw new IllegalArgumentException("principal and scope are required");
        }
        Duration effectiveTtl = (ttl == null || ttl.isNegative() || ttl.isZero()) ? DEFAULT_TTL : ttl;
        QueryContextPayload payload = new QueryContextPayload(
                principal.getUserId(),
                scope.operation() == null ? "" : scope.operation(),
                scope.readableSystemKeys(),
                scope.accessRevision(),
                clock.instant().plus(effectiveTtl).getEpochSecond());
        try {
            byte[] payloadBytes = objectMapper.writeValueAsBytes(payload);
            String encodedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadBytes);
            String signature = sign(encodedPayload);
            return encodedPayload + "." + signature;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign query context token", ex);
        }
    }

    /**
     * Verifies signature, expiry, user binding, current access revision, and optional target system membership.
     * Fails closed with {@link AccessDeniedException} on any mismatch.
     */
    public QueryContextPayload verify(String token,
                                      CurrentUserPrincipal principal,
                                      long currentAccessRevision,
                                      String targetSystemKey) {
        if (token == null || token.isBlank() || principal == null || principal.getUserId() == null) {
            throw new AccessDeniedException("INVALID_QUERY_CONTEXT_TOKEN");
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot >= token.length() - 1 || token.indexOf('.', dot + 1) >= 0) {
            throw new AccessDeniedException("INVALID_QUERY_CONTEXT_TOKEN");
        }
        String encodedPayload = token.substring(0, dot);
        String providedSig = token.substring(dot + 1);
        String expectedSig = sign(encodedPayload);
        if (!MessageDigest.isEqual(
                providedSig.getBytes(StandardCharsets.UTF_8),
                expectedSig.getBytes(StandardCharsets.UTF_8))) {
            throw new AccessDeniedException("INVALID_QUERY_CONTEXT_TOKEN");
        }
        QueryContextPayload payload;
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(encodedPayload);
            payload = objectMapper.readValue(decoded, QueryContextPayload.class);
        } catch (Exception ex) {
            throw new AccessDeniedException("INVALID_QUERY_CONTEXT_TOKEN", ex);
        }
        if (payload == null
                || !Objects.equals(payload.userId(), principal.getUserId())
                || payload.accessRevision() != currentAccessRevision
                || payload.expiresAtEpochSeconds() < clock.instant().getEpochSecond()) {
            throw new AccessDeniedException("QUERY_CONTEXT_MISMATCH");
        }
        if (targetSystemKey != null && !targetSystemKey.isBlank()
                && !payload.appliedSystems().contains(targetSystemKey.trim())) {
            throw new AccessDeniedException("QUERY_CONTEXT_SYSTEM_MISMATCH");
        }
        return payload;
    }

    private String sign(String encodedPayload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretKey, "HmacSHA256"));
            byte[] digest = mac.doFinal(encodedPayload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 unavailable", ex);
        }
    }

    private static byte[] resolveSecret(String configuredSecret) {
        if (configuredSecret != null && !configuredSecret.isBlank()) {
            return configuredSecret.getBytes(StandardCharsets.UTF_8);
        }
        byte[] ephemeral = new byte[32];
        new SecureRandom().nextBytes(ephemeral);
        return ephemeral;
    }
}
