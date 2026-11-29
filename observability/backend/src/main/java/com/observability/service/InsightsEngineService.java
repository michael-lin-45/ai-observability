package com.observability.service;

import com.observability.dto.SlowSessionBlock;
import com.observability.dto.UnsatisfiedBlock;
import com.observability.insight.InsightEvidence;
import com.observability.insight.InsightEvidenceService;
import com.observability.insight.InsightMetricValue;
import com.observability.insight.InsightScopeContext;
import com.observability.metrics.MetricDataStatus;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 洞察引擎（T-A，核心新开发）+ 三层边界治理（T-L）。
 *
 * <p>设计约束（§3.3②）：本服务为<b>只读</b>引擎，构造器只注入只读 Repository / Service
 * （SpanRepository、SessionRepository、SessionTurnRepository、MetricsAggRepository、AIInsightsService、
 * RedisMetricsService、MetricsQueryService），<b>绝不注入</b>任何可写组件（GraphExecutionEngine / DomainService 等），
 * 编译期即杜绝误调用写操作。
 *
 * <p>每个洞察输出卡均显式标注边界（§3.3③）：
 * <ul>
 *   <li>L1 = 确定性聚合（bottlenecks / conversion），confidence 恒为 null；</li>
 *   <li>L2 = 模糊 AI 推断（root-cause / unsatisfied / actions），confidence ∈ [0,1]；</li>
 *   <li>L3 = 写操作仅审计（本轮不暴露 L3 写动作，审计表已建，未接业务）。</li>
 * </ul>
 */
@Slf4j
@Service
public class InsightsEngineService {

    private final MetricsAggRepository metricsAggRepository;
    private final SpanRepository spanRepository;
    private final SessionRepository sessionRepository;
    private final SessionTurnRepository sessionTurnRepository;
    private final AIInsightsService aiInsightsService;
    private final RedisMetricsService redisMetricsService;
    private final MetricsQueryService metricsQueryService;
    private InsightEvidenceService insightEvidenceService;

    /** T-L：只读闸门。true = 禁止任何写操作（L3 动作仅审计不落地）。 */
    @Value("${insights.readonly:true}")
    private boolean readOnly;

    /**
     * 洞察报告缓存（TTL 300s），refresh 时强制重算。
     *
     * ★ B1-R03：按**范围段**（scopeFingerprint@authorizationVersion）键控 ——
     *   原单例缓存会把 A 范围的报告原样发给 B（跨用户泄漏），且 A 的 refresh
     *   会清掉 B 的缓存。范围键控后两件事都结构性消失。
     */
    private static final long CACHE_TTL_MS = 300_000;

    private static final class ReportEntry {
        final Map<String, Object> report;
        final Instant cachedAt;
        ReportEntry(Map<String, Object> report, Instant cachedAt) {
            this.report = report;
            this.cachedAt = cachedAt;
        }
    }

    private final java.util.concurrent.ConcurrentHashMap<String, ReportEntry> reportCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    public InsightsEngineService(MetricsAggRepository metricsAggRepository,
                                 SpanRepository spanRepository,
                                 SessionRepository sessionRepository,
                                 SessionTurnRepository sessionTurnRepository,
                                 AIInsightsService aiInsightsService,
                                 RedisMetricsService redisMetricsService,
                                 MetricsQueryService metricsQueryService) {
        this.metricsAggRepository = metricsAggRepository;
        this.spanRepository = spanRepository;
        this.sessionRepository = sessionRepository;
        this.sessionTurnRepository = sessionTurnRepository;
        this.aiInsightsService = aiInsightsService;
        this.redisMetricsService = redisMetricsService;
        this.metricsQueryService = metricsQueryService;
    }

    /** Optional setter keeps existing pure unit-test construction stable while Spring wires provenance. */
    @Autowired(required = false)
    public void configureInsightEvidence(InsightEvidenceService insightEvidenceService) {
        this.insightEvidenceService = insightEvidenceService;
    }

    // ==================== 6 个 REST API ====================

