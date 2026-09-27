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
        name = "session_event_inbox",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_session_inbox_producer_event",
                columnNames = {"producer", "event_id"}),
        indexes = @Index(
                name = "idx_session_inbox_session_sequence",
                columnList = "producer,session_id,sequence_no"))
@Getter
@NoArgsConstructor
public class SessionInboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String producer;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey = "mbank-demo";

    @Column(name = "event_id", nullable = false, length = 64)
    private String eventId;

    @Column(name = "session_id", nullable = false, length = 128)
    private String sessionId;

    @Column(name = "sequence_no", nullable = false)
    private Long sequenceNo;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    public SessionInboxEvent(
            String producer,
            String eventId,
            String sessionId,
            long sequenceNo,
            String status,
            Instant receivedAt) {
        this.producer = producer;
        this.eventId = eventId;
        this.sessionId = sessionId;
        this.sequenceNo = sequenceNo;
        this.status = status;
        this.receivedAt = receivedAt;
    }

    public void assignSystemKey(String systemKey) {
        if (systemKey != null && !systemKey.isBlank()) {
            this.systemKey = systemKey;
        }
    }
}
