package com.observability.lifecycle.persistence;

import com.observability.lifecycle.spi.PublishResult;
import com.observability.lifecycle.spi.ReliableFactPublisher;
import com.observability.lifecycle.spi.ReliableFactTransport;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/**
 * JDBC-backed at-least-once delivery. The encoder must produce an approved, masked or encrypted
 * projection; this class deliberately does not infer whether arbitrary fact fields are safe.
 */
public final class JdbcReliableFactPublisher<T> implements ReliableFactPublisher<T> {
    private final JdbcTemplate jdbc;
    private final ReliableFactTransport transport;
    private final Function<T, String> encoder;
    private final Clock clock;
    private final Duration leaseDuration;
    private final Duration retryBase;
    private final Duration retryMax;

    public JdbcReliableFactPublisher(DataSource dataSource, ReliableFactTransport transport,
                                     Function<T, String> encoder, Clock clock,
                                     Duration leaseDuration, Duration retryBase, Duration retryMax) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "dataSource"));
        this.transport = Objects.requireNonNull(transport, "transport");
        this.encoder = Objects.requireNonNull(encoder, "encoder");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.leaseDuration = positive(leaseDuration, "leaseDuration");
        this.retryBase = positive(retryBase, "retryBase");
        this.retryMax = positive(retryMax, "retryMax");
        if (retryMax.compareTo(retryBase) < 0) {
            throw new IllegalArgumentException("retryMax must be greater than or equal to retryBase");
        }
    }

    @Override
    public PublishResult publish(String systemKey, String idempotencyKey, T fact) {
        String system = validateSystemKey(systemKey);
        String key = validateKey(idempotencyKey);
        String payload = Objects.requireNonNull(encoder.apply(Objects.requireNonNull(fact, "fact")), "encoded payload");
        Instant now = clock.instant();
        insertIfAbsent(system, key, payload, now);

        OutboxRow row = find(key);
        if (!row.payloadSha256().equals(sha256(payload))) {
            return PublishResult.PERMANENT_REJECTION;
        }
        if ("DELIVERED".equals(row.status())) {
            return PublishResult.DUPLICATE;
        }
        if ("PERMANENT_REJECTED".equals(row.status())) {
            return PublishResult.PERMANENT_REJECTION;
        }
        if (!isDue(row, now)) {
            return PublishResult.RETRYABLE_REJECTION;
        }
        return dispatchIfClaimed(key, now).result();
    }

    /** Dispatches due and lease-expired records. Call from an application-owned scheduler. */
    public int retryDue(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        Instant now = clock.instant();
        List<String> keys = jdbc.query("""
                SELECT idempotency_key FROM reliable_fact_outbox
                WHERE (status = 'PENDING' AND next_attempt_at <= ?)
                   OR (status = 'IN_FLIGHT' AND lease_until <= ?)
                ORDER BY idempotency_key LIMIT ?
                """, (rs, rowNum) -> rs.getString(1), Timestamp.from(now), Timestamp.from(now), limit);
        int attempted = 0;
        for (String key : keys) {
            if (dispatchIfClaimed(key, now).attempted()) {
                attempted++;
            }
        }
        return attempted;
    }

    private Dispatch dispatchIfClaimed(String key, Instant now) {
        String claimToken = UUID.randomUUID().toString();
        Instant leaseUntil = now.plus(leaseDuration);
        int claimed = jdbc.update("""
                UPDATE reliable_fact_outbox
                   SET status = 'IN_FLIGHT', attempt_count = attempt_count + 1,
                       lease_until = ?, claim_token = ?, updated_at = ?
                 WHERE idempotency_key = ?
                   AND ((status = 'PENDING' AND next_attempt_at <= ?)
                     OR (status = 'IN_FLIGHT' AND lease_until <= ?))
                """, Timestamp.from(leaseUntil), claimToken, Timestamp.from(now), key,
                Timestamp.from(now), Timestamp.from(now));
        if (claimed == 0) {
            return new Dispatch(false, currentResult(key));
        }

        OutboxRow row = find(key);
        PublishResult delivery;
        try {
            delivery = transport.send(key, row.safePayloadJson());
            if (delivery == null) {
                delivery = PublishResult.PERMANENT_REJECTION;
            }
        } catch (RuntimeException transportFailure) {
            // The transport has no safe error contract; retain the fact and retry without persisting exception text.
            delivery = PublishResult.RETRYABLE_REJECTION;
        }
        finish(key, claimToken, delivery, row.attemptCount(), now);
        return new Dispatch(true, delivery);
    }

    private void finish(String key, String claimToken, PublishResult result, int attempt, Instant now) {
        String status = switch (result) {
            case ACCEPTED, DUPLICATE -> "DELIVERED";
            case RETRYABLE_REJECTION -> "PENDING";
            case PERMANENT_REJECTION -> "PERMANENT_REJECTED";
        };
        Instant nextAttempt = result == PublishResult.RETRYABLE_REJECTION
                ? now.plus(backoff(attempt)) : now;
        jdbc.update("""
                UPDATE reliable_fact_outbox
                   SET status = ?, next_attempt_at = ?, lease_until = NULL, claim_token = NULL,
                       last_result = ?, updated_at = ?
                 WHERE idempotency_key = ? AND claim_token = ?
                """, status, Timestamp.from(nextAttempt), result.name(), Timestamp.from(now), key, claimToken);
    }

    private void insertIfAbsent(String systemKey, String key, String payload, Instant now) {
        try {
            // the trusted system key is written explicitly (design R09): a DB column default must
            // never stand in for attribution, and retries must not re-guess from registration config
            jdbc.update("""
                    INSERT INTO reliable_fact_outbox
                      (idempotency_key, system_key, payload_sha256, safe_payload_json, status, attempt_count,
                       next_attempt_at, lease_until, claim_token, last_result, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'PENDING', 0, ?, NULL, NULL, 'ENQUEUED', ?, ?)
                    """, key, systemKey, sha256(payload), payload, Timestamp.from(now),
                    Timestamp.from(now), Timestamp.from(now));
        } catch (DuplicateKeyException alreadyEnqueued) {
            // Existing key is compared with the incoming payload below; it is never overwritten.
        }
    }

    private OutboxRow find(String key) {
        return jdbc.queryForObject("""
                SELECT payload_sha256, safe_payload_json, status, attempt_count, next_attempt_at, lease_until
                  FROM reliable_fact_outbox WHERE idempotency_key = ?
                """, (rs, rowNum) -> new OutboxRow(rs.getString("payload_sha256"),
                rs.getString("safe_payload_json"), rs.getString("status"), rs.getInt("attempt_count"),
                rs.getTimestamp("next_attempt_at").toInstant(),
                rs.getTimestamp("lease_until") == null ? null : rs.getTimestamp("lease_until").toInstant()), key);
    }

    private PublishResult currentResult(String key) {
        OutboxRow current = find(key);
        return switch (current.status()) {
            case "DELIVERED" -> PublishResult.DUPLICATE;
            case "PERMANENT_REJECTED" -> PublishResult.PERMANENT_REJECTION;
            default -> PublishResult.RETRYABLE_REJECTION;
        };
    }

    private boolean isDue(OutboxRow row, Instant now) {
        if ("PENDING".equals(row.status())) {
            return !row.nextAttemptAt().isAfter(now);
        }
        return "IN_FLIGHT".equals(row.status()) && row.leaseUntil() != null && !row.leaseUntil().isAfter(now);
    }

    private Duration backoff(int attempt) {
        long multiplier = attempt >= 63 ? Long.MAX_VALUE : 1L << Math.max(0, attempt - 1);
        try {
            Duration scaled = retryBase.multipliedBy(multiplier);
            return scaled.compareTo(retryMax) > 0 ? retryMax : scaled;
        } catch (ArithmeticException overflow) {
            return retryMax;
        }
    }

    private static Duration positive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 128) {
            throw new IllegalArgumentException("idempotencyKey must contain 1 to 128 characters");
        }
        return key;
    }

    /** Blank is rejected, never silently defaulted to the demo system (design R09). */
    private static String validateSystemKey(String systemKey) {
        if (systemKey == null || systemKey.isBlank()) {
            throw new IllegalArgumentException(
                    "systemKey must be provided by the trusted caller and must not be blank");
        }
        return systemKey.trim();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private record OutboxRow(String payloadSha256, String safePayloadJson, String status, int attemptCount,
                             Instant nextAttemptAt, Instant leaseUntil) { }

    private record Dispatch(boolean attempted, PublishResult result) { }
}