    /** GET /api/v1/ai/insights-report — 聚合报告（带缓存，TTL 300s；缓存按范围段隔离）。 */
    public Map<String, Object> generateReport(InsightScopeContext scope) {
        assertReadOnly();
        String segment = scope.scopeSegment();
        ReportEntry cached = reportCache.get(segment);
        if (cached != null
                && Duration.between(cached.cachedAt, Instant.now()).toMillis() < CACHE_TTL_MS) {
            return cached.report;
        }
        Map<String, Object> report = computeReport(scope);
        reportCache.put(segment, new ReportEntry(report, Instant.now()));
        return report;
    }

    /** POST /api/v1/ai/insights/refresh — 只清**当前范围**的缓存并重算，他域缓存不受影响。 */
    public Map<String, Object> refresh(InsightScopeContext scope) {
        assertReadOnly();
        reportCache.remove(scope.scopeSegment());
        Map<String, Object> report = computeReport(scope);
        reportCache.put(scope.scopeSegment(), new ReportEntry(report, Instant.now()));
        return report;
    }

    private Map<String, Object> computeReport(InsightScopeContext scope) {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("generatedAt", Instant.now().toString());
        report.put("boundary", "L1");
        // B1-R03：报告信封自带范围元数据，调用方可核对我看到的确实是自己的范围
        report.put("appliedSystems", List.copyOf(scope.appliedSystems()));
        report.put("scopeKind", scope.scopeKind());
        report.put("scopeFingerprint", scope.scopeFingerprint());
        report.put("authorizationVersion", scope.authorizationVersion());

        SlowSessionBlock slowBlock = slowSessionSummaries(scope);
        UnsatisfiedBlock unsatBlock = clusterUnsatisfied(scope);

        report.put("bottlenecks", analyzePerformance(scope));
        report.put("qualityIssues", analyzePerformance(scope));
        report.put("conversionGaps", List.of(analyzeConversion(scope)));
        report.put("slowSessions", slowBlock);
        report.put("unsatisfied", unsatBlock);
        // B4 触发标志：前端「智能诊断」TAB 据此高亮告警卡
        report.put("slowSessionsTriggered", slowBlock.isTriggered());
        report.put("unsatisfiedTriggered", unsatBlock.isTriggered());
        report.put("actions", suggestActions(scope));
        report.put("summary", buildSummary(report));
        return report;
    }

    /** GET /api/v1/ai/insights/bottlenecks — L1 确定性聚合（授权范围内）。 */
    public List<Map<String, Object>> analyzePerformance(InsightScopeContext scope) {
        Instant to = Instant.now();
        Instant from = to.minus(Duration.ofHours(6));
        List<Map<String, Object>> result = new ArrayList<>();

        InsightMetricValue latency = queryEvidence(
                "RUN-001", from, to, InsightEvidenceService.Statistic.P95, scope);
        result.add(metricInsightCard(
                "insight-performance-p95", "RUN-001", "PERFORMANCE",
                "P95 端到端时延", "latency_p95_6h", "ms", latency,
                "近 6h P95 端到端时延", "响应变慢会影响用户体验与业务完成率",
                "结合慢会话和 Graph Span 证据人工定位瓶颈"));

        InsightMetricValue intentAccuracy = queryEvidence(
                "QLT-025", from, to, InsightEvidenceService.Statistic.LAST_VALUE, scope);
        result.add(metricInsightCard(
                "insight-intent-accuracy-text", "QLT-025", "ACCURACY",
                "文本场景意图识别准确率", "intent_accuracy", "%", intentAccuracy,
                "待外部评测系统提供裁判 LLM 或人工标注结果",
                "数据源未接入前不能判断真实意图准确率",
                "接入 EvaluationLabelEvent 后再启用趋势与告警"));

        InsightMetricValue businessCompletion = queryEvidence(
                "BUS-020", from, to, InsightEvidenceService.Statistic.LAST_VALUE, scope);
        result.add(metricInsightCard(
                "insight-business-completion", "BUS-020", "CONVERSION",
                "Agent 业务办结率", "business_success_rate", "%", businessCompletion,
                "待外部交易/业务系统提供办结事实",
                "缺少业务闭环证据时不能把内部 Graph 完成信号当作真实办结率",
                "接入 ExternalBusinessEventAdapter 并完成归因口径核验"));

        return List.copyOf(result);
    }

