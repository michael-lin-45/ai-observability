package com.observability.display;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.BackendMetricCatalog.ImplementationStatus;

import java.util.ArrayList;
import java.util.List;

import static com.observability.display.DisplayConfigDocument.CardSpec;
import static com.observability.display.DisplayConfigDocument.DashboardSpec;
import static com.observability.display.DisplayConfigDocument.ExprSpec;
import static com.observability.display.DisplayConfigDocument.MonitorSpec;
import static com.observability.display.DisplayConfigDocument.ZoneSpec;

/** Default cockpit slots and monitor hide list. Catalog WAITING_* start hidden. */
public final class DefaultDisplayConfigFactory {

    private DefaultDisplayConfigFactory() {}

    public static DisplayConfigDocument create(BackendMetricCatalog catalog) {
        List<String> hidden = catalog.listCatalog().stream()
                .filter(entry -> entry.status() != ImplementationStatus.AVAILABLE
                        && entry.status() != ImplementationStatus.PROXY
                        && entry.status() != ImplementationStatus.ALIAS)
                .map(BackendMetricCatalog.MetricCatalogEntry::metricId)
                .toList();
        return new DisplayConfigDocument(1, 1, new DashboardSpec(zones()), new MonitorSpec(hidden));
    }

    private static List<ZoneSpec> zones() {
        List<ZoneSpec> zones = new ArrayList<>();
        zones.add(new ZoneSpec("diagnosis", "diagnosis", "诊断摘要", null, "#1677ff", List.of(
                card("diag-perf", "性能瓶颈", "#ff4d4f", "P95(RUN-003)", "首个可见内容 P95",
                        List.of(expr("P50(RUN-003)", "P50"))),
                card("diag-depth", "交互深度", "#faad14", "USG-003", "提问次数",
                        List.of(expr("USG-017", "人均提问"), expr("BUS-001", "转人工会话"))),
                card("diag-token", "Token成本", "#722ed1", "RUN-024", "单轮均耗 Token",
                        List.of(expr("RUN-014", "周期总量"))),
                card("diag-sat", "用户反馈", "#52c41a", "QLT-023", "有评价回答覆盖率",
                        List.of(expr("QLT-021", "点赞回答数"), expr("QLT-022", "点踩回答数")))
        )));
        zones.add(new ZoneSpec("A", "kpi", "系统健康", "A", "#1677ff", List.of(
                card("a-dau", "访问用户量", null, "USG-001", "UV",
                        List.of(expr("USG-003", "提问次数"))),
                card("a-load", "请求负载", null, "REL-016", "接口总请求量",
                        List.of(expr("REL-001", "峰值 TPS"))),
                card("a-health", "运行健康", null, "REL-005", "服务异常报错率",
                        List.of(expr("AGT-002", "Agent 执行成功率")))
        )));
        zones.add(new ZoneSpec("B", "kpi", "AI 性能", "B", "#722ed1", List.of(
                card("b-token", "Token 消耗", null, "RUN-011 + RUN-012", "输入+输出",
                        List.of(expr("RUN-011", "输入"), expr("RUN-012", "输出"))),
                card("b-first", "首个可见内容", null, "P95(RUN-003)", "P95",
                        List.of(expr("P50(RUN-003)", "P50"), expr("P99(RUN-003)", "P99"))),
                card("b-ttft", "模型 TTFT", null, "P95(RUN-004)", "P95",
                        List.of(expr("P50(RUN-004)", "P50"), expr("P99(RUN-004)", "P99")))
        )));
        zones.add(new ZoneSpec("C", "kpi", "语义质量", "C", "#52c41a", List.of(
                card("c-feedback", "用户反馈", null, "QLT-023", "有评价回答覆盖率",
                        List.of(expr("QLT-021", "点赞回答数"), expr("QLT-022", "点踩回答数"))),
                card("c-empty-rag", "检索空结果", null, "QLT-011", "无有效检索结果占比",
                        List.of())
        )));
        zones.add(new ZoneSpec("D", "kpi", "业务效果", "D", "#d48806", List.of(
                card("d-complete", "业务跳转转化率", null, "BUS-012", "成功办理 / 办理启动",
                        List.of()),
                card("d-guide", "业务引导办理", null, "BUS-018", "办理启动次数",
                        List.of(expr("BUS-017", "卡片点击率"), expr("BUS-009", "启动用户数"))),
                card("d-handoff", "转人工", null, "BUS-001", "主动转人工会话", List.of())
        )));
        zones.add(new ZoneSpec("E", "kpi", "知识检索", "E", "#08979c", List.of(
                card("e-vec", "向量检索耗时", null, "RUN-006", null, List.of()),
                card("e-rerank", "Rerank 耗时", null, "RUN-007", null, List.of())
        )));
        return List.copyOf(zones);
    }

    private static CardSpec card(
            String id, String title, String color, String primaryExpr, String primaryLabel, List<ExprSpec> secondary) {
        return new CardSpec(id, title, color, expr(primaryExpr, primaryLabel), secondary);
    }

    private static ExprSpec expr(String expr, String label) {
        return new ExprSpec(expr, label);
    }
}
