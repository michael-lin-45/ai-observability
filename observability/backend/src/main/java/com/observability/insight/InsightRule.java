package com.observability.insight;

import java.util.List;

/**
 * 版本化判定规则（设计 39 §4.2）。
 *
 * ★ 为什么需要单独一层：目录里 **96 项 `minimumSampleCount` 全部为空**（含 44 项 AVAILABLE），
 *   而 `MetricsQueryService.applyThreshold` 只在 `FRESH` 且「最新时刻恰好一个值」时才求值 ——
 *   实测 44 项 AVAILABLE 的 `thresholdStatus` **全部 `UNKNOWN`**（I-22）。
 *   因此严重度判定不能依赖查询面返回的阈值状态，必须由本层：
 *     1) 按**切片**评估目录阈值（而不是把多维 max 当总量）；
 *     2) 用**版本化最小样本门禁**决定能否升级到 HIGH；
 *     3) 对 STALE 一律只出历史参考。
 *
 * ★ `tabs` 是**多值**：同一个受治理指标会同时服务多个 Tab
 *   （QLT-011 既属「外部调用」也属「准确率分析的代理信号」；
 *   USG-015 既属「业务转化漏斗」也属「诊断候选池」）。
 *   若强行单 Tab，就必须靠人为取舍把指标从某个 Tab 摘掉 —— 那才是真正的口径扭曲。
 *
 * 阈值本身仍以目录为唯一真值源；本层只补「样本门禁 / 严重度上限 / 责任域 / 复核条件 / 文案」。
 *
 * ★ `reviewWindows`（P3 新增）：关闭一条命中所要求的「连续不越阈窗口数」。
 *   它是一个**策略数字**，因此必须与阈值、样本门禁一样**版本化在本层**，
 *   不能在页面侧硬编码 —— 否则同一条命中在不同页面上会给出不同的关闭条件。
 */
public record InsightRule(
        String ruleId,
        String metricId,
        List<InsightTabKey> tabs,
        InsightEvidenceService.Statistic statistic,
        int minimumSampleCount,
        InsightSeverity capWhenSampleLow,
        String category,
        String conclusionTemplate,
        String impactTemplate,
        String actionTemplate,
        String ownerDomain,
        boolean observationOnly,
        int reviewWindows) {

    /** 关闭命中前要求「连续不越阈」的窗口数缺省值：至少跨过一个完整窗口，避免边界抖动即关闭。 */
    public static final int DEFAULT_REVIEW_WINDOWS = 2;

    /** 有目录阈值、可出自动判定的规则。 */
    public static InsightRule judged(
            String ruleId,
            String metricId,
            List<InsightTabKey> tabs,
            InsightEvidenceService.Statistic statistic,
            int minimumSampleCount,
            String category,
            String conclusionTemplate,
            String impactTemplate,
            String actionTemplate,
            String ownerDomain) {
        return new InsightRule(ruleId, metricId, tabs, statistic, minimumSampleCount,
                InsightSeverity.MEDIUM, category,
                conclusionTemplate, impactTemplate, actionTemplate, ownerDomain, false,
                DEFAULT_REVIEW_WINDOWS);
    }

    /**
     * 仅观测规则：目录 `thresholdOperator=NONE`，因此**不可能**产出候选，
     * 只用于让对应 Tab 能列出该指标并显示「已扫描、未定义自动判定」（§4.2）。
     */
    public static InsightRule observed(
            String ruleId,
            String metricId,
            List<InsightTabKey> tabs,
            String category,
            String ownerDomain) {
        return observed(ruleId, metricId, tabs, InsightEvidenceService.Statistic.LAST_VALUE, category, ownerDomain);
    }

    public static InsightRule observed(
            String ruleId,
            String metricId,
            List<InsightTabKey> tabs,
            InsightEvidenceService.Statistic statistic,
            String category,
            String ownerDomain) {
        return new InsightRule(ruleId, metricId, tabs,
                statistic, 20,
                InsightSeverity.MEDIUM, category,
                "{metricId} 当前值 {value}{unit}（该指标已扫描，未定义自动判定阈值）。",
                "影响待目录补齐 target/threshold 后再判定。",
                "先在指标字典补齐该指标的 SLO 阈值，再纳入自动判定。",
                ownerDomain, true, DEFAULT_REVIEW_WINDOWS);
    }

    public InsightRule {
        if (ruleId == null || ruleId.isBlank()) {
            throw new IllegalArgumentException("规则 ID 不能为空");
        }
        if (metricId == null || metricId.isBlank()) {
            throw new IllegalArgumentException("规则必须绑定目录稳定 ID");
        }
        if (tabs == null || tabs.isEmpty()) {
            throw new IllegalArgumentException("规则必须至少归属一个 Tab");
        }
        tabs = List.copyOf(tabs);
        if (statistic == null) {
            throw new IllegalArgumentException("规则必须声明统计量");
        }
        if (minimumSampleCount < 0) {
            throw new IllegalArgumentException("最小样本数不得为负");
        }
        if (capWhenSampleLow == null) {
            capWhenSampleLow = InsightSeverity.MEDIUM;
        }
        category = category == null ? "未分类" : category;
        ownerDomain = ownerDomain == null ? "" : ownerDomain;
        if (reviewWindows <= 0) {
            reviewWindows = DEFAULT_REVIEW_WINDOWS;
        }
    }

    /** 主 Tab：仅用于给候选洞察标注一个默认落点，不代表该指标只属于这一个 Tab。 */
    public InsightTabKey primaryTab() {
        return tabs.get(0);
    }

    /** 低样本时允许的最高严重度：默认 MEDIUM，即「小样本不得自动升 HIGH」。 */
    public InsightSeverity lowSampleCap() {
        return capWhenSampleLow;
    }

    public boolean belongsTo(InsightTabKey tab) {
        return tabs.contains(tab);
    }
}