    /**
     * GET /api/v1/ai/insights/root-cause/{sessionId} — L2 模糊根因（Top3 独占时间）。
     *
     * <p>B1-R03：轮次与 span 都按授权范围读；他域 sessionId 与「不存在」同形
     * （空候选卡），不通过差异泄露他域会话是否存在。</p>
     */
    public Map<String, Object> analyzeSlowSession(String sessionId, InsightScopeContext scope) {
        Map<String, Object> result = boundaryCard("L2", 0.75, false);
        result.put("sessionId", sessionId);

        List<Map<String, Object>> candidates = new ArrayList<>();
        List<SessionTurn> turns = sessionTurnRepository
                .findBySessionIdAndSystemKeyInOrderByTurnNumberAsc(sessionId, scope.appliedSystems());
        Set<String> traceIds = new LinkedHashSet<>();
        for (var t : turns) {
            if (t.getTraceId() != null && !t.getTraceId().isBlank()) traceIds.add(t.getTraceId());
        }
        if (traceIds.isEmpty()) {
            traceIds.add(sessionId); // 兜底：以 sessionId 作为 traceId 试探
        }

        List<SpanEntity> spans = spanRepository
                .findByTraceIdInAndSystemKeyIn(new ArrayList<>(traceIds), scope.appliedSystems());
        Map<String, Long> exclusive = computeExclusiveTime(spans);
        exclusive.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(3)
                .forEach(e -> {
                    Map<String, Object> c = boundaryCard("L2", 0.7, false);
                    c.put("spanName", e.getKey());
                    c.put("exclusiveTimeMs", e.getValue());
                    c.put("hypothesis", hypothesisFor(e.getKey()));
                    candidates.add(c);
                });

        if (candidates.isEmpty()) {
            Map<String, Object> c = boundaryCard("L2", 0.5, false);
            c.put("spanName", "<unknown>");
            c.put("exclusiveTimeMs", 0L);
            c.put("hypothesis", "无可解析的 trace span，建议检查链路追踪埋点是否上报到 Collector");
            candidates.add(c);
        }
        result.put("rootCauseCandidates", candidates);
        return result;
    }

    /** GET /api/v1/ai/insights/unsatisfied — L2 不满意会话共性聚类（触发块；授权范围内）。 */
    public UnsatisfiedBlock clusterUnsatisfied(InsightScopeContext scope) {
        Instant from = Instant.now().minusSeconds(7 * 86400);
        Instant to = Instant.now();
        long total = sessionRepository.countBySystemKeyInAndStartTimeBetween(scope.appliedSystems(), from, to);
        Page<Session> neg = sessionRepository.findScopedBySatisfactionRating(
                "unsatisfied", scope.appliedSystems(), from, to, PageRequest.of(0, 50));
        long unsat = neg.getTotalElements();
        double rate = total > 0 ? round2(unsat * 100.0 / total) : 0.0;
        // 不满意率 > 10% 触发告警
        boolean triggered = total > 0 && rate > 10.0;

        List<UnsatisfiedBlock.UnsatisfiedCluster> clusters = new ArrayList<>();
        if (!neg.getContent().isEmpty()) {
            Map<String, List<Session>> groups = new LinkedHashMap<>();
            for (var s : neg.getContent()) {
                String flow = s.getIntentFlow();
                String key = flow != null ? flow.split("\\s*→\\s*")[0] : "UNKNOWN";
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(s);
            }
            for (var e : groups.entrySet()) {
                UnsatisfiedBlock.UnsatisfiedCluster c = UnsatisfiedBlock.UnsatisfiedCluster.builder()
                        .dimension(e.getKey())
                        .count(e.getValue().size())
                        .examples(e.getValue().stream().map(Session::getSessionId).limit(5).toList())
                        .commonPattern("不满意会话多集中于「" + e.getKey() + "」意图，建议优化该领域话术与工具调用")
                        .build();
                clusters.add(c);
            }
        }

        return UnsatisfiedBlock.builder()
                .triggered(triggered)
                .rate(rate)
                .total(total)
                .unsatisfied(unsat)
                .clusters(clusters)
                .build();
    }

