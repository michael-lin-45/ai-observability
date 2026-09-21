package com.observability.insight;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 七个洞察 Tab 的稳定键（与前端 `aiInsights.tabs` 一一对应）。
 *
 * ★ 键值取前端路由键（`perf` / `token` / `external`），不是 `agent-perf` 式的描述性命名：
 *   前端键被侧边栏、总览下钻（`itab('perf')`）与 E2E 断言共同依赖，属既成契约；
 *   后端 v2 是本轮新增出口，对齐前端可让 `/tabs/{key}` 直接可用、无需映射表。
 *   曾因两侧不一致（后端 `agent-perf` vs 前端 `perf`）导致 `GET /tabs/perf` 404，见设计 §8 I-26。
 */
public enum InsightTabKey {

    DIAGNOSIS("diagnosis", "智能诊断"),
    ACCURACY("accuracy", "准确率分析"),
    AGENT_PERF("perf", "Agent 性能"),
    TOKEN_COST("token", "Token 成本"),
    EXTERNAL_CALL("external", "外部调用"),
    FUNNEL("funnel", "业务转化漏斗"),
    SATISFACTION("satisfaction", "用户满意度");

    private final String key;
    private final String displayName;

    InsightTabKey(String key, String displayName) {
        this.key = key;
        this.displayName = displayName;
    }

    public String key() {
        return key;
    }

    public String displayName() {
        return displayName;
    }

    public static Set<String> keys() {
        Set<String> keys = new LinkedHashSet<>();
        for (InsightTabKey value : values()) {
            keys.add(value.key);
        }
        return java.util.Collections.unmodifiableSet(keys);
    }

    /** 未知 tab 键显式拒绝，不静默回退到某个 Tab。 */
    public static InsightTabKey from(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("洞察 Tab 键不能为空；支持：" + keys());
        }
        String normalized = key.trim().toLowerCase(java.util.Locale.ROOT);
        for (InsightTabKey value : values()) {
            if (value.key.equals(normalized)) {
                return value;
            }
        }
        throw new IllegalArgumentException("未知洞察 Tab 键：" + key + "；支持：" + keys());
    }

    public static List<String> orderedKeys() {
        return java.util.Arrays.stream(values()).map(InsightTabKey::key).toList();
    }
}
