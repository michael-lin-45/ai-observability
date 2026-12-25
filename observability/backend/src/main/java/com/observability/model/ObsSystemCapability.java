package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Registered business capability declaration per system (Topic 87 §3.3, §4.4, §5.2). */
@Entity
@Table(name = "obs_system_capability")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ObsSystemCapability {

    public static final String STATUS_SUPPORTED = "SUPPORTED";
    public static final String STATUS_UNSUPPORTED = "UNSUPPORTED";
    public static final String STATUS_UNKNOWN = "UNKNOWN";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "system_key", nullable = false, length = 64)
    private String systemKey;

    @Column(name = "capability_code", nullable = false, length = 128)
    private String capabilityCode;

    @Column(name = "capability_version", nullable = false, length = 32)
    @Builder.Default
    private String capabilityVersion = "1.0";

    @Column(name = "support_status", nullable = false, length = 24)
    @Builder.Default
    private String supportStatus = STATUS_SUPPORTED;

    @Column(name = "evidence_ref", length = 256)
    private String evidenceRef;

    @Column(name = "effective_from")
    private Instant effectiveFrom;

    @Column(name = "effective_to")
    private Instant effectiveTo;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
