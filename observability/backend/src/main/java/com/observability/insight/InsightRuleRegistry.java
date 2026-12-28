package com.observability.insight;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricThresholdStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.observability.insight.InsightTabKey.ACCURACY;
import static com.observability.insight.InsightTabKey.AGENT_PERF;
import static com.observability.insight.InsightTabKey.DIAGNOSIS;
import static com.observability.insight.InsightTabKey.EXTERNAL_CALL;
import static com.observability.insight.InsightTabKey.FUNNEL;
import static com.observability.insight.InsightTabKey.SATISFACTION;
import static com.observability.insight.InsightTabKey.TOKEN_COST;

/**
 * 版本化规则表（设计 39 §4.2 / §6 P1）。
 *
 * ★ 分为两类：
 *   - **判定规则**（{@link InsightRule#judged}）：目录已给阈值（`thresholdOperator != NONE`），
 *     可产出当前异常候选。共 14 项，与目录实测一致。
 *   - **仅观测规则**（{@link InsightRule#observed}）：目录 `thresholdOperator=NONE`，
 *     **不可能**产出候选，只让 Tab 能列出指标并显示「已扫描、未定义自动判定」（§4.2）。
 *
 * ★ 阈值一律从运行时发布目录取（`MetricDescriptor.thresholdOperator/warningThreshold/
 *   riskThreshold`）。本表只补目录没有的：**最小样本门禁、低样本严重度上限、责任域、文案**。
 */
@Service
public class InsightRuleRegistry {

    /** 规则表版本：任何门禁/文案变更都必须推进此版本，快照据此失效重算。 */
    public static final String RULE_VERSION = "aiins-rules-2026-12-02.1";

    private final List<InsightRule> rules;
    private final Map<String, InsightRule> byMetricId;

    /**
     * ★ 生产构造器显式标注 `@Autowired`：本类有两个构造器（默认规则表 / 注入规则表）。
     *   缺注解时 Spring 会隐式回退到 public 无参构造器而"碰巧能启动"，
     *   一旦将来有人删掉这个无参构造器，就会复现 I-26 的整应用装配失败。
     *   显式声明可让「用哪个构造器」成为契约而非巧合。
     */
    @Autowired
    public InsightRuleRegistry() {
        this(defaultRules());
    }

    public InsightRuleRegistry(List<InsightRule> rules) {
        this.rules = List.copyOf(rules);
        Map<String, InsightRule> index = new LinkedHashMap<>();
        for (InsightRule rule : this.rules) {
            InsightRule previous = index.put(rule.metricId(), rule);
            if (previous != null) {
                throw new IllegalStateException("同一指标不允许两条规则：" + rule.metricId());
            }
        }
        this.byMetricId = java.util.Collections.unmodifiableMap(index);
    }

    public String version() {
        return RULE_VERSION;
    }

    public List<InsightRule> rules() {
        return rules;
    }

    public Optional<InsightRule> forMetric(String metricId) {
        return Optional.ofNullable(metricId == null ? null : byMetricId.get(metricId));
    }

    public List<InsightRule> forTab(InsightTabKey tab) {
        return rules.stream().filter(rule -> rule.belongsTo(tab)).toList();
    }

    /** 有目录阈值、可出自动判定的规则数。 */
    public long judgedCount() {
        return rules.stream().filter(rule -> !rule.observationOnly()).count();
    }

    public int size() {
        return rules.size();
    }

