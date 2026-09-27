package com.observability.session;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(
        name = "session_event_quarantine",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_session_quarantine_producer_event",
                columnNames = {"producer", "event_id"}),
        indexes = @Index(name = "idx_session_quarantine_time", columnList = "received_at"))
@Getter
@NoArgsConstructor
public class SessionEventQuarantine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "schema_version", length = 16)
    private String schemaVersion;

    @Column(name = "event_id", nullable = false, length = 64)
    private String eventId;

    @Column(nullable = false, length = 64)
    private String producer;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey = "mbank-demo";

    @Column(name = "session_id", length = 128)
    private String sessionId;

    @Column(name = "payload_digest", nullable = false, length = 64)
    private String payloadDigest;

    @Column(name = "reason_code", nullable = false, length = 64)
    private String reasonCode;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    public SessionEventQuarantine(
            SessionEventIngestRequest request,
            String payloadDigest,
            String reasonCode,
            Instant receivedAt) {
        this.schemaVersion = request.schemaVersion();
        this.eventId = request.eventId();
        this.producer = request.producer();
        this.sessionId = request.sessionId();
        this.payloadDigest = payloadDigest;
        this.reasonCode = reasonCode;
        this.receivedAt = receivedAt;
    }

    public void assignSystemKey(String systemKey) {
        if (systemKey != null && !systemKey.isBlank()) {
            this.systemKey = systemKey;
        }
    }
}