    /**
     * GET /api/v1/ai/insights/conversion — L1 确定性漏斗。
     *
     * ★ AIINS-P0-05（设计 39 §2.4 / §5.1）：原实现有两个无源/错位阶段：
     *   1) 「意图识别成功」= Math.round(total * 0.92) —— 常数推算，无任何事件源；
     *   2) 「进入业务办理」「业务成功完成」都直接等于会话 completed，
     *      把内部会话状态冒充业务阶段。
     * 现只保留有真实事实的两个阶段（访问会话 → 会话完成（内部状态）），
     * 并显式声明阶段缺口与外部办结状态；缺源的部分不由后端或前端推算补数。
     */
    public Map<String, Object> analyzeConversion(InsightScopeContext scope) {
        Map<String, Object> result = boundaryCard("L1", null, false);
        Instant from = Instant.now().minusSeconds(7 * 86400);
        Instant to = Instant.now();
        long total = sessionRepository.countBySystemKeyInAndStartTimeBetween(scope.appliedSystems(), from, to);
        long completed = sessionRepository.findByStatusAndSystemKeyInAndStartTimeBetween(
                "completed", scope.appliedSystems(), from, to, PageRequest.of(0, 1)).getTotalElements();

        List<Map<String, Object>> stages = new ArrayList<>();
        stages.add(stage("访问会话", total));
        stages.add(stage("会话完成（内部状态）", completed));

        result.put("stages", stages);
        result.put("totalSessions", total);
        result.put("completedSessions", completed);
        result.put("conversionRate", total > 0 ? round2(completed * 100.0 / total) : 0.0);
        // 口径与缺口声明：两阶段同窗同 cohort；内部完成不等于外部业务办结
        result.put("cohortNote", "仅「访问会话」「会话完成（内部状态）」两阶段，"
                + "同窗 7 天会话 cohort；会话完成是内部状态，不是外部业务办结。");
        result.put("stageGaps", List.of(
                "意图识别成功：无受治理事件源，已删除按 total*0.92 推算的假阶段",
                "外部真实业务办结：BUS-020 = WAITING_EXTERNAL，不以会话 completed 冒充"));
        result.put("externalCompletionStatus", "WAITING_EXTERNAL");
        return result;
    }

