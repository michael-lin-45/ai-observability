package com.observability.insight;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/** Bounded scalar projection: safe_projection_json / payload_ref are never selected. */
@Repository
public class InsightFactEvidenceRepository {
    public record Metadata(String schemaVersion,String systemKey,String producer,String eventId,String eventType,
                           Instant occurredAt,String sessionId,String traceId) { }
    private final NamedParameterJdbcTemplate jdbc;
    public InsightFactEvidenceRepository(NamedParameterJdbcTemplate jdbc) { this.jdbc=jdbc; }
    public List<Metadata> find(List<String> systems, InsightWindow window) {
        if (systems.isEmpty()) return List.of();
        return jdbc.query("""
                SELECT schema_version, system_key, producer, event_id, event_type, occurred_at, session_id, trace_id
                FROM session_fact_events
                WHERE system_key IN (:systems) AND occurred_at >= :from AND occurred_at < :to
                  AND event_type IN ('CONTEXT_COMMITTED','CONTEXT_COMPACTED','TRAJECTORY_RECORDED')
                ORDER BY occurred_at DESC, system_key, producer, event_id LIMIT 51
                """, Map.of("systems",systems,"from",Timestamp.from(window.from()),"to",Timestamp.from(window.to())),
                (rs,n)->new Metadata(rs.getString("schema_version"),rs.getString("system_key"),rs.getString("producer"),
                        rs.getString("event_id"),rs.getString("event_type"),rs.getTimestamp("occurred_at").toInstant(),
                        rs.getString("session_id"),rs.getString("trace_id")));
    }
}
