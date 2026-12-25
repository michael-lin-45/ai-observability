package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Idempotency store for access-management commit operations. */
@Entity
@Table(name = "obs_access_idempotency")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsAccessIdempotency {

    @Id
    @Column(name = "request_id", nullable = false, length = 128)
    private String requestId;

    @Column(name = "actor_user_id", nullable = false)
    private Long actorUserId;

    @Column(name = "operation", nullable = false, length = 64)
    private String operation;

    @Column(name = "target_id", nullable = false, length = 64)
    private String targetId;

    @Column(name = "payload_hash", nullable = false, length = 128)
    private String payloadHash;

    @Lob
    @Column(name = "response_json", nullable = false)
    private String responseJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