    private static List<InsightRule> defaultRules() {
        return List.of(
                // ---------------- 判定规则：目录已给阈值 ----------------
                InsightRule.judged("RULE-RUN-001-P95", "RUN-001", List.of(AGENT_PERF),
                        InsightEvidenceService.Statistic.P95, 20, "时延",
                        "客户端端到端响应耗时 P95 达 {value}{unit}，高于目录阈值（{threshold}）。",
                        "用户在 {scope} 切片下等待时间变长，超时与放弃概率上升。",
                        "按 {scope} 切片核对网关/模型耗时分解，确认是模型排队还是客户端链路。",
                        "平台工程/模型平台"),
                InsightRule.judged("RULE-RUN-003-P95", "RUN-003", List.of(AGENT_PERF),
                        InsightEvidenceService.Statistic.P95, 20, "时延",
                        "Agent 端到端耗时 P95 达 {value}{unit}，高于目录阈值（{threshold}）。",
                        "Agent 主链路变慢，直接影响会话完成率。",
                        "对比 RUN-001 判断慢在 Agent 内部还是客户端链路。",
                        "平台工程/模型平台"),
                InsightRule.judged("RULE-RUN-004-P95", "RUN-004", List.of(AGENT_PERF),
                        InsightEvidenceService.Statistic.P95, 20, "时延",
                        "模型首包耗时 P95 达 {value}{unit}，高于目录阈值（{threshold}）。",
                        "用户感知的「无响应」主要来自首包等待。",
                        "按 {scope} 切片核对模型侧排队与限流配置。",
                        "平台工程/模型平台"),
                InsightRule.judged("RULE-RUN-006-P95", "RUN-006", List.of(EXTERNAL_CALL),
                        InsightEvidenceService.Statistic.P95, 10, "时延",
                        "RAG 检索耗时 P95 达 {value}{unit}，高于目录阈值（{threshold}）。",
                        "检索成为回答链路瓶颈。",
                        "核对向量库连接池与检索超时配置。",
                        "模型平台/SRE"),
                InsightRule.judged("RULE-RUN-007-P95", "RUN-007", List.of(EXTERNAL_CALL),
                        InsightEvidenceService.Statistic.P95, 10, "时延",
                        "RAG 重排耗时 P95 达 {value}{unit}，高于目录阈值（{threshold}）。",
                        "重排阶段成为回答链路瓶颈。",
                        "核对重排服务并发与超时配置。",
                        "模型平台/SRE"),
                InsightRule.judged("RULE-RUN-008-P95", "RUN-008", List.of(EXTERNAL_CALL),
                        InsightEvidenceService.Statistic.P95, 10, "时延",
                        "RAG 检索总耗时 P95 达 {value}{unit}，高于目录阈值（{threshold}）。",
                        "检索链路耗时较高。",
                        "核对检索与重排各阶段耗时。",
                        "模型平台/SRE"),
                InsightRule.judged("RULE-REL-005-RATE", "REL-005", List.of(AGENT_PERF, EXTERNAL_CALL),
                        InsightEvidenceService.Statistic.WINDOW_RATE, 20, "错误率",
                        "服务异常报错率 {value}{unit}，高于目录阈值（{threshold}）。",
                        "错误请求直接转化为用户可见失败。",
                        "按 {scope} 切片核对错误码分布与上游健康。",
                        "平台工程/模型平台"),
                InsightRule.judged("RULE-REL-018-RATE", "REL-018", List.of(AGENT_PERF, EXTERNAL_CALL),
                        InsightEvidenceService.Statistic.WINDOW_RATE, 20, "错误率",
                        "模型调用错误率 {value}{unit}，高于目录阈值（{threshold}）。",
                        "模型侧失败会中断回答链路。",
                        "核对模型供应商状态与重试策略。",
                        "平台工程/模型平台"),
                InsightRule.judged("RULE-AGT-002-RATE", "AGT-002", List.of(AGENT_PERF),
                        InsightEvidenceService.Statistic.LAST_VALUE, 20, "质量",
                        "Agent 执行成功率 {value}{unit}，低于目录阈值（{threshold}）。",
                        "执行成功率下降意味着用户请求以失败或兜底结束。",
                        "抽取失败样本比对改写前后差异，定位模板或模型问题。",
                        "Agent平台/应用研发"),
                InsightRule.judged("RULE-QLT-011-RATE", "QLT-011", List.of(EXTERNAL_CALL),
                        InsightEvidenceService.Statistic.LAST_VALUE, 20, "检索质量",
                        "RAG 无有效检索结果占比 {value}{unit}，高于目录阈值（{threshold}）。",
                        "检索空结果会直接触发兜底或转人工。",
                        "核对知识库覆盖与召回配置；注意本指标不是准确率。",
                        "模型质量/知识工程/业务评估"),
                InsightRule.judged("RULE-QLT-023-RATE", "QLT-023", List.of(SATISFACTION),
                        InsightEvidenceService.Statistic.LAST_VALUE, 20, "反馈覆盖",
                        "有评价回答覆盖率 {value}{unit}，低于目录阈值（{threshold}）。",
                        "覆盖率过低时不得用少量评价外推整体满意度。",
                        "核对评价入口曝光与埋点上报。",
                        "产品运营/数据分析"),
                InsightRule.judged("RULE-QLT-027-RATE", "QLT-027", List.of(DIAGNOSIS, ACCURACY),
                        InsightEvidenceService.Statistic.LAST_VALUE, 20, "拒答",
                        "兜底拒答触发率 {value}{unit}，高于目录阈值（{threshold}）。",
                        "拒答直接表现为用户体验失败。",
                        "按 {scope} 切片核对拒答样本与安全策略命中。",
                        "模型质量/知识工程/业务评估"),
                InsightRule.judged("RULE-BUS-012-RATE", "BUS-012", List.of(FUNNEL),
                        InsightEvidenceService.Statistic.LAST_VALUE, 20, "转化",
                        "业务跳转转化率 {value}{unit}，低于目录阈值（{threshold}）。",
                        "跳转失败会截断业务漏斗。",
                        "核对跳转目标可用性与参数拼装。",
                        "业务运营/交易系统"),
                InsightRule.judged("RULE-BUS-017-RATE", "BUS-017", List.of(FUNNEL),
                        InsightEvidenceService.Statistic.LAST_VALUE, 20, "转化",
                        "搜索结果卡片点击率 {value}{unit}，低于目录阈值（{threshold}）。",
                        "结果卡点击不足会让后续办理阶段缺少入口。",
                        "核对结果卡展示条件与排序。",
                        "业务运营/交易系统"),

                // ---------------- 仅观测规则：目录无阈值，只做「已扫描」 ----------------
                // Wave-5: expose governed values without inventing threshold judgments.
                InsightRule.observed("RULE-AGT-016-OBS", "AGT-016", List.of(EXTERNAL_CALL), "Skill 调用", "Agent平台"),
                InsightRule.observed("RULE-AGT-017-OBS", "AGT-017", List.of(EXTERNAL_CALL), "Skill 耗时", "Agent平台"),
                InsightRule.observed("RULE-AGT-018-OBS", "AGT-018", List.of(EXTERNAL_CALL), "Skill 成功率", "Agent平台"),
                InsightRule.observed("RULE-AGT-019-OBS", "AGT-019", List.of(EXTERNAL_CALL), "Skill 加载失败率", "Agent平台"),
                InsightRule.observed("RULE-AGT-020-OBS", "AGT-020", List.of(EXTERNAL_CALL), "工具调用", "Agent平台"),
                InsightRule.observed("RULE-REL-003-OBS", "REL-003", List.of(AGENT_PERF, EXTERNAL_CALL), "请求成功率", "平台工程"),
                InsightRule.observed("RULE-REL-006-OBS", "REL-006", List.of(AGENT_PERF, EXTERNAL_CALL), "业务结局", "平台工程"),
                InsightRule.observed("RULE-REL-015-OBS", "REL-015", List.of(EXTERNAL_CALL), "依赖耗时", "平台工程"),
                InsightRule.observed("RULE-QLT-024-OBS", "QLT-024", List.of(ACCURACY), "意图路由线索", "模型质量"),
                InsightRule.observed("RULE-BUS-019-OBS", "BUS-019", List.of(EXTERNAL_CALL, ACCURACY), "检索质量", "模型质量/知识工程"),
                InsightRule.observed("RULE-RUN-002-OBS", "RUN-002", List.of(AGENT_PERF),
                        "时延", "平台工程/模型平台"),
                InsightRule.observed("RULE-RUN-005-OBS", "RUN-005", List.of(AGENT_PERF),
                        "时延", "平台工程/模型平台"),
                InsightRule.observed("RULE-RUN-017-OBS", "RUN-017", List.of(AGENT_PERF),
                        InsightEvidenceService.Statistic.WINDOW_MAX,
                        "并发", "平台工程/模型平台"),
                InsightRule.observed("RULE-AGT-001-OBS", "AGT-001", List.of(AGENT_PERF),
                        InsightEvidenceService.Statistic.WINDOW_SUM,
                        "调用量", "Agent平台/应用研发"),
                InsightRule.observed("RULE-RUN-011-OBS", "RUN-011", List.of(TOKEN_COST, AGENT_PERF),
                        "Token 用量", "平台工程/模型平台"),
                InsightRule.observed("RULE-RUN-012-OBS", "RUN-012", List.of(TOKEN_COST, AGENT_PERF),
                        "Token 用量", "平台工程/模型平台"),
                InsightRule.observed("RULE-RUN-014-OBS", "RUN-014", List.of(TOKEN_COST),
                        "Token 用量", "平台工程/模型平台"),
                InsightRule.observed("RULE-RUN-024-OBS", "RUN-024", List.of(TOKEN_COST),
                        "Token 效率", "平台工程/模型平台"),
                InsightRule.observed("RULE-REL-016-OBS", "REL-016", List.of(AGENT_PERF, EXTERNAL_CALL),
                        InsightEvidenceService.Statistic.WINDOW_SUM,
                        "调用量", "平台工程/SRE"),
                InsightRule.observed("RULE-QLT-021-OBS", "QLT-021", List.of(SATISFACTION),
                        "用户反馈（代理信号，非准确率）", "产品运营/数据分析"),
                InsightRule.observed("RULE-QLT-022-OBS", "QLT-022", List.of(SATISFACTION),
                        "用户反馈（代理信号，非准确率）", "产品运营/数据分析"),
                InsightRule.observed("RULE-QLT-031-OBS", "QLT-031", List.of(SATISFACTION),
                        "用户反馈（已评价回答点赞占比）", "产品运营/数据分析"),
                InsightRule.observed("RULE-BUS-001-OBS", "BUS-001", List.of(SATISFACTION),
                        "转人工", "业务运营/Agent平台"),
                InsightRule.observed("RULE-BUS-002-OBS", "BUS-002", List.of(SATISFACTION),
                        "内部业务结果", "业务运营/交易系统"),
                InsightRule.observed("RULE-BUS-003-OBS", "BUS-003", List.of(DIAGNOSIS, SATISFACTION),
                        "兜底率", "业务运营/Agent平台"),
                InsightRule.observed("RULE-BUS-007-OBS", "BUS-007", List.of(FUNNEL),
                        "用户侧激活", "产品运营/业务分析"),
                InsightRule.observed("RULE-BUS-008-OBS", "BUS-008", List.of(FUNNEL),
                        "用户侧激活", "产品运营/业务分析"),
                InsightRule.observed("RULE-BUS-009-OBS", "BUS-009", List.of(FUNNEL),
                        "业务引导", "业务运营/交易系统"),
                InsightRule.observed("RULE-USG-006-OBS", "USG-006", List.of(FUNNEL),
                        "用户侧完成", "产品运营/数据分析"),
                InsightRule.observed("RULE-USG-014-OBS", "USG-014", List.of(FUNNEL),
                        "用户侧完成", "产品运营/数据分析"),
                InsightRule.observed("RULE-USG-015-OBS", "USG-015", List.of(FUNNEL, DIAGNOSIS),
                        "会话中断", "产品运营/数据分析"));
    }

