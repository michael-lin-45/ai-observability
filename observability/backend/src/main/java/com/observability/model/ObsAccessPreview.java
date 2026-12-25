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

/** Persisted access-change preview bound to actor, target, payload hash, and member digest. */
@Entity
@Table(name = "obs_access_preview")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsAccessPreview {

    @Id
    @Column(name = "preview_id", nullable = false, length = 64)
    private String previewId;

    @Column(name = "actor_user_id", nullable = false)
    private Long actorUserId;

    @Column(name = "target_type", nullable = false, length = 32)
    private String targetType;

    @Column(name = "target_id", nullable = false, length = 64)
    private String targetId;

    @Column(name = "expected_revision", nullable = false)
    private long expectedRevision;

    @Column(name = "member_digest", nullable = false, length = 128)
    private String memberDigest;

    @Column(name = "payload_hash", nullable = false, length = 128)
    private String payloadHash;

    @Lob
    @Column(name = "payload_json", nullable = false)
    private String payloadJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}
