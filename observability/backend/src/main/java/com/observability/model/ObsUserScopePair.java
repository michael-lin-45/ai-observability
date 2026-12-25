package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Explicit user-level (permission, systemKey) grant with provenance.
 * Covers both LEGACY_COMPAT (expanded from obs_user_system_scope) and USER_DIRECT grants.
 */
@Entity
@Table(
        name = "obs_user_scope_pair",
        indexes = {
                @Index(name = "idx_obs_user_scope_pair_user_status", columnList = "user_id, status"),
                @Index(name = "idx_obs_user_scope_pair_source", columnList = "source_kind, source_id")
        },
        uniqueConstraints = @UniqueConstraint(
                name = "uk_obs_user_scope_pair",
                columnNames = {"user_id", "system_key", "permission_code", "source_kind", "source_id", "source_role_id"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsUserScopePair {

    public static final String SOURCE_LEGACY_COMPAT = "LEGACY_COMPAT";
    public static final String SOURCE_LEGACY_API_DIRECT = "LEGACY_API_DIRECT";
    public static final String SOURCE_USER_DIRECT = "USER_DIRECT";
    public static final String STATUS_STAGED = "STAGED";
    public static final String STATUS_DISCARDED = "DISCARDED";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_REVOKED = "REVOKED";
    public static final int MAX_SOURCE_ID_LENGTH = 128;

    /**
     * Bounds a sourceId to {@link #MAX_SOURCE_ID_LENGTH} characters while preserving uniqueness
     * via a deterministic SHA-256 tail when truncation is necessary.
     */
    public static String boundSourceId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "unknown";
        }
        String trimmed = raw.trim();
        if (trimmed.length() <= MAX_SOURCE_ID_LENGTH) {
            return trimmed;
        }
        String hash = shortSha256Hex(trimmed, 16);
        int prefixLen = MAX_SOURCE_ID_LENGTH - 1 - hash.length();
        return trimmed.substring(0, prefixLen) + ":" + hash;
    }

    /**
     * Generates a fresh unique server-side instance sourceId (<= 128 chars) for USER_DIRECT or
     * LEGACY_API_DIRECT grants so re-grants after revoke never reuse a revoked instance's ID.
     */
    public static String buildInstanceSourceId(String prefix, Long userId, String permissionCode, String systemKey) {
        String safePrefix = (prefix == null || prefix.isBlank()) ? "direct" : prefix.trim();
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String tail = ":i" + suffix;
        String base = safePrefix + ":" + userId + ":" + permissionCode + ":" + systemKey;
        String candidate = base + tail;
        if (candidate.length() <= MAX_SOURCE_ID_LENGTH) {
            return candidate;
        }
        String hash = shortSha256Hex(base, 16);
        int maxBase = MAX_SOURCE_ID_LENGTH - tail.length() - 1 - hash.length();
        String shortened = base.length() > maxBase
                ? base.substring(0, Math.max(Math.min(safePrefix.length() + 1, base.length()), maxBase))
                : base;
        return shortened + ":" + hash + tail;
    }

    private static String shortSha256Hex(String input, int hexChars) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            String full = HexFormat.of().formatHex(digest);
            return hexChars >= full.length() ? full : full.substring(0, hexChars);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "permission_code", nullable = false, length = 64)
    private String permissionCode;

    @Column(name = "source_kind", nullable = false, length = 32)
    private String sourceKind;

    @Column(name = "source_id", nullable = false, length = 128)
    private String sourceId;

    @Column(name = "source_role_id", nullable = false)
    private Long sourceRoleId;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "granted_by", length = 64)
    private String grantedBy;

    @Column(name = "approval_ref", length = 128)
    private String approvalRef;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoked_revision")
    private Long revokedRevision;
}
