package com.observability.ingest;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/** Metadata-only, bounded diagnostics. Never a source of business identity or metrics. */
@Service
public class PublicBusinessEventQuarantine {
    public static final String REASON = "NO_TRUSTED_BINDING";
    private final JdbcTemplate jdbc;

    public PublicBusinessEventQuarantine(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    // No surrounding transaction: a competing first INSERT must not poison the
    // subsequent atomic UPDATE. Each statement commits before a 202 is returned.
    public void record(String eventType) {
        if (!PublicBusinessEventValidator.isKnownEventType(eventType)) {
            throw new IllegalArgumentException("INVALID_EVENT_TYPE");
        }
        Timestamp now = Timestamp.from(Instant.now());
        if (increment(eventType, now) != 0) return;
        try {
            jdbc.update("INSERT INTO public_business_event_quarantine "
                    + "(event_type,reason,count_value,first_seen_at,last_seen_at) VALUES (?,?,1,?,?)",
                    eventType, REASON, now, now);
        } catch (DuplicateKeyException competingInsert) {
            if (increment(eventType, now) != 1) throw competingInsert;
        }
    }

    private int increment(String eventType, Timestamp now) {
        return jdbc.update("UPDATE public_business_event_quarantine SET count_value=count_value+1, "
                + "last_seen_at=CASE WHEN last_seen_at > ? THEN last_seen_at ELSE ? END WHERE event_type=?",
                now, now, eventType);
    }

    public record Entry(String event_type, String reason, long received_count,
                        Instant first_seen_at, Instant last_seen_at) {}

    public List<Entry> snapshot() {
        return jdbc.query("SELECT event_type,reason,count_value,first_seen_at,last_seen_at "
                        + "FROM public_business_event_quarantine ORDER BY event_type LIMIT 16",
                (r, n) -> new Entry(r.getString(1), r.getString(2), r.getLong(3),
                        r.getTimestamp(4).toInstant(), r.getTimestamp(5).toInstant()));
    }
}