    /** GET /api/v1/ai/insights/actions — L2 Top10 优先级建议（授权范围内） */
    public List<Map<String, Object>> suggestActions(InsightScopeContext scope) {
        List<Map<String, Object>> actions = new ArrayList<>();

        for (var b : analyzePerformance(scope)) {
            String cat = (String) b.get("category");
            if (!(b.get("value") instanceof Number numericValue)) {
                continue;
            }
            double val = numericValue.doubleValue();
            boolean abnormal = (cat.equals("PERFORMANCE") && val > 1000)
                    || (cat.equals("ACCURACY") && val < 90)
                    || (cat.equals("CONVERSION") && val < 80);
            if (!abnormal) continue;
            Map<String, Object> a = boundaryCard("L2", 0.7, false);
            a.put("id", "act-" + cat.toLowerCase());
            a.put("title", "优化「" + b.get("title") + "」");
            a.put("description", "监测到" + b.get("title") + "异常（" + b.get("detail") + "），建议人工复核并优化。");
            a.put("category", cat);
            a.put("priority", cat.equals("PERFORMANCE") ? 90 : 70);
            a.put("severity", cat.equals("PERFORMANCE") ? "HIGH" : "MED");
            copyProvenance(b, a);
            actions.add(a);
        }

        for (var u : clusterUnsatisfied(scope).getClusters()) {
            Map<String, Object> a = boundaryCard("L2", 0.6, false);
            a.put("id", "act-unsat-" + u.getDimension());
            a.put("title", "改善「" + u.getDimension() + "」不满意会话");
            a.put("description", u.getCommonPattern());
            a.put("category", "SATISFACTION");
            a.put("priority", 60);
            a.put("severity", "MED");
            actions.add(a);
        }

        // 兜底只表达数据就绪状态；缺少证据时不得宣称核心指标健康。
        if (actions.isEmpty()) {
            Map<String, Object> a = boundaryCard("L2", 0.5, false);
            Instant to = Instant.now();
            Instant from = to.minus(Duration.ofHours(6));
            InsightEvidence evidence = unavailableEvidence("DATA-READINESS", from, to);
            a.put("id", "act-data-readiness");
            a.put("insightId", "insight-data-readiness");
            a.put("title", "核对洞察数据源就绪状态");
            a.put("description", "当前证据不足以判断核心指标是否正常，请先核对指标与外部评测数据源。");
            a.put("conclusion", "证据不足，未生成业务健康结论");
            a.put("impact", "缺失数据可能造成误判");
            a.put("recommendedAction", "检查指标采集、评测和交易事件接入状态");
            a.put("category", "DATA_READINESS");
            a.put("priority", 10);
            a.put("severity", "LOW");
            a.put("window", windowMap(from, to));
            a.put("scope", Map.of("agent", "all"));
            a.put("evidence", evidence.toMap());
            a.put("generatorVersion", "deterministic-rules-v1");
            a.put("promptVersion", null);
            a.put("generatedAt", to.toString());
            actions.add(a);
        }

        actions.sort((x, y) -> Integer.compare((Integer) y.get("priority"), (Integer) x.get("priority")));
        if (actions.size() > 10) actions = actions.subList(0, 10);
        return actions;
    }

    // ==================== 辅助 ====================

    private SlowSessionBlock slowSessionSummaries(InsightScopeContext scope) {
        Instant from = Instant.now().minusSeconds(7 * 86400);
        Instant to = Instant.now();
        // 触发阈值：P90 时延 > 3s
        double thresholdSeconds = 3.0;

        List<SlowSessionBlock.SlowSessionRow> rows = new ArrayList<>();
        double p90 = 0.0;
        try {
            List<Session> sessions = sessionRepository.findScopedByTimeRange(scope.appliedSystems(), from, to)
                    .stream()
                    .filter(s -> s.getDurationSeconds() != null)
                    .sorted((a, b) -> Long.compare(
                            b.getDurationSeconds() != null ? b.getDurationSeconds() : 0,
                            a.getDurationSeconds() != null ? a.getDurationSeconds() : 0))
                    .toList();

            // P90 时延（基于近 7 天时长分布）
            List<Long> durations = sessions.stream()
                    .map(Session::getDurationSeconds)
                    .sorted()
                    .toList();
            if (!durations.isEmpty()) {
                int idx = Math.min(durations.size() - 1, (int) Math.ceil(0.9 * durations.size()) - 1);
                p90 = durations.get(Math.max(0, idx));
            }

            // Top5 最慢会话明细
            for (var s : sessions.stream().limit(5).toList()) {
                SlowSessionSummaryDetail detail = summarizeSlowSession(s, scope);
                rows.add(SlowSessionBlock.SlowSessionRow.builder()
                        .sessionId(s.getSessionId())
                        .systemKey(s.getSystemKey())
                        .durationSeconds(s.getDurationSeconds())
                        .turnCount(s.getTurnCount())
                        .intentFlow(s.getIntentFlow())
                        .rootCauseCategory(detail.rootCauseCategory())
                        .rootCause(detail.rootCause())
                        .mainAgent(detail.mainAgent())
                        .build());
            }
        } catch (Exception e) {
            log.debug("[Insights] slowSessionSummaries failed: {}", e.getMessage());
        }

        boolean triggered = p90 > thresholdSeconds && !rows.isEmpty();
        return SlowSessionBlock.builder()
                .triggered(triggered)
                .p90Seconds(round2(p90))
                .thresholdSeconds(thresholdSeconds)
                .rows(rows)
                .build();
    }