    // ---------------------------------------------------------------- 阈值

    /**
     * 目录阈值字符串 → 与**受治理数值同量纲**的阈值。
     *
     * ★ 这是「0–1 比率被重复乘 100」的唯一防线：
     *   REL-005 目录写 `1%`、`unit=1`（受治理数值是分数 0.012）⇒ 阈值必须解析为 0.01，
     *   而不是 1.0。若写成「先把值乘 100 再比」，同页就会出现 1.2% 与 120% 两种口径。
     *
     * @param raw  目录 `warningThreshold` / `riskThreshold` 原文
     * @param unit 目录 `unit`（`1` 表示无量纲分数，`%` 表示已是百分数）
     * @return 解析后的阈值；无法解析或为空时返回 null（**不得默认按 0 处理**）
     */
    public static Double resolveThreshold(String raw, String unit) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        boolean percentLiteral = text.endsWith("%");
        if (percentLiteral) {
            text = text.substring(0, text.length() - 1).trim();
        }
        double parsed;
        try {
            parsed = Double.parseDouble(text);
        } catch (NumberFormatException exception) {
            return null;
        }
        if (!Double.isFinite(parsed)) {
            return null;
        }
        if (percentLiteral && !"%".equals(unit)) {
            // 目录用百分号表达，但受治理数值是分数 ⇒ 阈值同样降到分数
            return parsed / 100.0D;
        }
        return parsed;
    }

    /** 按目录算子判定单个切片值。无算子或无阈值 ⇒ {@code UNKNOWN}（不猜、不默认 0）。 */
    public static MetricThresholdStatus evaluate(
            BackendMetricCatalog.ThresholdOperator operator,
            Double value,
            Double warning,
            Double risk) {
        if (operator == null || operator == BackendMetricCatalog.ThresholdOperator.NONE
                || value == null || !Double.isFinite(value)) {
            return MetricThresholdStatus.UNKNOWN;
        }
        return switch (operator) {
            case LTE -> value > thresholdOr(risk, Double.POSITIVE_INFINITY)
                    ? MetricThresholdStatus.RISK
                    : (value > thresholdOr(warning, Double.POSITIVE_INFINITY)
                    ? MetricThresholdStatus.WARN : MetricThresholdStatus.OK);
            case LT -> value >= thresholdOr(risk, Double.POSITIVE_INFINITY)
                    ? MetricThresholdStatus.RISK
                    : (value >= thresholdOr(warning, Double.POSITIVE_INFINITY)
                    ? MetricThresholdStatus.WARN : MetricThresholdStatus.OK);
            case GTE -> value < thresholdOr(risk, Double.NEGATIVE_INFINITY)
                    ? MetricThresholdStatus.RISK
                    : (value < thresholdOr(warning, Double.NEGATIVE_INFINITY)
                    ? MetricThresholdStatus.WARN : MetricThresholdStatus.OK);
            case GT -> value <= thresholdOr(risk, Double.NEGATIVE_INFINITY)
                    ? MetricThresholdStatus.RISK
                    : (value <= thresholdOr(warning, Double.NEGATIVE_INFINITY)
                    ? MetricThresholdStatus.WARN : MetricThresholdStatus.OK);
            default -> MetricThresholdStatus.UNKNOWN;
        };
    }

    private static double thresholdOr(Double threshold, double absent) {
        return threshold == null || !Double.isFinite(threshold) ? absent : threshold;
    }

    /** 把更严重的状态聚合成整行状态（RISK > WARN > OK > UNKNOWN）。 */
    public static MetricThresholdStatus worst(MetricThresholdStatus left, MetricThresholdStatus right) {
        return rankOf(left) >= rankOf(right) ? left : right;
    }

    /** 严重度排序值：供「取最差切片」比较使用（RISK=3 > WARN=2 > OK=1 > UNKNOWN=0）。 */
    public static int rankOf(MetricThresholdStatus status) {
        if (status == null) {
            return -1;
        }
        return switch (status) {
            case RISK -> 3;
            case WARN -> 2;
            case OK -> 1;
            case UNKNOWN -> 0;
        };
    }
}
