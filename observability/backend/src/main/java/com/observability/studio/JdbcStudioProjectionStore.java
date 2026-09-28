package com.observability.studio;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Transactional local persistence for Studio's read-only ingest projection.
 *
 * <p>This store writes only the already-masked canonical projection and source disposition. It
 * never writes to Studio's database. It is opt-in until a source connection/profile has been
 * approved and the Studio query ports are wired.</p>
 */
@Component
@ConditionalOnProperty(prefix = "observability.studio.reader", name = "enabled", havingValue = "true")
public final class JdbcStudioProjectionStore implements StudioProjectionStore {
    private static final RowMapper<Long> LONG_VALUE = (rs, rowNum) -> rs.getLong(1);
    private static final RowMapper<String> STRING_VALUE = (rs, rowNum) -> rs.getString(1);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public JdbcStudioProjectionStore(DataSource dataSource, PlatformTransactionManager transactionManager,
                                     ObjectMapper objectMapper) {
        this(dataSource, transactionManager, objectMapper, Clock.systemUTC());
    }

    JdbcStudioProjectionStore(DataSource dataSource, PlatformTransactionManager transactionManager,
                              ObjectMapper objectMapper, Clock clock) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "dataSource"));
        this.transaction = new TransactionTemplate(Objects.requireNonNull(
                transactionManager, "transactionManager"));
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").copy();
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public long cursor(String sourceInstance) {
        String source = requireSource(sourceInstance);
        List<Long> values = jdbc.query("""
                SELECT source_row_id FROM studio_ingest_cursor WHERE source_instance = ?
                """, LONG_VALUE, source);
        return values.isEmpty() ? 0L : values.get(0);
    }

    @Override
    public void projectAndAdvance(String sourceInstance, long sourceRowId,
                                  StudioTraceProjection projection) {
        String source = requireSource(sourceInstance);
        requireRowId(sourceRowId);
        Objects.requireNonNull(projection, "projection");
        if (!source.equals(projection.sourceInstance()) || sourceRowId != projection.sourceRowId()) {
            throw new IllegalArgumentException("STUDIO_PROJECTION_SOURCE_IDENTITY_MISMATCH");
        }
        String json = encode(projection);
        String hash = sha256(json);
        Instant now = clock.instant();
        transaction.executeWithoutResult(status -> {
            lockOrCreateCursor(source, now);
            String existingHash = projectionHash(source, sourceRowId);
            if (existingHash != null && !existingHash.equals(hash)) {
                throw new IllegalStateException("STUDIO_SOURCE_ROW_IDENTITY_CHANGED");
            }
            String disposition = disposition(source, sourceRowId);
            if ("FILTERED_BY_MODE".equals(disposition)) {
                throw new IllegalStateException("STUDIO_SOURCE_ROW_DISPOSITION_CHANGED");
            }
            if (existingHash == null) {
                jdbc.update("""
                        INSERT INTO studio_trace_projection
                          (source_instance, source_row_id, trace_id, projection_sha256, projection_json, projected_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """, source, sourceRowId, projection.traceId(), hash, json, Timestamp.from(now));
            }
            putDisposition(source, sourceRowId, "PROJECTED", now);
            resolveQuarantine(source, sourceRowId, projection.traceId(), now);
            advanceCursor(source, sourceRowId, now);
        });
    }

    @Override
    public void skipAndAdvance(String sourceInstance, long sourceRowId) {
        String source = requireSource(sourceInstance);
        requireRowId(sourceRowId);
        Instant now = clock.instant();
        transaction.executeWithoutResult(status -> {
            lockOrCreateCursor(source, now);
            if (projectionHash(source, sourceRowId) != null) {
                throw new IllegalStateException("STUDIO_SOURCE_ROW_DISPOSITION_CHANGED");
            }
            String disposition = disposition(source, sourceRowId);
            if (disposition != null && !"FILTERED_BY_MODE".equals(disposition)) {
                throw new IllegalStateException("STUDIO_SOURCE_ROW_DISPOSITION_CHANGED");
            }
            putDisposition(source, sourceRowId, "FILTERED_BY_MODE", now);
            advanceCursor(source, sourceRowId, now);
        });
    }

    @Override
    public void quarantine(String sourceInstance, long sourceRowId, String traceId, String reason) {
        String source = requireSource(sourceInstance);
        requireRowId(sourceRowId);
        String trace = requireText(traceId, "traceId");
        String safeReason = requireText(reason, "reason");
        if (safeReason.length() > 96) {
            throw new IllegalArgumentException("STUDIO_QUARANTINE_REASON_TOO_LONG");
        }
        Instant now = clock.instant();
        transaction.executeWithoutResult(status -> {
            lockOrCreateCursor(source, now);
            List<String> existingTraceIds = jdbc.query("""
                    SELECT trace_id FROM studio_trace_quarantine
                     WHERE source_instance = ? AND source_row_id = ? FOR UPDATE
                    """, STRING_VALUE, source, sourceRowId);
            if (existingTraceIds.isEmpty()) {
                jdbc.update("""
                        INSERT INTO studio_trace_quarantine
                          (source_instance, source_row_id, trace_id, reason, status, attempt_count,
                           first_seen_at, last_seen_at)
                        VALUES (?, ?, ?, ?, 'OPEN', 1, ?, ?)
                        """, source, sourceRowId, trace, safeReason, Timestamp.from(now), Timestamp.from(now));
            } else {
                if (!trace.equals(existingTraceIds.get(0))) {
                    throw new IllegalStateException("STUDIO_SOURCE_ROW_IDENTITY_CHANGED");
                }
                jdbc.update("""
                        UPDATE studio_trace_quarantine
                           SET reason = ?, status = 'OPEN', attempt_count = attempt_count + 1, last_seen_at = ?
                         WHERE source_instance = ? AND source_row_id = ?
                        """, safeReason, Timestamp.from(now), source, sourceRowId);
            }
        });
    }

    private void lockOrCreateCursor(String source, Instant now) {
        List<Long> row = jdbc.query("""
                SELECT source_row_id FROM studio_ingest_cursor WHERE source_instance = ? FOR UPDATE
                """, LONG_VALUE, source);
        if (row.isEmpty()) {
            jdbc.update("""
                    INSERT INTO studio_ingest_cursor (source_instance, source_row_id, updated_at)
                    VALUES (?, 0, ?)
                    """, source, Timestamp.from(now));
            jdbc.query("""
                    SELECT source_row_id FROM studio_ingest_cursor WHERE source_instance = ? FOR UPDATE
                    """, LONG_VALUE, source);
        }
    }

    private void advanceCursor(String source, long sourceRowId, Instant now) {
        jdbc.update("""
                UPDATE studio_ingest_cursor SET source_row_id = ?, updated_at = ?
                 WHERE source_instance = ? AND source_row_id < ?
                """, sourceRowId, Timestamp.from(now), source, sourceRowId);
    }

    private String projectionHash(String source, long sourceRowId) {
        List<String> values = jdbc.query("""
                SELECT projection_sha256 FROM studio_trace_projection
                 WHERE source_instance = ? AND source_row_id = ?
                """, STRING_VALUE, source, sourceRowId);
        return values.isEmpty() ? null : values.get(0);
    }

    private String disposition(String source, long sourceRowId) {
        List<String> values = jdbc.query("""
                SELECT status FROM studio_trace_disposition
                 WHERE source_instance = ? AND source_row_id = ? FOR UPDATE
                """, STRING_VALUE, source, sourceRowId);
        return values.isEmpty() ? null : values.get(0);
    }

    private void putDisposition(String source, long sourceRowId, String value, Instant now) {
        String existing = disposition(source, sourceRowId);
        if (existing == null) {
            jdbc.update("""
                    INSERT INTO studio_trace_disposition
                      (source_instance, source_row_id, status, recorded_at)
                    VALUES (?, ?, ?, ?)
                    """, source, sourceRowId, value, Timestamp.from(now));
        } else if (!existing.equals(value)) {
            throw new IllegalStateException("STUDIO_SOURCE_ROW_DISPOSITION_CHANGED");
        }
    }

    private void resolveQuarantine(String source, long sourceRowId, String traceId, Instant now) {
        List<String> traceIds = jdbc.query("""
                SELECT trace_id FROM studio_trace_quarantine
                 WHERE source_instance = ? AND source_row_id = ? FOR UPDATE
                """, STRING_VALUE, source, sourceRowId);
        if (!traceIds.isEmpty()) {
            if (!traceId.equals(traceIds.get(0))) {
                throw new IllegalStateException("STUDIO_SOURCE_ROW_IDENTITY_CHANGED");
            }
            jdbc.update("""
                    UPDATE studio_trace_quarantine SET status = 'RESOLVED', last_seen_at = ?
                     WHERE source_instance = ? AND source_row_id = ?
                    """, Timestamp.from(now), source, sourceRowId);
        }
    }

    private String encode(StudioTraceProjection projection) {
        try {
            return objectMapper.writeValueAsString(projection);
        } catch (Exception encodingFailure) {
            throw new IllegalArgumentException("STUDIO_PROJECTION_NOT_SERIALIZABLE", encodingFailure);
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static String requireSource(String value) {
        return requireText(value, "sourceInstance");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("STUDIO_" + field.toUpperCase() + "_REQUIRED");
        }
        return value;
    }

    private static void requireRowId(long rowId) {
        if (rowId < 1) {
            throw new IllegalArgumentException("STUDIO_SOURCE_ROW_ID_INVALID");
        }
    }
}
