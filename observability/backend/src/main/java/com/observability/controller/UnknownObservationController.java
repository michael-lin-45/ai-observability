package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.security.PermissionCodes;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

/** Unattributed storage diagnostics, not a business system query or a source of grants. */
@RestController
@RequestMapping("/api/v1/admin/unknown-observations")
public class UnknownObservationController {
    private final JdbcTemplate jdbc;
    private final IngestMaskingPolicy masking;

    public UnknownObservationController(JdbcTemplate jdbc, IngestMaskingPolicy masking) {
        this.jdbc = jdbc;
        this.masking = masking;
    }

    public record Summary(long span_count, long log_count, long rejection_rows, long rejection_attempts) {}
    public record Rejection(String source_name, String reason, long count, Instant first_seen_at, Instant last_seen_at) {}
    public record Snapshot(String scope, String snapshot, Summary summary, List<Rejection> top) {}

    @GetMapping
    @PreAuthorize("hasAuthority('" + PermissionCodes.OBS_ADMIN_DIAGNOSTICS + "')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApiResponse<Snapshot> get(@RequestParam(defaultValue = "10") int limit) {
        if (limit < 1 || limit > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_LIMIT");
        long spans = count("spans");
        long logs = count("logs");
        long[] totals = jdbc.queryForObject("SELECT COUNT(*), COALESCE(SUM(count_value),0) "
                + "FROM obs_metric_rejection WHERE system_key='UNKNOWN'",
                (row, n) -> new long[]{row.getLong(1), row.getLong(2)});
        List<Rejection> top = jdbc.query("SELECT source_metric_name,reason,count_value,first_seen_at,last_seen_at "
                        + "FROM obs_metric_rejection WHERE system_key='UNKNOWN' "
                        + "ORDER BY count_value DESC,source_metric_name ASC,reason ASC LIMIT ?",
                (row, n) -> new Rejection(masking.maskText(row.getString(1)), masking.maskText(row.getString(2)),
                        row.getLong(3), row.getTimestamp(4).toInstant(), row.getTimestamp(5).toInstant()), limit);
        // Deliberately do not inject/flush MetricRejectionLedger: GET must not write to SQL.
        return ApiResponse.ok(new Snapshot("UNATTRIBUTED_ONLY", "PERSISTED_ONLY",
                new Summary(spans, logs, totals[0], totals[1]), top));
    }

    private long count(String table) {
        // Callers supply only the two fixed internal table names above, never request input.
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE system_key='UNKNOWN'", Long.class);
    }
}
