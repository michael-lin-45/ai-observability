package com.observability.insight;

import java.time.Instant;

/**
 * 一次人工处置的提交载荷（设计 39 §6 第 4 步，P3）。
 *
 * ★ 字段是**命中上下文 + 操作**两段：上下文由前端从它当时渲染的那条命中带过来
 *   （`snapshotId`/`detectedAt`/`ruleId`），服务端不做任何「按当前快照补齐」的推断 ——
 *   那会把历史操作挂到今天的窗口上，处理时长随之失真。
 *
 * @param eventId    幂等键，缺省由服务端生成
 * @param findingId  命中标识（`AIINS-…` / `AIINS-REF-…`）
 * @param findingKind CURRENT / REFERENCE，缺省 CURRENT
 * @param metricId   受治理指标 ID
 * @param ruleId     命中该条时的规则 ID（观测项可为空，不得编造）
 * @param snapshotId 命中该条时的快照 ID
 * @param detectedAt 命中点时刻（ISO-8601），处理时长的起点
 * @param action     CONFIRMED / REJECTED / RESOLVED / NAVIGATED
 * @param actor      操作者标识（本 Demo 不做鉴权，仅留痕）
 * @param note       备注
 */
public record InsightAuditRequest(
        String eventId,
        String findingId,
        String findingKind,
        String metricId,
        String ruleId,
        String snapshotId,
        Instant detectedAt,
        String action,
        String actor,
        String note) {
}
