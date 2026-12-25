package com.observability.repository;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Caller owns a verified backup, transaction/commit and durable cursor. No startup/full-table writes. */
public final class SpanCandidateBackfill {
    private SpanCandidateBackfill() {}
    public record Batch(int scanned, int updated, long nextId) {}

    public static Batch runBatch(Connection db, long afterId, long cutoffId, int limit) throws SQLException {
        if (afterId < 0 || cutoffId < afterId || limit < 1 || limit > 10000)
            throw new IllegalArgumentException("INVALID_BACKFILL_BOUNDS");
        if (db.getAutoCommit()) throw new IllegalStateException("EXPLICIT_TRANSACTION_REQUIRED");
        List<Long> ids = new ArrayList<>();
        try (var select = db.prepareStatement("SELECT id FROM spans WHERE id>? AND id<=? "
                + "AND business_candidate_v1 IS NULL ORDER BY id LIMIT ?")) {
            select.setLong(1, afterId); select.setLong(2, cutoffId); select.setInt(3, limit);
            try (var rows = select.executeQuery()) { while (rows.next()) ids.add(rows.getLong(1)); }
        }
        if (ids.isEmpty()) return new Batch(0, 0, cutoffId);
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        // Reuse the exact legacy SQL classifier; only the nullable derived column is writable.
        try (var update = db.prepareStatement("UPDATE spans SET business_candidate_v1=CASE WHEN ("
                + SpanBusinessCandidate.LEGACY_SQL + ") THEN TRUE ELSE FALSE END "
                + "WHERE business_candidate_v1 IS NULL AND id IN (" + placeholders + ")")) {
            for (int n = 0; n < ids.size(); n++) update.setLong(n + 1, ids.get(n));
            return new Batch(ids.size(), update.executeUpdate(), ids.get(ids.size() - 1));
        }
    }

    /**
     * Controlled versioned upgrade for legacy FALSE rows that match the narrow D8 trusted entry root predicate.
     * Caller owns backup, explicit transaction and cursor; only business_candidate_v1 is updated.
     */
    public static Batch runTrustedRootUpgradeBatch(Connection db, long afterId, long cutoffId, int limit)
            throws SQLException {
        if (afterId < 0 || cutoffId < afterId || limit < 1 || limit > 10000)
            throw new IllegalArgumentException("INVALID_BACKFILL_BOUNDS");
        if (db.getAutoCommit()) throw new IllegalStateException("EXPLICIT_TRANSACTION_REQUIRED");
        List<Long> upgradeIds = new ArrayList<>();
        int scanned = 0;
        long lastId = cutoffId;
        try (var select = db.prepareStatement("SELECT id, system_key, parent_span_id, operation_name, attributes "
                + "FROM spans WHERE id>? AND id<=? AND business_candidate_v1=FALSE "
                + "AND system_key='mobile-bank-jiuwen-java' AND operation_name='workflow.input' "
                + "AND (parent_span_id IS NULL OR parent_span_id='' OR parent_span_id='0000000000000000') "
                + "ORDER BY id LIMIT ?")) {
            select.setLong(1, afterId); select.setLong(2, cutoffId); select.setInt(3, limit);
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    scanned++;
                    long id = rows.getLong(1);
                    lastId = id;
                    if (SpanBusinessCandidate.parseTrustedEntryRoot(
                            rows.getString(2), rows.getString(3), rows.getString(4), rows.getString(5)) != null) {
                        upgradeIds.add(id);
                    }
                }
            }
        }
        if (scanned == 0) return new Batch(0, 0, cutoffId);
        if (upgradeIds.isEmpty()) return new Batch(scanned, 0, lastId);
        String placeholders = String.join(",", Collections.nCopies(upgradeIds.size(), "?"));
        try (var update = db.prepareStatement("UPDATE spans SET business_candidate_v1=TRUE "
                + "WHERE business_candidate_v1=FALSE AND id IN (" + placeholders + ")")) {
            for (int n = 0; n < upgradeIds.size(); n++) update.setLong(n + 1, upgradeIds.get(n));
            return new Batch(scanned, update.executeUpdate(), lastId);
        }
    }
}
