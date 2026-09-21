package com.observability.insight;

/**
 * 快照覆盖行上的**规则状态**（设计 39 §4.1 的 `ruleStatus`）。
 *
 * ★ 与 `MetricDataStatus` 分开是有意的：
 *   - `MetricDataStatus`（FRESH/STALE/NO_DATA/WAITING_*）回答「**数据**怎么样」；
 *   - `InsightRuleStatus` 回答「**判定**能不能做」。
 *   二者混用会重现「有值就当健康」和「STALE 当当前异常」两类误报。
 */
public enum InsightRuleStatus {

    /** 有版本化规则且本次样本达标，可产出当前结论。 */
    DEFINED,

    /** 已扫描、有值，但无目录阈值也无版本化规则 ⇒ 不得标健康，只保留监控入口。 */
    SCANNED_UNDEFINED,

    /** 目录等待态（WAITING_SOURCE / WAITING_EVALUATION / WAITING_EXTERNAL），未发源查询。 */
    WAITING,

    /** 查询成功但无观测点。 */
    NO_DATA,

    /** 样本数低于版本化规则门禁 ⇒ 保留观测值，但严重度已被 cap 降级。 */
    SAMPLE_BELOW_MINIMUM,

    /** 最新点在新鲜度 SLA 之外 ⇒ 只作历史参考，不得产出当前结论。 */
    STALE_REFERENCE_ONLY,

    /** 源查询失败（逐项隔离后仍返回覆盖行，不用成功数冒充覆盖率）。 */
    UNAVAILABLE
}
