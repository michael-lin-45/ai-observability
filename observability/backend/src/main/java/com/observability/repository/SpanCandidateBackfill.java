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
}
