package com.observability.insight;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 覆盖清单的一行：**每个发布目录 ID 一行**（设计 39 §4.1）。
 *
 * ★ 为什么覆盖必须按「发布目录条目」逐行，而不是只回「有值的那些」：
 *   若只回有值项，界面上的「覆盖 12/12」就可能只是「12 个查询成功」，
 *   而目录里 96 项有 52 项在等外部源 —— 那 52 项会被静默抹掉，
 *   与 §7「禁止用成功请求数冒充目录覆盖率」直接冲突。
 *
 * ★ `value` 的语义（避免「维度 max 当总量」）：
 *   - 单切片：该切片的值；
 *   - 多切片：**最差切片**的值，且必须同时给出 `scope` 与 `sliceCount` 说明它不是总量；
 *   - 无观测/等待/失败：`null`（绝不填 0 —— 见 `MetricDataStatus` 注释「absent value must never look like a real zero」）。
 */
public record InsightMetricCoverage(
        String metricId,
        String canonicalMetricId,
        String displayName,
        String dimension,
        String dimensionName,
        String catalogStatus,
        String queryStatus,
        String statistic,
        Double value,
        String unit,
        String displayUnit,
        long sampleSize,
        String statisticWindow,
        int sliceCount,
        Map<String, String> scope,
        String source,
        /**
         * **源级**时刻：查询源（缓存条目 / 适配器）自报的新鲜度基准。
         * ★ 它是**同一个查询里所有行共享**的，不代表「本行的数取自几点」——
         *   不要拿它当逐行数据时刻（见 {@link #latestPointAt}）。
         */
        Instant sourceUpdatedAt,
        Long ageSeconds,
        /**
         * **本行取值所依据的那个观测点**的时刻（逐行不同）—— 这才是「本行数据几点」。
         *
         * ★ 为什么必须与 {@link #sourceUpdatedAt} 分开（2026-09-17 实测，I-42）：
         *   token 切片 4 行的 `sourceUpdatedAt` 完全相同（`2026-09-16T18:43:00Z` ⇒ `ageSeconds=70697`），
         *   但各行实际最新点时刻并不相同 —— `RUN-011` 末点 `18:45`、`RUN-024` 末点 `16:10`。
         *   若页面拿 `ageSeconds` 说「本行数据 19.6 小时前」，对 `RUN-024` 会**低报 2.6 小时**，
         *   于是「总量 0（18:45）」与「单轮平均 3556（16:10）」会被并列成同一时刻的读数，
         *   读者只能得出「没有消耗却每轮 3556」这种自相矛盾的结论。
         *
         * 取值口径：在本行 `scope` 所标识的切片内，取 `MetricPoint::hasObservation` 的最大 timestamp；
         * 多切片行（`sliceCount > 1`）取的是**被判为最差的那个切片**的点（与该行 `value` 同源）；
         * 无观测点时 `null`（绝不回退到 `sourceUpdatedAt`，否则又变回「假装知道」）。
         */
        Instant latestPointAt,
        /** `latestPointAt` 相对快照时刻的年龄；`latestPointAt == null` 时也为 `null`。 */
        Long pointAgeSeconds,
        String thresholdStatus,
        /** 完整阈值出处（含量纲归一过程），给证据面板/审计看，**不要直接拼进结论文案** */
        String thresholdNote,
        /**
         * 阈值**数值短语**（如 `预警=3000 风险=5000`），专供结论文案使用。
         * ★ 为什么必须与 {@link #thresholdNote} 分开：`thresholdNote` 开头就带「目录阈值 …」，
         *   文案模板里又写「高于目录阈值 {threshold}」⇒ 直接拼会出现「高于目录阈值 目录阈值 LTE 预警=3000」
         *   的重复，并在句末挂上「（解析值 预警=3000.0 风险=5000.0）」这类面向开发者的括号内容。
         */
        String thresholdPhrase,
        String ruleStatus,
        String ruleId,
        String reason,
        String responsibilityDomain,
        String missingContract) {

    public InsightMetricCoverage {
        scope = scope == null ? Map.of() : Map.copyOf(scope);
    }

    public Map<String, Object> toMap() {
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        map.put("metricId", metricId);
        map.put("canonicalMetricId", canonicalMetricId);
        map.put("displayName", displayName);
        map.put("dimension", dimension);
        map.put("dimensionName", dimensionName);
        map.put("catalogStatus", catalogStatus);
        map.put("queryStatus", queryStatus);
        map.put("statistic", statistic);
        map.put("value", value);
        map.put("unit", unit);
        map.put("displayUnit", displayUnit);
        map.put("sampleSize", sampleSize);
        map.put("statisticWindow", statisticWindow);
        map.put("sliceCount", sliceCount);
        map.put("scope", scope);
        map.put("source", source);
        map.put("sourceUpdatedAt", sourceUpdatedAt == null ? null : sourceUpdatedAt.toString());
        map.put("ageSeconds", ageSeconds);
        map.put("latestPointAt", latestPointAt == null ? null : latestPointAt.toString());
        map.put("pointAgeSeconds", pointAgeSeconds);
        map.put("thresholdStatus", thresholdStatus);
        map.put("thresholdNote", thresholdNote);
        map.put("thresholdPhrase", thresholdPhrase);
        map.put("ruleStatus", ruleStatus);
        map.put("ruleId", ruleId);
        map.put("reason", reason);
        map.put("responsibilityDomain", responsibilityDomain);
        map.put("missingContract", missingContract);
        return map;
    }
}
