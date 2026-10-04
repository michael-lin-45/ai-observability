package com.observability.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 洞察命中的人工处置审计（设计 39 §6 第 4 步，P3）。
 *
 * ★ 本表只回答「谁在什么时候对哪一条命中做了什么」，**不执行任何动作**。
 *   设计 §6 明确「任何自动执行/写业务动作另立方案」，因此这里没有、也不应有
 *   任何能改变被观测系统状态的字段。
 *
 * ★ 为什么必须把命中上下文（`ruleId`/`snapshotId`/`detectedAt`）**冗余在同一行**：
 *   处理时长的起点是「命中点时刻」，而快照每 5 分钟就换一个 ID。
 *   如果只存 `findingId` 再去反查当前快照，历史行会被套上**今天的**窗口与阈值，
 *   于是「上周就处理完的事」看起来永远在处理中。
 */
@Entity
@Table(name = "insight_finding_audit", indexes = {
    @Index(name = "idx_ifa_finding", columnList = "finding_id, occurred_at"),
    @Index(name = "idx_ifa_time", columnList = "occurred_at"),
})
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class InsightFindingAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 幂等键：同一次操作重试（网络抖动/双击）不得产生第二条留痕。 */
    @Column(name = "event_id", length = 64, nullable = false, unique = true)
    private String eventId;

    /** `AIINS-<metricId>-<statistic>` 或 `AIINS-REF-<metricId>-<statistic>`。 */
    @Column(name = "finding_id", length = 96, nullable = false)
    private String findingId;

    /** CURRENT（当前异常） / REFERENCE（仅历史参考）—— 两者可处置性不同，必须分开记。 */
    @Column(name = "finding_kind", length = 16, nullable = false)
    private String findingKind;

    @Column(name = "metric_id", length = 32)
    private String metricId;

    /** 命中该条时的规则 ID；无规则的观测项为空（不得编造）。 */
    @Column(name = "rule_id", length = 64)
    private String ruleId;

    /** 命中该条时的快照 ID；跨版本对账要靠它。 */
    @Column(name = "snapshot_id", length = 128)
    private String snapshotId;

    /** 命中点时刻（证据里的 `observedAt`），处理时长的起点。 */
    @Column(name = "detected_at")
    private Instant detectedAt;

    /** CONFIRMED / REJECTED / RESOLVED / NAVIGATED。 */
    @Column(name = "action", length = 24, nullable = false)
    private String action;

    @Column(name = "actor", length = 64)
    private String actor;

    @Column(name = "note", columnDefinition = "TEXT")
    private String note;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    /**
     * B1-R03 范围元数据（服务端计算，客户端不可自授）。旧行缺范围 ⇒ NULL ⇒ UNKNOWN，
     * 不从客户端或当前全集回填；普通用户不公开旧 unknown 审计，管理员受控留档。
     */
    @Column(name = "scope_kind", length = 32)
    private String scopeKind;

    /** 授权集合的 canonical JSON（排序数组），如 ["sys-a","sys-b"]。 */
    @Column(name = "applied_systems_json", columnDefinition = "TEXT")
    private String appliedSystemsJson;

    @Column(name = "scope_fingerprint", length = 64)
    private String scopeFingerprint;

    @Column(name = "authorization_version", length = 64)
    private String authorizationVersion;

    /** 仅单域范围填该系统键；集合范围必须为 NULL，不得冒充单域身份。 */
    @Column(name = "system_key", length = 64)
    private String systemKey;
}
