package com.observability.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * JPA Entity — 会话轮次明细记录
 * 对应 H2 表 session_turns
 */
@Entity
@Table(
        name = "session_turns",
        indexes = {
                @Index(name = "idx_turns_sid", columnList = "sessionId"),
                @Index(name = "idx_turns_trace", columnList = "traceId")
        },
        uniqueConstraints = @UniqueConstraint(
                name = "uk_turns_session_identity",
                columnNames = {"system_key", "producer", "session_id", "turn_id"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SessionTurn {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", nullable = false, length = 128)
    private String sessionId;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "producer", length = 64)
    private String producer;

    /** Builder-built fixtures bypass field initializers; see {@code Session#applyIdentityDefaults()}. */
    @jakarta.persistence.PrePersist
    void applyIdentityDefaults() {
        if (systemKey == null || systemKey.isBlank()) {
            throw new IllegalStateException("Missing session system_key");
        }
        if (producer == null || producer.isBlank()) {
            producer = "unknown";
        }
    }

    @Column(name = "turn_id", length = 128)
    private String turnId;

    @Column(name = "sequence_no")
    private Long sequenceNo;

    @Column(name = "turn_number", nullable = false)
    private Integer turnNumber;

    @Column(name = "user_message", columnDefinition = "TEXT")
    private String userMessage;

    @Column(name = "ai_response", columnDefinition = "TEXT")
    private String aiResponse;

    @Column(length = 64)
    private String intent;

    @Column(name = "agent_path", length = 256)
    private String agentPath;

    @Column(columnDefinition = "DOUBLE")
    private Double confidence;

    @Column(name = "duration_ms")
    private Long durationMs;

    private Integer tokens;

    @Column(length = 32)
    private String status;

    @Column(name = "trace_id", length = 64)
    private String traceId;

    @Column(name = "graph_run_id", length = 128)
    private String graphRunId;

    @Column(name = "payload_ref", length = 128)
    private String payloadRef;

    @Column(name = "payload_available", columnDefinition = "BOOLEAN DEFAULT FALSE")
    private Boolean payloadAvailable;

    /** 待定项 B：reRoute 原报文透传标记，该轮是否经过二次路由 */
    @Column(name = "reroute_triggered", columnDefinition = "BOOLEAN DEFAULT FALSE")
    private Boolean rerouteTriggered;

    @Column(name = "\"timestamp\"", nullable = false)
    private Instant timestamp;
}