    private String buildSummary(Map<String, Object> report) {
        int bottlenecks = ((List<?>) report.get("bottlenecks")).size();
        int actions = ((List<?>) report.get("actions")).size();
        UnsatisfiedBlock unsatBlock = (UnsatisfiedBlock) report.get("unsatisfied");
        int unsat = unsatBlock != null && unsatBlock.getClusters() != null
                ? unsatBlock.getClusters().size() : 0;
        return String.format("洞察摘要：%d 类瓶颈、%d 条待办建议、%d 类不满意聚类。", bottlenecks, actions, unsat);
    }

    /** 计算 span 独占时间（自顶向下：自身时长 - 子 span 时长之和） */
    private Map<String, Long> computeExclusiveTime(List<SpanEntity> spans) {
        Map<String, SpanEntity> byId = new HashMap<>();
        for (var s : spans) byId.put(s.getSpanId(), s);
        Map<String, Long> childrenSum = new HashMap<>();
        for (var s : spans) {
            String parent = s.getParentSpanId();
            if (parent != null && byId.containsKey(parent)) {
                childrenSum.merge(parent, s.getDurationMs() != null ? s.getDurationMs() : 0L, Long::sum);
            }
        }
        Map<String, Long> exclusive = new LinkedHashMap<>();
        for (var s : spans) {
            long dur = s.getDurationMs() != null ? s.getDurationMs() : 0L;
            long child = childrenSum.getOrDefault(s.getSpanId(), 0L);
            exclusive.put(s.getOperationName() != null ? s.getOperationName() : s.getSpanId(), dur - child);
        }
        return exclusive;
    }

    private record SlowSessionSummaryDetail(String rootCauseCategory, String rootCause, String mainAgent) {}

