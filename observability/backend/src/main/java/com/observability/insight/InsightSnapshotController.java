package com.observability.insight;

import com.observability.dto.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 洞察 v2 只读快照接口（设计 39 §4.1）。
 *
 * | 方法 | 路径 | 说明 |
 * |---|---|---|
 * | GET  | `/api/v1/ai/insights/v2/overview?range=6h` | 快照信封 + 96 项覆盖 + 就绪摘要 + Top 候选 + Tab 汇总 |
 * | GET  | `/api/v1/ai/insights/v2/tabs/{tabKey}?range=6h` | 同一快照下的单 Tab 切片 |
 * | POST | `/api/v1/ai/insights/v2/refresh?range=6h`   | 只重算只读快照，不写任何业务数据 |
 * | POST | `/api/v1/ai/insights/v2/audit`              | 追加一条**人工处置留痕**（确认/驳回/已处理/下钻），不执行任何动作 |
 * | GET  | `/api/v1/ai/insights/v2/audit?findingId=x`  | 单条命中的留痕时间线与处理时长 |
 * | GET  | `/api/v1/ai/insights/v2/audit/recent`       | 最近操作留痕（运维视图） |
 *
 * ★ v1 接口（`/insights`、`/accuracy-report` 等）保留给现有调用方；
 *   页面完成逐 Tab 对账后再停止调用（设计 §4.1 明确要求）。
 * ★ 读接口（overview/tabs）**只读**；唯一会落库的是 `audit`，且只落审计表，
 *   不改动任何被观测数据（设计 §6 第 4 步）。
 */
@RestController
@RequestMapping("/api/v1/ai/insights/v2")
@Slf4j
public class InsightSnapshotController {

    private final InsightSnapshotService snapshots;
    private final InsightRuleRegistry rules;
    private final InsightAuditService audit;

    public InsightSnapshotController(InsightSnapshotService snapshots,
                                    InsightRuleRegistry rules,
                                    InsightAuditService audit) {
        this.snapshots = snapshots;
        this.rules = rules;
        this.audit = audit;
    }

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> overview(
            @RequestParam(name = "range", defaultValue = InsightWindow.RANGE_24H) String range) {
        try {
            return ApiResponse.ok(snapshots.build(range).toMap());
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightSnapshot] overview failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to build insight snapshot");
        }
    }

    @GetMapping("/tabs/{tabKey}")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> tab(
            @PathVariable String tabKey,
            @RequestParam(name = "range", defaultValue = InsightWindow.RANGE_24H) String range,
            @RequestParam(name = "snapshotId", required = false) String snapshotId) {
        try {
            return ApiResponse.ok(snapshots.tab(range, tabKey, snapshotId));
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightSnapshot] tab slice failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to build insight tab slice");
        }
    }

    /** 只重算只读快照；不存在任何写业务动作。 */
    @PostMapping("/refresh")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_ACTION')")
    public ApiResponse<Map<String, Object>> refresh(
            @RequestParam(name = "range", defaultValue = InsightWindow.RANGE_24H) String range) {
        try {
            // ★ 必须走 buildFresh：refresh 的语义是「现在就重扫目录」，
            //   走普通 build 会在缓存未过期时直接回上次的结果 —— 页面上按了「刷新洞察」却什么都没变。
            InsightSnapshot snapshot = snapshots.buildFresh(range);
            LinkedHashMap<String, Object> body = new LinkedHashMap<>(snapshot.toMap());
            body.put("refreshed", true);
            return ApiResponse.ok(body);
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightSnapshot] refresh failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to refresh insight snapshot");
        }
    }

    /**
     * 快照缓存诊断（只读）。
     *
     * ★ 存在的理由：`scanCount` 是「overview + 七个 Tab 是否真的共用一份快照」的
     *   **运行时**可观测量。单测里的 mock 调用计数只在被测代码路径上有效；
     *   一旦有人新写一个 Tab 绕过 `build()` 直接扫目录，单测照样绿、线上扫描次数翻倍。
     */
    @GetMapping("/cache")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> cache() {
        try {
            return ApiResponse.ok(snapshots.cacheStats());
        } catch (Exception exception) {
            log.warn("[InsightSnapshot] cache stats failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to read insight snapshot cache stats");
        }
    }

    /** 规则表自述：支持的时间窗、Tab 键与规则版本，便于前端与 E2E 对账。 */
    @GetMapping("/rules")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> describeRules() {
        LinkedHashMap<String, Object> body = new LinkedHashMap<>();
        body.put("ruleVersion", rules.version());
        body.put("generatorVersion", InsightSnapshotService.GENERATOR_VERSION);
        body.put("ruleCount", rules.size());
        body.put("judgedRuleCount", rules.judgedCount());
        body.put("supportedRanges", InsightWindow.supportedRanges());
        body.put("step", InsightWindow.STEP);
        body.put("tabKeys", InsightTabKey.orderedKeys());
        body.put("rules", rules.rules().stream().map(rule -> {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("ruleId", rule.ruleId());
            row.put("metricId", rule.metricId());
            row.put("tabs", rule.tabs().stream().map(InsightTabKey::key).toList());
            row.put("statistic", rule.statistic().name());
            row.put("minimumSampleCount", rule.minimumSampleCount());
            row.put("observationOnly", rule.observationOnly());
            row.put("category", rule.category());
            row.put("ownerDomain", rule.ownerDomain());
            row.put("reviewWindows", rule.reviewWindows());
            return row;
        }).toList());
        return ApiResponse.ok(body);
    }

    /** 追加一条人工处置留痕。★ 不执行任何动作，只写审计表（设计 §6 第 4 步）。 */
    @PostMapping("/audit")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_ACTION')")
    public ApiResponse<Map<String, Object>> recordAudit(@RequestBody InsightAuditRequest request) {
        try {
            return ApiResponse.ok(audit.record(request));
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightAudit] record failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to record insight audit event");
        }
    }

    @GetMapping("/audit")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> auditTimeline(
            @RequestParam(name = "findingId") String findingId) {
        try {
            return ApiResponse.ok(audit.timeline(findingId));
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightAudit] timeline failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to read insight audit timeline");
        }
    }

    @GetMapping("/audit/recent")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> recentAudits() {
        try {
            return ApiResponse.ok(audit.recent());
        } catch (Exception exception) {
            log.warn("[InsightAudit] recent failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to read recent insight audits");
        }
    }
}
