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
        name = "session_fact_events",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_session_fact_producer_event",
                        columnNames = {"producer", "event_id"}),
                @UniqueConstraint(
                        name = "uk_session_fact_sequence",
                        columnNames = {"producer", "session_id", "sequence_no"})
        },
        indexes = @Index(
                name = "idx_session_fact_rebuild",
                columnList = "session_id,sequence_no"))
@Getter
@NoArgsConstructor
public class SessionFactEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "schema_version", nullable = false, length = 16)
    private String schemaVersion;

    @Column(name = "event_id", nullable = false, length = 64)
    private String eventId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(nullable = false, length = 64)
    private String producer;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey = "mbank-demo";

    @Column(name = "session_id", nullable = false, length = 128)
    private String sessionId;

    @Column(name = "turn_id", length = 128)
    private String turnId;

    @Column(name = "sequence_no", nullable = false)
    private Long sequenceNo;

    @Column(name = "trace_id", length = 64)
    private String traceId;

    @Column(name = "graph_run_id", length = 128)
    private String graphRunId;

    @Column(name = "resume_of_graph_run_id", length = 128)
    private String resumeOfGraphRunId;

    @Column(name = "graph_id", length = 128)
    private String graphId;

    @Column(length = 32)
    private String status;

    @Column(name = "payload_ref", length = 128)
    private String payloadRef;

    @Column(name = "safe_projection_json", nullable = false, columnDefinition = "CLOB")
    private String safeProjectionJson;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    public SessionFactEvent(SessionEventIngestRequest request, String safeProjectionJson, Instant receivedAt) {
        this.schemaVersion = request.schemaVersion();
        this.eventId = request.eventId();
        this.eventType = request.eventType();
        this.occurredAt = request.occurredAt();
        this.producer = request.producer();
        this.sessionId = request.sessionId();
        this.turnId = request.turnId();
        this.sequenceNo = request.sequence();
        this.traceId = request.traceId();
        this.graphRunId = request.graphRunId();
        this.resumeOfGraphRunId = request.resumeOfGraphRunId();
        this.graphId = request.graphId();
        this.status = request.status();
        this.payloadRef = request.payloadRef();
        this.safeProjectionJson = safeProjectionJson;
        this.receivedAt = receivedAt;
    }

    public void assignSystemKey(String systemKey) {
        if (systemKey != null && !systemKey.isBlank()) {
            this.systemKey = systemKey;
        }
    }
}