    private SlowSessionSummaryDetail summarizeSlowSession(Session s, InsightScopeContext scope) {
        List<String> targetSystems = (s.getSystemKey() != null && !s.getSystemKey().isBlank())
                ? List.of(s.getSystemKey())
                : scope.appliedSystems();

        List<SessionTurn> turns = List.of();
        if (sessionTurnRepository != null && targetSystems != null && !targetSystems.isEmpty()) {
            List<SessionTurn> fetched = sessionTurnRepository
                    .findBySessionIdAndSystemKeyInOrderByTurnNumberAsc(s.getSessionId(), targetSystems);
            if (fetched != null) turns = fetched;
        }

        Set<String> traceIds = new LinkedHashSet<>();
        for (var t : turns) {
            if (t.getTraceId() != null && !t.getTraceId().isBlank()) traceIds.add(t.getTraceId());
        }
        if (traceIds.isEmpty() && s.getSessionId() != null && !s.getSessionId().isBlank()) {
            traceIds.add(s.getSessionId());
        }

        List<SpanEntity> spans = List.of();
        if (spanRepository != null && !traceIds.isEmpty() && targetSystems != null && !targetSystems.isEmpty()) {
            List<SpanEntity> fetched = spanRepository.findByTraceIdInAndSystemKeyIn(new ArrayList<>(traceIds), targetSystems);
            if (fetched != null) spans = fetched;
        }

        Map<String, Long> exclusive = computeExclusiveTime(spans);
        long llmMs = 0L;
        long toolMs = 0L;
        String topLlmSpan = null;
        long topLlmMs = -1L;
        String topToolSpan = null;
        long topToolMs = -1L;
        String topAnySpan = null;
        long topAnyMs = -1L;
        String mainAgent = null;

        for (SpanEntity sp : spans) {
            if (mainAgent == null) {
                mainAgent = extractAgentFromSpan(sp);
            }
        }
        if (mainAgent == null) {
            mainAgent = firstNonBlank(s.getProducer(), s.getSystemKey(), "—");
        }

        for (Map.Entry<String, Long> entry : exclusive.entrySet()) {
            String name = entry.getKey() != null ? entry.getKey() : "";
            long ms = entry.getValue() != null ? entry.getValue() : 0L;
            if (ms > topAnyMs) {
                topAnyMs = ms;
                topAnySpan = name;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (isLlmSpanName(lower)) {
                llmMs += ms;
                if (ms > topLlmMs) {
                    topLlmMs = ms;
                    topLlmSpan = name;
                }
            } else if (isToolOrExternalSpanName(lower)) {
                toolMs += ms;
                if (ms > topToolMs) {
                    topToolMs = ms;
                    topToolSpan = name;
                }
            }
        }

        int turnCount = Math.max(s.getTurnCount() != null ? s.getTurnCount() : 0, turns.size());
        String category;
        String rootCause;
        if (llmMs > 0 && llmMs >= toolMs) {
            category = "LLM 调用慢";
            rootCause = topLlmSpan + " (" + llmMs + "ms)";
        } else if (toolMs > 0) {
            category = "工具调用慢";
            rootCause = topToolSpan + " (" + toolMs + "ms)";
        } else if (turnCount >= 4) {
            category = "追问轮次多";
            rootCause = "多轮追问 (" + turnCount + " 轮)";
        } else if (topAnySpan != null && !topAnySpan.isBlank()) {
            category = "其他";
            rootCause = topAnySpan + (topAnyMs >= 0 ? " (" + topAnyMs + "ms)" : "");
        } else {
            category = "其他";
            rootCause = (s.getIntentFlow() != null && !s.getIntentFlow().isBlank())
                    ? s.getIntentFlow()
                    : "耗时高于 P90 阈值";
        }
        return new SlowSessionSummaryDetail(category, rootCause, mainAgent);
    }

    private static boolean isLlmSpanName(String lower) {
        return lower.contains("llm")
                || lower.contains("l0")
                || lower.contains("chat")
                || lower.contains("completion")
                || lower.contains("embedding")
                || lower.contains("model");
    }

    private static boolean isToolOrExternalSpanName(String lower) {
        return lower.contains("tool")
                || lower.contains("mcp")
                || lower.contains("function")
                || lower.contains("http")
                || lower.contains("rag")
                || lower.contains("vector")
                || lower.contains("db")
                || lower.contains("sql");
    }

    private static String extractAgentFromSpan(SpanEntity sp) {
        if (sp == null) return null;
        String attrs = sp.getAttributes();
        if (attrs != null && !attrs.isBlank()) {
            for (String key : List.of("ai.agent.name", "agent.name", "agentName", "gen_ai.agent.name")) {
                String extracted = extractJsonStringField(attrs, key);
                if (extracted != null && !extracted.isBlank()) return extracted;
            }
        }
        String op = sp.getOperationName();
        if (op != null && op.contains(":")) {
            int idx = op.indexOf(':');
            String prefix = op.substring(0, idx).trim();
            String suffix = op.substring(idx + 1).trim();
            String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
            if ("agent".equals(lowerPrefix) && !suffix.isEmpty()) {
                return suffix;
            }
        }
        return null;
    }

    private static String extractJsonStringField(String json, String key) {
        String needle = "\"" + key + "\"";
        int idx = json.indexOf(needle);
        if (idx < 0) return null;
        int colon = json.indexOf(':', idx + needle.length());
        if (colon < 0) return null;
        int firstQuote = json.indexOf('"', colon + 1);
        if (firstQuote < 0) return null;
        int secondQuote = json.indexOf('"', firstQuote + 1);
        if (secondQuote <= firstQuote) return null;
        return json.substring(firstQuote + 1, secondQuote).trim();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private String hypothesisFor(String spanName) {
        if (spanName == null) return "未知 span";
        String lower = spanName.toLowerCase(Locale.ROOT);
        if (lower.contains("llm") || lower.contains("l0") || lower.contains("chat") || lower.contains("model")) {
            return "疑似 LLM 调用较慢，建议核查 RAG 检索 / VectorStore 命中率与模型推理耗时";
        }
        if (lower.contains("tool") || lower.contains("mcp") || lower.contains("function")) {
            return "疑似工具/MCP 调用耗时或超时，建议核查下游依赖稳定性";
        }
        if (lower.contains("db") || lower.contains("sql")) return "疑似数据库访问较慢，建议核查索引与慢查询";
        return "该 span 独占时间偏高，建议结合日志进一步定位";
    }

    private Map<String, Object> stage(String name, long count) {
        Map<String, Object> m = boundaryCard("L1", null, false);
        m.put("name", name);
        m.put("count", count);
        return m;
    }

    /** 统一边界卡底盘：boundary / confidence / requiresApproval / autoExecutable */
    private Map<String, Object> boundaryCard(String boundary, Double confidence, boolean requiresApproval) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("boundary", boundary);
        m.put("confidence", confidence);
        m.put("requiresApproval", requiresApproval);
        m.put("autoExecutable", false);
        return m;
    }

    private InsightMetricValue queryEvidence(
            String metricId,
            Instant from,
            Instant to,
            InsightEvidenceService.Statistic statistic,
            InsightScopeContext scope) {
        if (insightEvidenceService == null) {
            return new InsightMetricValue(null, unavailableEvidence(metricId, from, to));
        }
        // B1-R03：人类路径显式携带授权范围，绝不回退 machineSystemKeys 全集
        return insightEvidenceService.query(metricId, from, to, "5m", statistic, scope.appliedSystems());
    }

    private Map<String, Object> metricInsightCard(
            String insightId,
            String metricId,
            String category,
            String title,
            String legacyMetricName,
            String unit,
            InsightMetricValue metricValue,
            String availableConclusionPrefix,
            String impact,
            String recommendedAction) {
        Map<String, Object> card = boundaryCard("L1", null, false);
        InsightEvidence evidence = metricValue.evidence();
        Double displayValue = metricValue.value();
        if (displayValue != null && "%".equals(unit)) {
            displayValue *= 100.0;
        }
        if (displayValue != null) {
            displayValue = round2(displayValue);
        }
        String conclusion = displayValue == null
                ? availableConclusionPrefix
                : availableConclusionPrefix + "为 " + displayValue + unit;
        card.put("insightId", insightId);
        card.put("metricId", metricId);
        card.put("category", category);
        card.put("title", title);
        card.put("metric", legacyMetricName);
        card.put("value", displayValue);
        card.put("unit", unit);
        card.put("detail", conclusion);
        card.put("window", windowMap(evidence.windowStart(), evidence.windowEnd()));
        card.put("scope", Map.of("agent", "all"));
        card.put("evidence", evidence.toMap());
        card.put("conclusion", conclusion);
        card.put("impact", impact);
        card.put("recommendedAction", recommendedAction);
        card.put("generator", "deterministic-rule");
        card.put("generatorVersion", "deterministic-rules-v1");
        card.put("promptVersion", null);
        card.put("generatedAt", Instant.now().toString());
        return card;
    }

    private static Map<String, String> windowMap(Instant from, Instant to) {
        return Map.of("from", from.toString(), "to", to.toString());
    }

    private static InsightEvidence unavailableEvidence(String metricId, Instant from, Instant to) {
        return new InsightEvidence(
                List.of(metricId), 0, from, to, MetricDataStatus.UNAVAILABLE,
                "not-wired", null, Map.of(), Map.of());
    }

    private static void copyProvenance(Map<String, Object> source, Map<String, Object> target) {
        for (String key : List.of(
                "insightId", "window", "scope", "evidence", "conclusion", "impact",
                "recommendedAction", "generator", "generatorVersion", "promptVersion",
                "generatedAt")) {
            if (source.containsKey(key)) {
                target.put(key, source.get(key));
            }
        }
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    /** T-L 只读闸门：若被配置为可写（false），任何写意图都应在此抛异常（当前仅文档化，无写路径）。 */
    private void assertReadOnly() {
        if (!readOnly) {
            throw new UnsupportedOperationException(
                    "InsightsEngineService 处于只读模式（insights.readonly=true），禁止执行写操作");
        }
    }
}
