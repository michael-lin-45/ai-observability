package com.observability.insight;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.MetricThresholdStatus;
import com.observability.service.MetricsQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 统一证据快照服务（设计 39 §4.1 / §6 P1）。
 *
 * 数据流：`发布目录 → governQuery → 受治理 MetricQueryPort → 本服务 → 规则层 → v2 API`。
 *
 * ★ 三条硬约束（全部由现场取证得来，不是推测）：
 *   1. **遍历必须逐项取自 `listCatalog()`**：`POST /metrics/query/batch` 的封套校验是
 *      「全有或全无」—— 任一 ID 不在目录即整批 400（I-23）。手写/猜测 ID 会让整份快照直接不可用。
 *   2. **等待态必须短路**：`directoryDataStatus() != null` 的项不发源查询（I-24），
 *      但它们**仍逐行出现在覆盖清单里**，否则 52 项等待项会被静默抹掉。
 *   3. **不得依赖查询面返回的 `thresholdStatus`**：实测 44 项 AVAILABLE 全是 `UNKNOWN`（I-22）。
 *      本服务按切片自行评估目录阈值，因此是「最差切片」的口径，而非跨维度 max。
 */
@Service
public class InsightSnapshotService {

    /**
     * 生成器版本：结论文案、判定顺序或**快照契约字段**变更时必须推进。
     * 2026-09-17.2：新增 `historicalReferences` 与 `dataBacklog` 两个分区（I-29 ①）。
     * 2026-09-19.1：观察项规则不再计入 `DEFINED`/`ruleDefined`（I-71）。
     * 2026-09-19.2：Top 排序同级内按 sampleSize 降序（I-72，主人裁决方案①）。
     */
    public static final String GENERATOR_VERSION = "aiins-snapshot-2026-12-02.4";

    /** 「仅历史参考」分区的候选上限：它只用来向运维交代「曾经越阈」，不是待办清单本体。 */
    private static final int HISTORICAL_REFERENCE_LIMIT = 20;

    /** 每个数据待办桶在响应里最多列出多少个 metric_id（计数恒为全量，不受此限）。 */
    private static final int BACKLOG_SAMPLE_IDS = 12;

    /** 单次批量上限：控制器以目录 size 为上限做封套校验，这里再留一道安全边界。 */
    private static final int BATCH_CHUNK = 32;

    private final BackendMetricCatalog catalog;
    private final MetricsQueryService metricsQueryService;
    private final InsightRuleRegistry rules;
    private final Clock clock;
    private final InsightSnapshotCache cache;
    private InsightExplanationService explanations = InsightExplanationService.unconfigured();
    private InsightFactEvidenceService factEvidence;
    private InsightActivity activity;
    private com.observability.service.AgentPerformanceService agentPerformanceService;

    @Autowired(required = false)
    void setAgentPerformanceService(com.observability.service.AgentPerformanceService agentPerformanceService) {
        this.agentPerformanceService = agentPerformanceService;
    }

    /**
     * ★ 生产构造器**必须显式标注 `@Autowired`**：本类有多个构造器（生产 3 参、测试 4 参带 Clock），
     *   Spring 仅在「恰好一个构造器」时才自动选定。缺此注解时容器抛
     *   `NoSuchMethodException: <init>()` / `No default constructor found`，
     *   应用整体起不来 —— 而单测用 `new` 构造、standalone MockMvc 不走容器装配，**16 项全绿也照样起不来**（I-26）。
     */
    public InsightSnapshotService(
            BackendMetricCatalog catalog,
            MetricsQueryService metricsQueryService,
            InsightRuleRegistry rules) {
        this(catalog, metricsQueryService, rules, Clock.systemUTC(), new InsightSnapshotCache());
    }

    InsightSnapshotService(BackendMetricCatalog catalog, MetricsQueryService metricsQueryService,
                           InsightRuleRegistry rules, InsightExplanationService explanations,
                           InsightFactEvidenceService factEvidence) {
        this(catalog, metricsQueryService, rules, explanations, factEvidence, null);
    }

    @Autowired
    public InsightSnapshotService(BackendMetricCatalog catalog, MetricsQueryService metricsQueryService,
                                  InsightRuleRegistry rules, InsightExplanationService explanations,
                                  InsightFactEvidenceService factEvidence, InsightActivity activity) {
        this(catalog,metricsQueryService,rules);
        this.explanations=explanations;
        this.factEvidence=factEvidence;
        this.activity = activity;
    }

    InsightSnapshotService(
            BackendMetricCatalog catalog,
            MetricsQueryService metricsQueryService,
            InsightRuleRegistry rules,
            Clock clock) {
        this(catalog, metricsQueryService, rules, clock, new InsightSnapshotCache());
    }

    InsightSnapshotService(
            BackendMetricCatalog catalog,
            MetricsQueryService metricsQueryService,
            InsightRuleRegistry rules,
            Clock clock,
            InsightSnapshotCache cache) {
        this.catalog = catalog;
        this.metricsQueryService = metricsQueryService;
        this.rules = rules;
        this.clock = clock;
        this.cache = cache;
    }

    /**
     * 生产入口：**经过共享缓存**（设计 §4.1；B1-R03 带显式授权范围）。
     *
     * ★ 键一次算好、`now` 一次取好：若分别调用 `clock.instant()`，跨 5 分钟边界时
     *   「用来算键的窗口」与「真正算出来的窗口」会不同 ⇒ 把 B 窗口的快照挂在 A 窗口的键上，
     *   下一个请求命中后拿到一个与信封不符的快照。这类错误在页面上表现为「偶尔数值差一格」，
     *   极难复现。
     */
    public InsightSnapshot build(String range, InsightScopeContext scope) {
        Instant now = clock.instant();
        InsightWindow window = InsightWindow.of(range, now);
        return cache.resolveWithStaleFallback(
                cacheKey(window, scope),
                logicalCacheKey(window, scope),
                window.cacheTtl(),
                staleHorizon(window),
                () -> build(range, now, scope)).snapshot();
    }

    /**
     * `POST /v2/refresh` 用：先让**当前授权范围**的缓存失效（含 SWR 旧值与 AgentPerformance 缓存），
     * 再同步重算一份并发布。其它范围的快照不受影响。
     */
    public InsightSnapshot buildFresh(String range, InsightScopeContext scope) {
        scope.refreshCacheSuffixes().forEach(cache::invalidateForScopeSuffix);
        if (agentPerformanceService != null) {
            agentPerformanceService.invalidateCache();
        }
        return build(range, scope);
    }

    private static Duration staleHorizon(InsightWindow window) {
        return switch (window.step()) {
            case InsightWindow.STEP_1H -> Duration.ofHours(2);
            case InsightWindow.STEP_1D -> Duration.ofHours(6);
            default -> Duration.ofMinutes(30);
        };
    }

    /** 不含 from/to 的逻辑键：用于同版本、同权限范围的 SWR 跨窗回退，绝不跨版/跨权复用。 */
    String logicalCacheKey(InsightWindow window, InsightScopeContext scope) {
        return String.join("|",
                window.range(),
                catalog.catalogVersion(),
                catalog.sourceSha256(),
                rules.version())
                + scope.cacheScopeSuffix();
    }

    String cacheKey(InsightWindow window, InsightScopeContext scope) {
        return String.join("|",
                window.range(),
                window.from().toString(),
                window.to().toString(),
                catalog.catalogVersion(),
                catalog.sourceSha256(),
                rules.version())
                + scope.cacheScopeSuffix();
    }

    /** 缓存诊断视图，供 `GET /v2/cache` 读取；只暴露当前范围的条目（B1-R03）。 */
    public java.util.Map<String, Object> cacheStats(InsightScopeContext scope) {
        return cache.statsForScopeSuffix(scope.cacheScopeSuffix());
    }

    /**
     * 某个 Tab 的只读切片（不带 `snapshotId`）。信封与主快照一致（同一 `snapshotId`）。
     *
     * ★ 诊断 Tab 是**全目录巡检**（设计 §5）⇒ 返回全部覆盖行与全部候选，
     *   不做 `tabKey` 字段过滤，否则会丢掉漏斗/满意度域的候选。
     */
    public Map<String, Object> tab(String range, String tabKey, InsightScopeContext scope) {
        return tab(range, tabKey, null, scope);
    }

    /**
     * 带 `snapshotId` 的切片（设计 §4.1：`GET /v2/tabs/{tabKey}?snapshotId=...` 返回**同快照**的数据；
     * B1-R03：`find(snapshotId)` 授权敏感）。
     *
     * ★ 为什么要接受 `snapshotId` 而不是让调用方自己比对：页头摘要条与 Tab 切片是两次请求，
     *   两者之间可能跨过 5 分钟边界。此时**服务端**仍持有页头那份快照（缓存未过期），
     *   直接回它即可得到「略微过时但完全自洽」的一屏；若服务端只会回最新快照，
     *   调用方只能自己发现不一致并重取 —— 那是把服务端的一致性问题转嫁给每个调用方，
     *   且每个调用方都会各写一遍（前端 `useInsightTabSlice` 的 3 次收敛就是这种补偿）。
     *
     * ★ 授权敏感：命中的快照若属于**其它授权范围**（不同集合指纹或不同授权版本），
     *   抛 {@link InsightObjectNotFoundException}，控制器返回对象不可见的 404 信封。
     *   未命中缓存时只按当前权限取快照。两条路径的响应可区分，均不返回他域内容。
     *
     * @param requestedSnapshotId 调用方想要的快照 ID；`null`/空表示「给我最新的」
     */
    public Map<String, Object> tab(String range, String tabKey, String requestedSnapshotId, InsightScopeContext scope) {
        InsightTabKey tab = InsightTabKey.from(tabKey);
        InsightSnapshot snapshot = null;
        boolean matchedRequest = false;
        if (requestedSnapshotId != null && !requestedSnapshotId.isBlank()) {
            Optional<InsightSnapshot> cached = cache.find(requestedSnapshotId);
            if (cached.isPresent()) {
                if (!scope.matches(cached.get())) {
                    // 已命中其他权限域或旧授权版本，拒绝读取，不回退到当前快照。
                    throw new InsightObjectNotFoundException("snapshot not found");
                }
                if (rangeOf(cached.get()).equals(range)) {
                    snapshot = cached.get();
                    matchedRequest = true;
                }
            }
        }
        if (snapshot == null) {
            snapshot = build(range, scope);
        }
        Map<String, Object> slice = sliceOf(snapshot, tab);
        if (requestedSnapshotId != null && !requestedSnapshotId.isBlank()) {
            boolean matched = matchedRequest || requestedSnapshotId.equals(snapshot.snapshotId());
            slice.put("requestedSnapshotId", requestedSnapshotId);
            slice.put("snapshotIdMatched", matched);
            slice.put("snapshotIdNote", matched
                    ? "与本切片同一快照：目录/规则版本与时间窗完全一致，可与页头摘要条直接对账。"
                    : "请求的快照已失效（目录/规则版本已变、或该窗口已过期）。本次回的是**整份新快照**"
                    + "的切片，新旧定义不混合；请按返回的 snapshotId 重新对账，"
                    + "不要跨 snapshotId 比较数值。");
        }
        return slice;
    }

    /** 从快照里取某个 Tab 的切片（不含任何查询，纯投影）。 */
    private Map<String, Object> sliceOf(InsightSnapshot snapshot, InsightTabKey tab) {
        List<Map<String, Object>> rows;
        List<Map<String, Object>> sliceRows;
        List<Map<String, Object>> insights;
        List<Map<String, Object>> references;
        List<InsightMetricCoverage> breakdowns = snapshot.sliceBreakdowns() != null && !snapshot.sliceBreakdowns().isEmpty()
                ? snapshot.sliceBreakdowns()
                : snapshot.coverage();
        if (tab == InsightTabKey.DIAGNOSIS) {
            rows = snapshot.coverage().stream().map(InsightMetricCoverage::toMap).toList();
            sliceRows = breakdowns.stream().map(InsightMetricCoverage::toMap).toList();
            insights = snapshot.topInsights();
            references = snapshot.historicalReferences();
        } else {
            List<String> metricIds = rules.forTab(tab).stream().map(InsightRule::metricId).toList();
            rows = snapshot.coverage().stream()
                    .filter(row -> metricIds.contains(row.metricId()))
                    .map(InsightMetricCoverage::toMap)
                    .toList();
            sliceRows = breakdowns.stream()
                    .filter(row -> metricIds.contains(row.metricId()))
                    .map(InsightMetricCoverage::toMap)
                    .toList();
            insights = snapshot.topInsights().stream()
                    .filter(insight -> rules.forMetric(String.valueOf(insight.get("metricId")))
                            .map(rule -> rule.belongsTo(tab))
                            .orElse(false))
                    .toList();
            // 「仅历史参考」按 Tab 收窄：非诊断 Tab 只回本 Tab 规则覆盖到的参考项
            references = snapshot.historicalReferences().stream()
                    .filter(reference -> rules.forMetric(String.valueOf(reference.get("metricId")))
                            .map(rule -> rule.belongsTo(tab))
                            .orElse(false))
                    .toList();
        }
        return snapshot.tabMap(tab.key(), rows, insights, references, sliceRows);
    }

    /** 从快照信封里取回它自己的 `range`（用于校验带 `snapshotId` 的请求没有张冠李戴）。 */
    private static String rangeOf(InsightSnapshot snapshot) {
        return snapshot.window() == null ? "" : snapshot.window().range();
    }

    InsightSnapshot build(String range, Instant now, InsightScopeContext scope) {
        InsightWindow window = InsightWindow.of(range, now);
        List<BackendMetricCatalog.MetricCatalogEntry> entries = catalog.listCatalog();

        Map<String, MetricQueryResult> queried = queryQueryableEntries(entries, window, scope);
        List<InsightMetricCoverage> coverage = new ArrayList<>(entries.size());
        List<InsightMetricCoverage> sliceBreakdowns = new ArrayList<>(entries.size());
        for (BackendMetricCatalog.MetricCatalogEntry entry : entries) {
            InsightMetricCoverage cov = describeEntry(entry, queried, window, now);
            coverage.add(cov);
            sliceBreakdowns.addAll(describeEntrySlices(entry, cov, queried, window, now));
        }

        List<Map<String, Object>> topInsights = explanations.supplement(buildTopInsights(coverage),coverage,window,
                coverage.size()==entries.size());
        var facts=factEvidence==null ? InsightFactEvidenceService.Result.unconfigured() : factEvidence.read(scope,window);
        List<String> factRefs=facts.refs().stream().map(ref->String.valueOf(ref.get("refId"))).toList();
        topInsights=topInsights.stream().map(finding->{
            Map<String,Object> supplemented=new LinkedHashMap<>(finding);
            supplemented.put("fact_evidence_refs",factRefs);
            supplemented.put("factEvidenceRelation","WINDOW_CONTEXT");
            return Collections.unmodifiableMap(supplemented);
        }).toList();
        List<Map<String, Object>> historicalReferences = buildHistoricalReferences(coverage);
        Map<String, Object> dataBacklog = buildDataBacklog(coverage);
        var observations = InsightObservations.from(queried, window, scope.appliedSystems());
        if (activity != null) observations = activity.read(window, scope.appliedSystems(), observations);
        return new InsightSnapshot(
                snapshotId(window, scope),
                window,
                catalog.catalogVersion(),
                catalog.sourceSha256(),
                rules.version(),
                now,
                coverage,
                buildDataReadiness(entries.size(), coverage, window),
                topInsights,
                historicalReferences,
                dataBacklog,
                buildTabSummaries(coverage, topInsights, historicalReferences),
                scope.appliedSystems(),
                scope.scopeKind(),
                scope.scopeFingerprint(),
                scope.authorizationVersion(),
                facts.refs(),
                facts.status(),
                sliceBreakdowns, observations,
                scope.scopeRevision(),
                scope.accessRevision(),
                scope.rollupRevision(),
                scope.queryRevision());
    }

    // ------------------------------------------------------------- 查询阶段

    /**
     * 只对**非等待态、非未实现**的发布 ID 发查询；按规范 ID 去重后分批。
     * 某一 ID 抛异常不得中断分批（源侧已有逐项隔离，这里再兜一层封套侧异常）。
     *
     * <p>B1-R03：人类快照证据显式挂**授权范围**（收窄后的 applied 集合），
     * 不再用机器全集（machineSystemKeys）—— 否则 A/B 授权不同却共用一份全库证据。</p>
     */
    private Map<String, MetricQueryResult> queryQueryableEntries(
            List<BackendMetricCatalog.MetricCatalogEntry> entries,
            InsightWindow window,
            InsightScopeContext scope) {
        LinkedHashSet<String> canonicalIds = new LinkedHashSet<>();
        for (BackendMetricCatalog.MetricCatalogEntry entry : entries) {
            if (entry.status() != BackendMetricCatalog.ImplementationStatus.AVAILABLE
                    && entry.status() != BackendMetricCatalog.ImplementationStatus.PROXY
                    && entry.status() != BackendMetricCatalog.ImplementationStatus.ALIAS) {
                continue;
            }
            canonicalIds.add(entry.canonicalMetricId());
        }
        Map<String, MetricQueryResult> collected = new LinkedHashMap<>();
        List<String> ids = List.copyOf(canonicalIds);
        for (int start = 0; start < ids.size(); start += BATCH_CHUNK) {
            List<String> chunk = ids.subList(start, Math.min(start + BATCH_CHUNK, ids.size()));
            LinkedHashMap<String, MetricQuery> queries = new LinkedHashMap<>();
            for (String id : chunk) {
                MetricQuery q = catalog.governQuery(
                        id, null, window.from(), window.to(), window.step(), Map.of())
                        // Human snapshot evidence carries the caller's authorized range explicitly;
                        // the range can only be the server-resolved scope, never "every system".
                        .withGrantedSystemKeys(scope.appliedSystems())
                        .withScopeMetadata(
                                scope.operation(),
                                scope.scopeKind(),
                                scope.accessRevision(),
                                scope.rollupRevision(),
                                rules.version());
                if (scope.singleSystemKey() != null) {
                    q = q.withSystemKey(scope.singleSystemKey());
                }
                queries.put(id, q);
            }
            try {
                Map<String, MetricQueryResult> results = metricsQueryService.queryGovernedBatch(queries);
                if (results != null) {
                    collected.putAll(results);
                }
            } catch (RuntimeException exception) {
                // 整批失败时不得让快照塌掉：这些 ID 会在覆盖行里落 UNAVAILABLE
                collected.putAll(unavailableChunk(queries));
            }
        }
        return collected;
    }

    private static Map<String, MetricQueryResult> unavailableChunk(Map<String, MetricQuery> queries) {
        Map<String, MetricQueryResult> fallback = new LinkedHashMap<>();
        queries.forEach((id, query) -> fallback.put(id, MetricQueryResult.unavailable(query, "snapshot-batch")));
        return fallback;
    }

    // ------------------------------------------------------------ 覆盖行构建

    private InsightMetricCoverage describeEntry(
            BackendMetricCatalog.MetricCatalogEntry entry,
            Map<String, MetricQueryResult> queried,
            InsightWindow window,
            Instant now) {
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(entry.metricId());
        String canonicalId = descriptor.canonicalMetricId();
        Optional<InsightRule> rule = rules.forMetric(canonicalId);

        if (descriptor.directoryDataStatus() != null) {
            return row(entry, descriptor, descriptor.directoryDataStatus(), null, rule, window, now,
                    InsightRuleStatus.WAITING, null, null, 0, 0, null,
                    metricGapReason(descriptor));
        }

        MetricQueryResult result = queried.get(canonicalId);
        if (result == null) {
            return row(entry, descriptor, MetricDataStatus.UNAVAILABLE, null, rule, window, now,
                    InsightRuleStatus.UNAVAILABLE, null, null, 0, 0, null,
                    "未取得受治理查询结果（该 ID 未进入可查询集合或分批失败）");
        }

        List<MetricPoint> slices = MetricPointStatistics.latestPerSlice(result.points());
        if (slices.isEmpty()) {
            // ★ 不能一律写 NO_DATA：源查询失败 / 目录等待 / 未实现 与「确实没有观测点」
            //   是三种不同的运维事实，混用会把「没拿到数」谎报成「业务为 0」。
            InsightRuleStatus emptyStatus = ruleStatusForEmpty(result.status());
            return row(entry, descriptor, result.status(), result, rule, window, now,
                    emptyStatus, null, null, 0, 0, null,
                    reasonForEmpty(result.status()));
        }

        InsightEvidenceService.Statistic statistic = rule
                .map(InsightRule::statistic)
                .orElseGet(() -> statisticFor(descriptor));
        // R7: multi-system non-FULL governed results (PARTIAL, SPLIT_ONLY, WAITING, UNAVAILABLE, NO_DATA)
        // MUST NOT compute a global worstValue or trigger a DEFINED rule verdict from raw points.
        if (result.coverage() != null && !"FULL".equals(result.coverage())) {
            Double warning = InsightRuleRegistry.resolveThreshold(descriptor.warningThreshold(), descriptor.unit());
            Double risk = InsightRuleRegistry.resolveThreshold(descriptor.riskThreshold(), descriptor.unit());
            return row(entry, descriptor, result.status(), result, rule, window, now,
                    InsightRuleStatus.SCANNED_UNDEFINED, statistic.name(), null,
                    0L, slices.size(), Map.of(), null,
                    MetricThresholdStatus.UNKNOWN,
                    thresholdNote(descriptor, warning, risk),
                    thresholdPhrase(descriptor, warning, risk));
        }
        return evaluate(entry, descriptor, result, slices, statistic, rule, window, now);
    }

    private InsightMetricCoverage evaluate(
            BackendMetricCatalog.MetricCatalogEntry entry,
            BackendMetricCatalog.MetricDescriptor descriptor,
            MetricQueryResult result,
            List<MetricPoint> slices,
            InsightEvidenceService.Statistic statistic,
            Optional<InsightRule> rule,
            InsightWindow window,
            Instant now) {

        Double warning = InsightRuleRegistry.resolveThreshold(descriptor.warningThreshold(), descriptor.unit());
        Double risk = InsightRuleRegistry.resolveThreshold(descriptor.riskThreshold(), descriptor.unit());

        Double worstValue = null;
        Map<String, String> worstScope = Map.of();
        MetricThresholdStatus worstStatus = MetricThresholdStatus.UNKNOWN;
        int worstRank = -1;
        /**
         * ★ 样本数必须与 `worstValue` / `worstScope` **同源**（I-65）。
         *
         * 缺陷形态（由 `aConclusionNeverBlendsTwoSlicesOrTwoMetrics` 逮到）：值取自最差切片
         * （`model=qwen3-14b` 的 P95=6000ms），样本数却是**所有切片 count 之和**（40+25=65）。
         * 于是同一行同时声称两件互相矛盾的事：「这个数是 40 个样本那批的」与「有效样本 65」。
         * 更严重的是**样本门禁被总和判废**：3 个切片各 5 个样本、门禁 10 时，"15 ≥ 10" 会放行，
         * 而**没有任何一个切片**够格 —— 这正是 §2.3「小样本不得升级」要防的事。
         *
         * 纪律：一条结论只能引它自己那个切片的样本数。多切片时另给 `sliceCount` 与
         * 「不是总量」的限制说明，让读者知道这是「最差切片」而非整体。
         */
        long worstSampleSize = 0L;
        boolean observationOnly = rule.isEmpty() || rule.get().observationOnly();
        if (observationOnly && statistic == InsightEvidenceService.Statistic.WINDOW_SUM && slices.size() > 1) {
            double total = 0.0;
            long totalSamples = 0L;
            boolean any = false;
            for (MetricPoint slice : slices) {
                Double value = MetricPointStatistics.selectForSlice(result.points(), slice, statistic);
                if (value == null) {
                    continue;
                }
                total += value;
                any = true;
                Map<String, String> scope = slice.tags() == null ? Map.of() : slice.tags();
                totalSamples += MetricPointStatistics.windowSampleSize(result.points(), scope);
            }
            if (any) {
                worstValue = total;
                worstScope = Map.of();
                worstSampleSize = totalSamples;
                worstStatus = InsightRuleRegistry.evaluate(descriptor.thresholdOperator(), total, warning, risk);
            }
        } else {
            for (MetricPoint slice : slices) {
                Double value = MetricPointStatistics.selectForSlice(result.points(), slice, statistic);
                if (value == null) {
                    continue;
                }
                MetricThresholdStatus status = InsightRuleRegistry.evaluate(
                        descriptor.thresholdOperator(), value, warning, risk);
                int rank = InsightRuleRegistry.rankOf(status);
                boolean higherPeak = observationOnly
                        && statistic == InsightEvidenceService.Statistic.WINDOW_MAX
                        && rank == worstRank
                        && (worstValue == null || value > worstValue);
                // ★ 取「最差切片」而不是跨维度 max：max 会把某一维度的峰值当成总量
                if (rank > worstRank || higherPeak) {
                    worstRank = rank;
                    worstValue = value;
                    worstScope = slice.tags() == null ? Map.of() : slice.tags();
                    worstSampleSize = MetricPointStatistics.windowSampleSize(result.points(), worstScope);
                }
                worstStatus = InsightRuleRegistry.worst(worstStatus, status);
            }
        }

        // 一个切片都没取到值时，样本数只作信息展示（该行不会成为候选、门禁不参与判定），
        // 此时按总和给出不影响任何结论；有最差切片时一律用**那一个切片**的样本数。
        long sampleSize = worstValue == null ? MetricPointStatistics.sampleSize(slices) : worstSampleSize;
        boolean stale = result.status() == MetricDataStatus.STALE;

        InsightRuleStatus ruleStatus;
        if (stale) {
            // STALE 只作历史参考：不得产出当前结论（§4.2）
            ruleStatus = InsightRuleStatus.STALE_REFERENCE_ONLY;
        } else if (rule.isEmpty() || rule.get().observationOnly()) {
            // ★ I-71：观察项规则（目录 thresholdOperator=NONE）不可能产出候选，
            //   「已扫描、未定义自动判定」是它的归属（InsightRuleRegistry 类头自述的意图）。
            //   曾经它带着达标样本落进 DEFINED，被 dataReadiness.ruleDefined 数成「可自动判定」——
            //   与 I-52 同族：不许产出结论的项不得进入判定分母。
            ruleStatus = InsightRuleStatus.SCANNED_UNDEFINED;
        } else if (sampleSize < rule.get().minimumSampleCount()) {
            ruleStatus = InsightRuleStatus.SAMPLE_BELOW_MINIMUM;
        } else {
            ruleStatus = InsightRuleStatus.DEFINED;
        }

        return row(entry, descriptor, result.status(), result, rule, window, now,
                ruleStatus, statistic.name(), worstValue, sampleSize, slices.size(), worstScope,
                null,
                worstStatus,
                thresholdNote(descriptor, warning, risk),
                thresholdPhrase(descriptor, warning, risk));
    }

    private List<InsightMetricCoverage> describeEntrySlices(
            BackendMetricCatalog.MetricCatalogEntry entry,
            InsightMetricCoverage fallbackCoverage,
            Map<String, MetricQueryResult> queried,
            InsightWindow window,
            Instant now) {
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(entry.metricId());
        if (descriptor.directoryDataStatus() != null) {
            return List.of(fallbackCoverage);
        }
        MetricQueryResult result = queried.get(entry.metricId());
        if (result == null) {
            return List.of(fallbackCoverage);
        }
        // R7: never elevate multi-system non-FULL raw points into DEFINED global insight findings.
        if (result.coverage() != null && !"FULL".equals(result.coverage())) {
            return List.of(fallbackCoverage);
        }
        List<MetricPoint> slices = MetricPointStatistics.latestPerSlice(result.points());
        if (slices.size() <= 1) {
            return List.of(fallbackCoverage);
        }

        Optional<InsightRule> rule = rules.forMetric(descriptor.canonicalMetricId());
        InsightEvidenceService.Statistic statistic = rule
                .map(InsightRule::statistic)
                .orElseGet(() -> statisticFor(descriptor));
        Double warning = InsightRuleRegistry.resolveThreshold(descriptor.warningThreshold(), descriptor.unit());
        Double risk = InsightRuleRegistry.resolveThreshold(descriptor.riskThreshold(), descriptor.unit());
        boolean stale = result.status() == MetricDataStatus.STALE;

        List<InsightMetricCoverage> rows = new ArrayList<>(slices.size());
        for (MetricPoint slice : slices) {
            Double value = MetricPointStatistics.selectForSlice(result.points(), slice, statistic);
            if (value == null) {
                continue;
            }
            Map<String, String> sliceScope = slice.tags() == null ? Map.of() : slice.tags();
            long sampleSize = MetricPointStatistics.windowSampleSize(result.points(), sliceScope);
            MetricThresholdStatus status = InsightRuleRegistry.evaluate(
                    descriptor.thresholdOperator(), value, warning, risk);
            InsightRuleStatus ruleStatus;
            if (stale) {
                ruleStatus = InsightRuleStatus.STALE_REFERENCE_ONLY;
            } else if (rule.isEmpty() || rule.get().observationOnly()) {
                ruleStatus = InsightRuleStatus.SCANNED_UNDEFINED;
            } else if (sampleSize < rule.get().minimumSampleCount()) {
                ruleStatus = InsightRuleStatus.SAMPLE_BELOW_MINIMUM;
            } else {
                ruleStatus = InsightRuleStatus.DEFINED;
            }
            rows.add(row(entry, descriptor, result.status(), result, rule, window, now,
                    ruleStatus, statistic.name(), value, sampleSize, slices.size(), sliceScope,
                    null,
                    status,
                    thresholdNote(descriptor, warning, risk),
                    thresholdPhrase(descriptor, warning, risk)));
        }
        return rows.isEmpty() ? List.of(fallbackCoverage) : rows;
    }

    /**
     * 无规则时按目录 `instrument` 选统计量。
     * ★ 百分位类指标取 P95 而不是 `value`：TIMER 点的 `value` 可能是均值或 null，
     *   而阈值（如 RUN-001 的 3000/5000 毫秒）本就是对时延设定，必须与 P95 同量纲比对。
     */
    private static InsightEvidenceService.Statistic statisticFor(
            BackendMetricCatalog.MetricDescriptor descriptor) {
        if (descriptor.instrument() == com.observability.metrics.MetricInstrument.TIMER
                || descriptor.instrument() == com.observability.metrics.MetricInstrument.DISTRIBUTION_SUMMARY) {
            return InsightEvidenceService.Statistic.P95;
        }
        return InsightEvidenceService.Statistic.LAST_VALUE;
    }

    private static String thresholdNote(
            BackendMetricCatalog.MetricDescriptor descriptor, Double warning, Double risk) {
        if (descriptor.thresholdOperator() == null
                || descriptor.thresholdOperator() == BackendMetricCatalog.ThresholdOperator.NONE) {
            return "目录未定义阈值（thresholdOperator=NONE）⇒ 不出自动判定";
        }
        return "目录阈值 " + descriptor.thresholdOperator() + " 预警=" + descriptor.warningThreshold()
                + " 风险=" + descriptor.riskThreshold()
                + "；已按 unit=" + descriptor.unit() + " 归一到与受治理值同量纲"
                + "（解析值 预警=" + warning + " 风险=" + risk + "）";
    }

    private static String metricGapReason(BackendMetricCatalog.MetricDescriptor descriptor) {
        return "目录等待态 " + descriptor.status()
                + "：未发源查询，须先补齐数据源/实现合同，不会因源恢复自动变绿";
    }

    /**
     * 空结果时的规则状态映射。
     * ★ `UNAVAILABLE` 必须与 `NO_DATA` 分开：前者是「没拿到数」（源/链路问题），
     *   后者是「确实没有观测点」（可能是合法 0 或确实无流量）。两者混用会误导运维方向。
     */
    static InsightRuleStatus ruleStatusForEmpty(MetricDataStatus status) {
        if (status == null) {
            return InsightRuleStatus.UNAVAILABLE;
        }
        return switch (status) {
            case UNAVAILABLE, NOT_IMPLEMENTED -> InsightRuleStatus.UNAVAILABLE;
            case WAITING_SOURCE, WAITING_EVALUATION, WAITING_EXTERNAL -> InsightRuleStatus.WAITING;
            default -> InsightRuleStatus.NO_DATA;
        };
    }

    private static String reasonForEmpty(MetricDataStatus status) {
        if (status == null) {
            return "查询状态缺失";
        }
        return switch (status) {
            case UNAVAILABLE -> "源查询不可用（不是「业务为 0」）：需核对查询适配器与该 ID 的数据源健康";
            case NOT_IMPLEMENTED -> "该指标尚未实现采集，须先补齐实现合同";
            case WAITING_SOURCE -> "等待上游生产者（未发源查询）";
            case WAITING_EVALUATION -> "等待评测批次（未发源查询）";
            case WAITING_EXTERNAL -> "等待外部系统真值（未发源查询）";
            default -> "查询成功但当窗内无观测点（不等于业务为 0）";
        };
    }

    // ------------------------------------------------------------- 行构造器

    /**
     * 本行 `scope` 所标识切片内的最新**有观测**点时刻（I-42）。
     *
     * ★ 与 `sourceUpdatedAt` 的分工：后者是**源级**基准、同一次查询里所有行共享；
     *   本方法给的是「这一行的值究竟取自几点」，逐行可以不同。
     *
     * ★ `scope` 为空 ⇒ 不加标签过滤。单切片行（实测 `RUN-014`/`RUN-024` 的 `tags={}`）本就只有一个切片，
     *   全部点都属于它；多切片行必然带非空 `scope`（服务层取的是最差切片），不会因放宽而串切片。
     *
     * ★ 必须过滤 `hasObservation`：空闲心跳点（`count=0` 且 `value=null`）不是数据点，
     *   把它算进来会得到「刚刚还有数」的假新鲜度。
     *
     * ★ 找不到就返回 `null`，**不**回退到 `sourceUpdatedAt` —— 回退等于又把源级时刻冒充逐行时刻。
     */
    private static Instant latestObservationAt(MetricQueryResult result, Map<String, String> scope) {
        if (result == null) {
            return null;
        }
        Map<String, String> wanted = scope == null ? Map.of() : scope;
        return result.points().stream()
                .filter(MetricPoint::hasObservation)
                .filter(point -> wanted.isEmpty()
                        || wanted.equals(point.tags() == null ? Map.of() : point.tags()))
                .map(MetricPoint::timestamp)
                .filter(java.util.Objects::nonNull)
                .max(Instant::compareTo)
                .orElse(null);
    }

    private InsightMetricCoverage row(
            BackendMetricCatalog.MetricCatalogEntry entry,
            BackendMetricCatalog.MetricDescriptor descriptor,
            MetricDataStatus queryStatus,
            MetricQueryResult result,
            Optional<InsightRule> rule,
            InsightWindow window,
            Instant now,
            InsightRuleStatus ruleStatus,
            String statistic,
            Double value,
            long sampleSize,
            int sliceCount,
            Map<String, String> scope,
            String reasonOverride) {
        return row(entry, descriptor, queryStatus, result, rule, window, now, ruleStatus,
                statistic, value, sampleSize, sliceCount, scope, reasonOverride,
                MetricThresholdStatus.UNKNOWN, "未评估", "未定义");
    }

    private InsightMetricCoverage row(
            BackendMetricCatalog.MetricCatalogEntry entry,
            BackendMetricCatalog.MetricDescriptor descriptor,
            MetricDataStatus queryStatus,
            MetricQueryResult result,
            Optional<InsightRule> rule,
            InsightWindow window,
            Instant now,
            InsightRuleStatus ruleStatus,
            String statistic,
            Double value,
            long sampleSize,
            int sliceCount,
            Map<String, String> scope,
            String reasonOverride,
            MetricThresholdStatus thresholdStatus,
            String thresholdNote,
            String thresholdPhrase) {
        Instant updatedAt = result == null ? null : result.sourceUpdatedAt();
        Long ageSeconds = updatedAt == null ? null : Math.max(0, Duration.between(updatedAt, now).toSeconds());
        // ★ I-42：源级时刻（updatedAt/ageSeconds，全行共享）与**逐行**数据点时刻必须分开。
        //   实测 token 切片 4 行 ageSeconds 完全相同，而 RUN-024 的末点比 RUN-011 早 2h35m。
        Instant latestPointAt = latestObservationAt(result, scope);
        Long pointAgeSeconds = latestPointAt == null
                ? null
                : Math.max(0, Duration.between(latestPointAt, now).toSeconds());
        String reason = reasonOverride != null ? reasonOverride : defaultReason(queryStatus, ruleStatus);
        if (reasonOverride == null && ruleStatus == InsightRuleStatus.SAMPLE_BELOW_MINIMUM && rule.isPresent()) {
            long minimum = rule.get().minimumSampleCount();
            reason = "有效样本 " + sampleSize + "，距规则门禁 " + minimum + " 还差 "
                    + Math.max(0, minimum - sampleSize) + "；仅作观测线索";
        }
        return new InsightMetricCoverage(
                entry.metricId(),
                descriptor.canonicalMetricId(),
                entry.displayName(),
                entry.dimension(),
                entry.dimensionName(),
                entry.status().name(),
                queryStatus == null ? MetricDataStatus.UNAVAILABLE.name() : queryStatus.name(),
                statistic,
                value,
                entry.unit(),
                entry.displayUnit(),
                sampleSize,
                window.step(),
                sliceCount,
                scope,
                result == null ? null : result.source(),
                updatedAt,
                ageSeconds,
                latestPointAt,
                pointAgeSeconds,
                thresholdStatus == null ? MetricThresholdStatus.UNKNOWN.name() : thresholdStatus.name(),
                thresholdNote,
                thresholdPhrase,
                ruleStatus.name(),
                rule.map(InsightRule::ruleId).orElse(null),
                reason,
                entry.responsibilityDomain(),
                blankToNull(entry.missingContract()));
    }

    private static String defaultReason(MetricDataStatus queryStatus, InsightRuleStatus ruleStatus) {
        if (ruleStatus == InsightRuleStatus.STALE_REFERENCE_ONLY) {
            return "最新点在新鲜度 SLA 之外，仅作历史参考，不参与当前健康/异常结论";
        }
        if (queryStatus == null) {
            return "状态未知";
        }
        return switch (queryStatus) {
            case FRESH -> "当窗内在新鲜度 SLA 之内";
            case STALE -> "最新点超出新鲜度 SLA";
            case NO_DATA -> "当窗内无观测点";
            case UNAVAILABLE -> "源查询不可用";
            case WAITING_SOURCE -> "等待上游生产者";
            case WAITING_EVALUATION -> "等待评测批次";
            case WAITING_EXTERNAL -> "等待外部系统真值";
            case NOT_IMPLEMENTED -> "尚未实现采集";
        };
    }

    // --------------------------------------------------------- 就绪与汇总

    private Map<String, Object> buildDataReadiness(
            int total,
            List<InsightMetricCoverage> coverage,
            InsightWindow window) {
        LinkedHashMap<String, Object> readiness = new LinkedHashMap<>();
        long withValue = coverage.stream().filter(row -> row.value() != null).count();
        long fresh = coverage.stream().filter(row -> "FRESH".equals(row.queryStatus())).count();
        long stale = coverage.stream().filter(row -> "STALE".equals(row.queryStatus())).count();
        long noData = coverage.stream().filter(row -> "NO_DATA".equals(row.queryStatus())).count();
        long unavailable = coverage.stream().filter(row -> "UNAVAILABLE".equals(row.queryStatus())).count();
        long waiting = coverage.stream().filter(row -> row.queryStatus().startsWith("WAITING_")).count();
        long defined = coverage.stream()
                .filter(row -> InsightRuleStatus.DEFINED.name().equals(row.ruleStatus())).count();
        long undefined = coverage.stream()
                .filter(row -> InsightRuleStatus.SCANNED_UNDEFINED.name().equals(row.ruleStatus())).count();
        long gated = coverage.stream()
                .filter(row -> InsightRuleStatus.SAMPLE_BELOW_MINIMUM.name().equals(row.ruleStatus())).count();

        long latestAge = coverage.stream()
                .map(InsightMetricCoverage::ageSeconds)
                .filter(java.util.Objects::nonNull)
                .mapToLong(Long::longValue)
                .min()
                .orElse(-1L);

        readiness.put("coverageNumerator", coverage.size());
        readiness.put("coverageDenominator", total);
        readiness.put("catalogVersion", catalog.catalogVersion());
        readiness.put("sourceSha256", catalog.sourceSha256());
        readiness.put("ruleVersion", rules.version());
        readiness.put("ruleCount", rules.size());
        readiness.put("generatorVersion", GENERATOR_VERSION);
        readiness.put("window", window.toMap());
        readiness.put("withValue", withValue);
        readiness.put("fresh", fresh);
        readiness.put("stale", stale);
        readiness.put("noData", noData);
        readiness.put("unavailable", unavailable);
        readiness.put("waiting", waiting);
        readiness.put("ruleDefined", defined);
        readiness.put("ruleUndefined", undefined);
        readiness.put("sampleBelowMinimum", gated);
        // -1 表示「一行都没拿到源更新时间」，不用 0 冒充「刚刚更新过」
        readiness.put("latestMetricAgeSeconds", latestAge);
        readiness.put("readinessNote", "覆盖数为目录逐项清点结果；fresh/stale/noData 互斥，"
                + "waiting 为目录等待态短路项；不可用成功请求数替代覆盖率。");
        return readiness;
    }

    private List<Map<String, Object>> buildTopInsights(List<InsightMetricCoverage> coverage) {
        List<InsightMetricCoverage> candidates = new ArrayList<>();
        for (InsightMetricCoverage row : coverage) {
            if (isCandidate(row)) {
                candidates.add(row);
            }
        }
        // ★ I-72（主人裁决 0919，方案①）：同级内按 sampleSize 降序。
        //   样本数是「结论可信度」的现成可比量，同级先展示证据更足的结论；
        //   §5 曾声明按「影响、严重度、样本和可处理性」排序，影响/可处理性暂无量纲，取样本口径。
        candidates.sort((left, right) -> {
            int bySeverity = Integer.compare(effectiveSeverity(right).rank(), effectiveSeverity(left).rank());
            if (bySeverity != 0) {
                return bySeverity;
            }
            int bySample = Long.compare(right.sampleSize(), left.sampleSize());
            if (bySample != 0) {
                return bySample;
            }
            return left.metricId().compareTo(right.metricId());
        });

        List<Map<String, Object>> insights = new ArrayList<>();
        for (InsightMetricCoverage row : candidates) {
            Optional<InsightRule> rule = rules.forMetric(row.canonicalMetricId());
            InsightSeverity severity = effectiveSeverity(row);
            List<String> limitations = new ArrayList<>();
            if (InsightRuleStatus.SAMPLE_BELOW_MINIMUM.name().equals(row.ruleStatus())) {
                limitations.add("有效样本 " + row.sampleSize() + " 低于规则门禁 "
                        + rule.map(InsightRule::minimumSampleCount).orElse(0)
                        + "，仅保留观测，不据此升 HIGH");
            }
            if (row.sliceCount() > 1) {
                limitations.add("该值取自 " + row.sliceCount() + " 个切片中的最差切片，不是总量");
            }

            LinkedHashMap<String, Object> insight = new LinkedHashMap<>();
            insight.put("insightId", "AIINS-" + row.metricId() + "-" + row.statistic());
            insight.put("metricId", row.metricId());
            insight.put("tabKey", rule.map(value -> value.primaryTab().key()).orElse(InsightTabKey.DIAGNOSIS.key()));
            insight.put("category", rule.map(InsightRule::category).orElse("未分类"));
            insight.put("severity", severity.name());
            insight.put("boundary", "L2");
            insight.put("conclusion", conclusionOf(row, rule));
            // ★ 必须走 renderTemplate：这两处 P1 曾原样透传模板，`{scope}` 会字面出现在页面上
            insight.put("impact", renderTemplate(rule.map(InsightRule::impactTemplate)
                    .orElse("影响待评估（该指标未配置规则文案）"), row));
            insight.put("recommendedAction", renderTemplate(rule.map(InsightRule::actionTemplate)
                    .orElse("先补齐该指标的判定规则，再决定处置动作"), row));
            insight.put("reviewCondition", reviewConditionOf(row, rule));
            insight.put("ownerDomain", rule.map(InsightRule::ownerDomain)
                    .filter(text -> !text.isBlank())
                    .orElse(row.responsibilityDomain()));
            insight.put("generatorVersion", GENERATOR_VERSION);
            insight.put("window", windowOf(row));
            insight.put("scope", row.scope());
            insight.put("confidence", null);
            // ★ 每条洞察的证据必须自带同窗坐标与版本，便于同页 / 跨页对账（§4.2）
            insight.put("evidence", List.of(evidenceOf(row)));
            insight.put("limitations", limitations);
            insight.put("links", linksOf(row));
            insights.add(insight);
        }
        return List.copyOf(insights);
    }

    /**
     * 排序与输出必须用**同一个**严重度（含低样本封顶），否则顺序与展示自相矛盾。
     * I-72 的样本数排序以此为前置：先按有效严重度分组，组内才比样本。
     */
    private InsightSeverity effectiveSeverity(InsightMetricCoverage row) {
        InsightSeverity severity = InsightSeverity.fromThreshold(row.thresholdStatus());
        if (InsightRuleStatus.SAMPLE_BELOW_MINIMUM.name().equals(row.ruleStatus())) {
            severity = severity.cappedBy(rules.forMetric(row.canonicalMetricId())
                    .map(InsightRule::lowSampleCap)
                    .orElse(InsightSeverity.MEDIUM));
        }
        return severity;
    }

    /** 只有「当窗有值 + 阈值判出异常」才是候选；STALE 与无阈值一律不进 Top。 */
    private static boolean isCandidate(InsightMetricCoverage row) {
        if (row.value() == null) {
            return false;
        }
        if (!InsightRuleStatus.DEFINED.name().equals(row.ruleStatus())) {
            return false;
        }
        return "RISK".equals(row.thresholdStatus()) || "WARN".equals(row.thresholdStatus());
    }

    /**
     * 「仅历史参考」分区（I-29 ①）：**最新点已超出新鲜度 SLA，但当时曾越过目录阈值**的项。
     *
     * ★ 存在的理由：`topInsights` 按 §4.2 刻意排除 STALE（否则 12 小时前的点会被当成当前告警）。
     *   但运行态实测 24h 下 `RISK:4 / WARN:1` **全部落在 STALE 项上** ⇒ 只做排除、不给出口，
     *   智能诊断的异常区在真实数据下恒为空，运维无法区分「确实没问题」与「压根判不了」。
     *
     * ★ 三条不可省的反误读标记（缺任一条都会让页面把它读成当前告警）：
     *   1. 字段名用 `referenceSeverity` 而**不是** `severity` —— 调用方若按 `severity` 取，
     *      拿到 undefined 而不是一个看起来能排序的 HIGH；
     *   2. `referenceOnly=true` 显式声明语义；
     *   3. `referenceSeverity` **封顶 MEDIUM**，永不出现 HIGH —— 与「小样本不得自动升 HIGH」同源纪律。
     *   原始事实不丢：`thresholdStatus` 仍原样带出 `RISK`/`WARN`，供人阅读，但不供机器当结论。
     */
    private List<Map<String, Object>> buildHistoricalReferences(List<InsightMetricCoverage> coverage) {
        List<Map<String, Object>> references = new ArrayList<>();
        for (InsightMetricCoverage row : coverage) {
            if (row.value() == null
                    || !InsightRuleStatus.STALE_REFERENCE_ONLY.name().equals(row.ruleStatus())) {
                continue;
            }
            if (!"RISK".equals(row.thresholdStatus()) && !"WARN".equals(row.thresholdStatus())) {
                continue; // 未越阈的历史点没有「参考」价值，不进本分区
            }
            Optional<InsightRule> rule = rules.forMetric(row.canonicalMetricId());
            InsightSeverity referenceSeverity = InsightSeverity.fromThreshold(row.thresholdStatus())
                    .cappedBy(InsightSeverity.MEDIUM);
            // ★ I-42：本分区文案写的是「最新点」，就必须用逐行的 `latestPointAt`；
            //   源级 `sourceUpdatedAt` 在同一次查询里所有行相同，会把陈旧度说小（实测差 2h35m）。
            Instant observedAt = row.latestPointAt() != null ? row.latestPointAt() : row.sourceUpdatedAt();
            Long observedAgeSeconds = row.latestPointAt() != null ? row.pointAgeSeconds() : row.ageSeconds();
            String ageText = ageTextOf(observedAgeSeconds);

            List<String> limitations = new ArrayList<>();
            limitations.add("最新点在新鲜度 SLA 之外" + (ageText == null ? "" : "（" + ageText + "）")
                    + "，仅作历史参考；不得作为当前告警或健康结论。");
            if (row.sliceCount() > 1) {
                limitations.add("该值取自 " + row.sliceCount() + " 个切片中的最差切片，不是总量。");
            }

            LinkedHashMap<String, Object> reference = new LinkedHashMap<>();
            reference.put("referenceId", "AIINS-REF-" + row.metricId() + "-" + row.statistic());
            reference.put("metricId", row.metricId());
            reference.put("displayName", row.displayName());
            reference.put("tabKey", rule.map(value -> value.primaryTab().key())
                    .orElse(InsightTabKey.DIAGNOSIS.key()));
            reference.put("category", rule.map(InsightRule::category).orElse("未分类"));
            // ★ 不是 `severity`：本分区没有任何「当前严重度」，取 severity 必得 null
            reference.put("referenceSeverity", referenceSeverity.name());
            reference.put("referenceOnly", true);
            reference.put("thresholdStatus", row.thresholdStatus());
            reference.put("thresholdNote", row.thresholdNote() == null ? "" : row.thresholdNote());
            reference.put("observedAt", observedAt == null ? "" : observedAt.toString());
            /** 本条的陈旧度**基于最新点**（I-42）；源级基准另存 `sourceAgeSeconds` 供审计。 */
            reference.put("ageSeconds", observedAgeSeconds);
            reference.put("sourceAgeSeconds", row.ageSeconds());
            reference.put("ageText", ageText == null ? "" : ageText);
            reference.put("conclusion", "【仅历史参考】" + conclusionOf(row, rule)
                    + "该结论基于最新点 " + (observedAt == null ? "未知时刻"
                    : observedAt.toString()) + "，已超出新鲜度 SLA，不构成当前告警。");
            reference.put("impact", renderTemplate(rule.map(InsightRule::impactTemplate)
                    .orElse("影响待评估（该指标未配置规则文案）"), row));
            reference.put("recommendedAction", "先恢复该指标的受治理产出（当前最新点距今 "
                    + (ageText == null ? "未知" : ageText) + "），恢复后再据新点重新判定；"
                    + "在此之前请勿据本条做处置。");
            reference.put("reviewCondition", reviewConditionOf(row, rule));
            reference.put("ownerDomain", rule.map(InsightRule::ownerDomain)
                    .filter(text -> !text.isBlank())
                    .orElse(row.responsibilityDomain()));
            reference.put("generatorVersion", GENERATOR_VERSION);
            reference.put("window", windowOf(row));
            reference.put("scope", row.scope());
            reference.put("confidence", null);
            reference.put("evidence", List.of(evidenceOf(row)));
            reference.put("limitations", limitations);
            reference.put("links", linksOf(row));
            references.add(reference);
        }
        references.sort((left, right) -> {
            int byThreshold = Integer.compare(
                    thresholdRank(String.valueOf(right.get("thresholdStatus"))),
                    thresholdRank(String.valueOf(left.get("thresholdStatus"))));
            if (byThreshold != 0) {
                return byThreshold;
            }
            return Long.compare(ageOf(left), ageOf(right));
        });
        return references.size() > HISTORICAL_REFERENCE_LIMIT
                ? List.copyOf(references.subList(0, HISTORICAL_REFERENCE_LIMIT))
                : List.copyOf(references);
    }

    /** RISK 排在 WARN 之前；未知一律最末。 */
    private static int thresholdRank(String thresholdStatus) {
        return switch (thresholdStatus) {
            case "RISK" -> 2;
            case "WARN" -> 1;
            default -> 0;
        };
    }

    /** 排序用的年龄：未知按「尽量旧」处理，避免把未知年龄排到最前冒充最新。 */
    private static long ageOf(Map<String, Object> reference) {
        Object age = reference.get("ageSeconds");
        return age instanceof Number number ? number.longValue() : Long.MAX_VALUE;
    }

    /**
     * 数据待办分区（§4.2「进入数据待办而非业务异常 Top5」）。
     *
     * ★ 六个桶**恒定存在**（计数可能为 0）：契约稳定，前端与 E2E 无需按「桶是否出现」分支。
     * ★ 对账关系：**各桶计数 + `autoJudged` 恒等于目录覆盖行数**。
     *   这里刻意**不给 `DEFINED`（可自动判定）建桶** —— 它不是缺口，塞进「待办」会让运维
     *   在待办清单里读到一堆无需处理的项。但它必须被单独计数，否则对账关系不闭合，
     *   缺口会被少算（首版把「各桶之和 == 目录项数」写进 note 就是这么错的，被用例逮出）。
     * ★ 每个 metric_id 只落一个桶（`ruleStatus` 是单值）⇒ 不会重复计数。
     * ★ 桶按 `ruleStatus` 划分，**不是按业务严重度** —— 本分区没有任何「异常」语义。
     */
    private Map<String, Object> buildDataBacklog(List<InsightMetricCoverage> coverage) {
        LinkedHashMap<InsightRuleStatus, List<InsightMetricCoverage>> grouped = new LinkedHashMap<>();
        for (InsightRuleStatus status : BACKLOG_BUCKETS) {
            grouped.put(status, new ArrayList<>());
        }
        long autoJudged = 0;
        long unclassified = 0;
        for (InsightMetricCoverage row : coverage) {
            InsightRuleStatus status = parseRuleStatus(row.ruleStatus());
            if (status == InsightRuleStatus.DEFINED) {
                autoJudged++;
                continue;
            }
            if (status == null) {
                // 兜底计数：解析不出的状态若被静默跳过，缺口就会被少算（对账关系即失效）
                unclassified++;
                continue;
            }
            if (grouped.containsKey(status)) {
                grouped.get(status).add(row);
            }
        }

        List<Map<String, Object>> buckets = new ArrayList<>();
        for (InsightRuleStatus status : BACKLOG_BUCKETS) {
            List<InsightMetricCoverage> rows = grouped.get(status);
            LinkedHashMap<String, Object> bucket = new LinkedHashMap<>();
            bucket.put("bucket", BACKLOG_BUCKET_KEYS.get(status));
            bucket.put("ruleStatus", status.name());
            bucket.put("label", backlogLabel(status));
            bucket.put("count", rows.size());
            bucket.put("metricIds", rows.stream()
                    .map(InsightMetricCoverage::metricId)
                    .limit(BACKLOG_SAMPLE_IDS)
                    .toList());
            LinkedHashMap<String, Integer> owners = new LinkedHashMap<>();
            rows.forEach(row -> owners.merge(
                    row.responsibilityDomain() == null || row.responsibilityDomain().isBlank()
                            ? "待指定责任方" : row.responsibilityDomain(),
                    1, Integer::sum));
            bucket.put("owners", owners);
            bucket.put("nextStep", nextStepOf(status));
            buckets.add(bucket);
        }

        long bucketed = buckets.stream()
                .mapToLong(bucket -> ((Number) bucket.get("count")).longValue())
                .sum();

        LinkedHashMap<String, Object> backlog = new LinkedHashMap<>();
        backlog.put("total", coverage.size());
        backlog.put("bucketed", bucketed);
        backlog.put("autoJudged", autoJudged);
        backlog.put("unclassified", unclassified);
        backlog.put("buckets", buckets);
        backlog.put("catalogVersion", catalog.catalogVersion());
        backlog.put("ruleVersion", rules.version());
        backlog.put("generatorVersion", GENERATOR_VERSION);
        backlog.put("note", "数据待办登记的是缺口与依赖责任方，不构成业务异常，"
                + "不得计入业务异常 Top5；各桶计数 + autoJudged（可自动判定、无需处理）"
                + " + unclassified 恒等于目录覆盖行数，据此可核对缺口未被少算。"
                + "unclassified 恒应为 0，非 0 表示出现了本服务不认识的状态。");
        return backlog;
    }

    private static InsightRuleStatus parseRuleStatus(String value) {
        if (value == null) {
            return null;
        }
        try {
            return InsightRuleStatus.valueOf(value);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    private static String backlogLabel(InsightRuleStatus status) {
        return switch (status) {
            case WAITING -> "目录等待态（等外部/上游合同）";
            case NO_DATA -> "当窗无观测点";
            case UNAVAILABLE -> "源查询未拿到数据（≠ 确实没有数）";
            case SCANNED_UNDEFINED -> "已扫描、未定义自动判定";
            case SAMPLE_BELOW_MINIMUM -> "有效样本低于规则门禁";
            case STALE_REFERENCE_ONLY -> "最新点超出新鲜度 SLA（另见 historicalReferences）";
            case DEFINED -> "可自动判定";
        };
    }

    private static String nextStepOf(InsightRuleStatus status) {
        return switch (status) {
            case WAITING -> "先改目录状态并等外部源/评测合同落地，源恢复不会自动变绿（I-24）。";
            case NO_DATA -> "核对该指标在当前窗口的生产者是否真的在打点。";
            case UNAVAILABLE -> "排查查询链路与受治理产出面，不要把它当「业务为 0」。";
            case SCANNED_UNDEFINED -> "先在指标字典补齐 target/threshold，再纳入自动判定。";
            case SAMPLE_BELOW_MINIMUM -> "积累样本或复核规则门禁，当前仅保留观测、不升 HIGH。";
            case STALE_REFERENCE_ONLY -> "先恢复受治理产出面（新点停写），再据新点重新判定。";
            case DEFINED -> "无需处理。";
        };
    }

    /** 展示层年龄文案；`null` / 负数（`-1` 表示窗内无点）一律返回 null，不伪造成「0 秒前」。 */
    private static String ageTextOf(Long ageSeconds) {
        if (ageSeconds == null || ageSeconds < 0) {
            return null;
        }
        if (ageSeconds < 60) {
            return ageSeconds + " 秒前";
        }
        if (ageSeconds < 3600) {
            return Math.round(ageSeconds / 60.0) + " 分钟前";
        }
        if (ageSeconds < 86400) {
            return String.format(java.util.Locale.ROOT, "%.1f 小时前", ageSeconds / 3600.0);
        }
        return String.format(java.util.Locale.ROOT, "%.1f 天前", ageSeconds / 86400.0);
    }

    /** 证据结构与 `topInsights` 共用一份实现：两处各写一遍必然漂移。 */
    private LinkedHashMap<String, Object> evidenceOf(InsightMetricCoverage row) {
        LinkedHashMap<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("metricId", row.metricId());
        evidence.put("statistic", row.statistic() == null ? "" : row.statistic());
        evidence.put("statisticWindow", row.statisticWindow() == null ? "" : row.statisticWindow());
        evidence.put("value", row.value() == null ? "" : row.value());
        evidence.put("unit", row.unit() == null ? "" : row.unit());
        evidence.put("displayUnit", row.displayUnit() == null ? "" : row.displayUnit());
        evidence.put("sampleSize", row.sampleSize());
        evidence.put("sliceCount", row.sliceCount());
        evidence.put("status", row.queryStatus());
        evidence.put("source", row.source() == null ? "" : row.source());
        evidence.put("sourceUpdatedAt", row.sourceUpdatedAt() == null ? "" : row.sourceUpdatedAt().toString());
        /** ★ I-42：`sourceUpdatedAt` 是源级基准；「本行的数取自几点」看这两个字段。 */
        evidence.put("latestPointAt", row.latestPointAt() == null ? "" : row.latestPointAt().toString());
        evidence.put("pointAgeSeconds", row.pointAgeSeconds());
        evidence.put("catalogVersion", catalog.catalogVersion());
        evidence.put("ruleVersion", rules.version());
        return evidence;
    }

    /** 数据待办桶的顺序即页面呈现顺序：先「等合同」，再「拿不到」，最后「未定义/样本不足」。 */
    private static final List<InsightRuleStatus> BACKLOG_BUCKETS = List.of(
            InsightRuleStatus.WAITING,
            InsightRuleStatus.UNAVAILABLE,
            InsightRuleStatus.NO_DATA,
            InsightRuleStatus.STALE_REFERENCE_ONLY,
            InsightRuleStatus.SCANNED_UNDEFINED,
            InsightRuleStatus.SAMPLE_BELOW_MINIMUM);

    private static final Map<InsightRuleStatus, String> BACKLOG_BUCKET_KEYS = Map.of(
            InsightRuleStatus.WAITING, "waiting",
            InsightRuleStatus.UNAVAILABLE, "unavailable",
            InsightRuleStatus.NO_DATA, "noData",
            InsightRuleStatus.STALE_REFERENCE_ONLY, "stale",
            InsightRuleStatus.SCANNED_UNDEFINED, "scannedUndefined",
            InsightRuleStatus.SAMPLE_BELOW_MINIMUM, "sampleBelowMinimum");

    /**
     * 阈值**数值短语**（`预警=3000 风险=5000`），专供结论文案使用。
     *
     * ★ 与 {@link #thresholdNote} 的分工必须守住：note 是「阈值出处 + 量纲归一过程」，
     *   含 `LTE` / `unit=ms` 这类面向审计的记号，**不能直接拼进给人看的句子** ——
     *   否则会得到「…高于目录阈值 目录阈值 LTE 预警=3000 风险=5000；已按 unit=ms 归一到与受治理值
     *   同量纲（解析值 预警=3000.0 风险=5000.0）」这种半句话重复、句尾还挂在开发者括号的文案
     *   （P2-2 运行态实测原文）。短语只保留人要读的两个数。
     *
     * 目录原始阈值串（如 `1%`/`97%`）自带单位，优先采用；缺省时回落到按 unit 归一的解析值。
     */
    private static String thresholdPhrase(
            BackendMetricCatalog.MetricDescriptor descriptor, Double warning, Double risk) {
        if (descriptor.thresholdOperator() == null
                || descriptor.thresholdOperator() == BackendMetricCatalog.ThresholdOperator.NONE) {
            return null;
        }
        String rawWarning = descriptor.warningThreshold();
        String rawRisk = descriptor.riskThreshold();
        String warningText = (rawWarning == null || rawWarning.isBlank()) ? formatNumber(warning) : rawWarning;
        String riskText = (rawRisk == null || rawRisk.isBlank()) ? formatNumber(risk) : rawRisk;
        if (warningText == null && riskText == null) {
            return null;
        }
        return "预警=" + (warningText == null ? "未定义" : warningText)
                + " 风险=" + (riskText == null ? "未定义" : riskText);
    }

    /**
     * 两层小数封顶并去掉多余的 0：`24000.0`→`24000`、`21188.505326699997`→`21188.51`。`null`→`null`。
     * ★ 审计所需的原始精度不在文案里，而在 `evidence.value`，两者分工明确、都不丢。
     */
    private static String formatNumber(Double value) {
        if (value == null) {
            return null;
        }
        return java.math.BigDecimal.valueOf(value)
                .setScale(2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }

    /**
     * 供**文案**使用的数值。
     *
     * ★ 原实现直接 `String.valueOf(value)` ⇒ 页面上出现「23999.999999999985毫秒」
     *   「21188.505326699997毫秒」这类浮点噪声（P2-2 运行态实测）。
     * ★ `unit=1` + `displayUnit=%` 表示「比值按百分数展示」：`0.0125` 必须写成 `1.25`，
     *   否则同一句里的阈值「风险=2%」与值不同量纲 —— 与 §7「API 和 UI 的数值、单位一致」冲突。
     */
    private static String valueText(InsightMetricCoverage row) {
        Double value = row.value();
        if (value == null) {
            return "无";
        }
        boolean asPercent = "%".equals(row.displayUnit()) && "1".equals(row.unit());
        return formatNumber(asPercent ? value * 100.0 : value);
    }

    /** 文案里的单位后缀：`%` 紧贴数字，其余单位前留一个空格（模板写作 `{value}{unit}`）。 */
    private static String unitSuffix(InsightMetricCoverage row) {
        String unit = row.displayUnit();
        if (unit == null || unit.isBlank()) {
            return "";
        }
        return "%".equals(unit) ? unit : " " + unit;
    }

    /**
     * 切片短语：空切片写 `总体`，否则写 `agent_id=bankAssistant, model=qwen3-14b`。
     * ★ 不要输出 `Map.toString()`（`{agent_id=bankAssistant}`）—— 那是 Java 表示，不是文案。
     */
    private static String scopePhrase(Map<String, String> scope) {
        if (scope == null || scope.isEmpty()) {
            return "总体";
        }
        return scope.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(java.util.stream.Collectors.joining(", "));
    }

    /**
     * **文案模板替换的唯一实现**：`conclusion` / `impact` / `recommendedAction` 三处共用。
     *
     * ★ 为什么必须共用：P1 只给 `conclusion` 做了 `{…}` 替换，`impact` 与 `recommendedAction`
     *   原样透传模板 ⇒ 接口与页面上真的出现「用户在 <b>{scope}</b> 切片下等待时间变长」这种字面占位符
     *   （P2-2 运行态实测）。三处各写一遍替换必然再次漂移，所以合成一个入口并统一加测试。
     */
    private static String renderTemplate(String template, InsightMetricCoverage row) {
        if (template == null) {
            return "";
        }
        return template
                .replace("{metricId}", row.metricId())
                .replace("{statistic}", row.statistic() == null ? "数值" : row.statistic())
                .replace("{value}", valueText(row))
                .replace("{unit}", unitSuffix(row))
                .replace("{threshold}", row.thresholdPhrase() == null ? "未定义" : row.thresholdPhrase())
                .replace("{scope}", scopePhrase(row.scope()));
    }

    private static String conclusionOf(InsightMetricCoverage row, Optional<InsightRule> rule) {
        String template = rule.map(InsightRule::conclusionTemplate)
                .orElse("{metricId} 的 {statistic} 为 {value}{unit}，超过目录定义的阈值。");
        return renderTemplate(template, row);
    }

    private static String windowOf(InsightMetricCoverage row) {
        return row.statisticWindow() == null ? "" : row.statisticWindow();
    }

    /**
     * 复核条件（P3）：关闭一条命中要满足什么，以及**凭什么判定它已经好了**。
     *
     * ★ 为什么必须由后端生成而不是页面拼：关闭条件里含「连续 N 个窗口」这个**策略数字**
     *   与目录阈值（`thresholdPhrase`）。页面侧各写一遍必然漂移，于是同一条命中在
     *   「智能诊断」与「Agent 性能」两处会给出不同的关闭标准——这类不一致没有人能发现。
     * ★ 为什么必须显式写「恢复产出」这一支：现场 42 项是 STALE（点已过期）而非「值已恢复」。
     *   对这类项，「连续 N 窗不越阈」根本无法评估 ⇒ 关闭条件必须先写「恢复产出」。
     */
    private static String reviewConditionOf(InsightMetricCoverage row, Optional<InsightRule> rule) {
        int windows = rule.map(InsightRule::reviewWindows).orElse(InsightRule.DEFAULT_REVIEW_WINDOWS);
        String threshold = row.thresholdPhrase() == null ? "目录阈值" : row.thresholdPhrase();
        return "复核条件：先恢复 " + row.metricId() + " 的受治理产出，再连续 " + windows
                + " 个同窗周期不再越阈（当前阈值 " + threshold + "）；满足前该项保持开启，"
                + "不因「本轮未再出现」而自动关闭。";
    }

    /**
     * 下钻链接（P3）：受治理指标 → 指标实时监控（带 ID 直达）。
     *
     * ★ 修正一处真缺陷：此前这里硬编码 `/metrics?metricId=…`，而前端路由表里
     *   **根本没有 `/metrics`**（只有 `/catalog` 与 `/metric-dictionary`）⇒ 该链接
     *   在任何页面上点开都是死链，且没人发现，因为前端从未渲染过 `links` 字段。
     *   现在改为**结构化**输出（含 `kind`/`label`），前端按 `kind` 渲染，
     *   路由变更时只需改这一处，不会散落在组件里。
     *
     * ★ 为什么这里**只有一条**链接：设计 §5 提到「跳指标实时监控 / 指标字典」两条路，
     *   但指标字典页不解析 `?metricId=`（它的筛选键由后端 `listDictionary` 决定，
     *   不在本轮改动范围内）。发一条目标端会忽略参数的链接，就是又一次「点开没反应」——
     *   死链的成因不同、表现完全相同。要么两条路都真的通，要么只发通的那条。
     */
    private static List<Map<String, Object>> linksOf(InsightMetricCoverage row) {
        LinkedHashMap<String, Object> catalog = new LinkedHashMap<>();
        catalog.put("kind", "metric-catalog");
        catalog.put("label", "在指标实时监控中查看 " + row.metricId());
        catalog.put("href", "/catalog?metricId=" + row.metricId());
        return List.of(catalog);
    }

    private Map<String, Object> buildTabSummaries(
            List<InsightMetricCoverage> coverage,
            List<Map<String, Object>> topInsights,
            List<Map<String, Object>> historicalReferences) {
        LinkedHashMap<String, Object> summaries = new LinkedHashMap<>();
        for (InsightTabKey tab : InsightTabKey.values()) {
            List<InsightRule> tabRules = rules.forTab(tab);
            // ★ 诊断 Tab 是**全目录巡检**（设计 §5）：它的切片回全量候选与全量参考
            //   （见 `tab()`）。若这里的计数仍按「候选自身 `tabKey` 是否等于 diagnosis」过滤，
            //   就会出现「切片回 5 条、汇总说 1 条」——同一份清单两个数，读者无从判断谁对。
            //   运行态实测正是 `referenceCount=1` vs 切片 5 条。
            boolean wholeCatalog = tab == InsightTabKey.DIAGNOSIS;
            LinkedHashMap<String, Object> summary = new LinkedHashMap<>();
            summary.put("displayName", tab.displayName());
            /** `true` 表示本 Tab 的计数是**目录级**的，不能与其它 Tab 的同名字段直接横向比较 */
            summary.put("wholeCatalog", wholeCatalog);
            summary.put("ruleCount", tabRules.size());
            summary.put("metricIds", tabRules.stream().map(InsightRule::metricId).toList());
            summary.put("candidateCount", wholeCatalog ? topInsights.size() : topInsights.stream()
                    .filter(insight -> tab.key().equals(insight.get("tabKey"))).count());
            // ★ 只报候选数会让「本 Tab 当前无可判定结论」看起来像「这个 Tab 没接指标」，
            //   参考数必须一并给出，页面才能区分「没问题」与「判不了」（I-29）
            summary.put("referenceCount", wholeCatalog ? historicalReferences.size()
                    : historicalReferences.stream()
                            .filter(reference -> tab.key().equals(reference.get("tabKey"))).count());
            summary.put("withValue", coverage.stream()
                    .filter(row -> tabRules.stream()
                            .anyMatch(rule -> rule.metricId().equals(row.metricId())))
                    .filter(row -> row.value() != null)
                    .count());
            summaries.put(tab.key(), summary);
        }
        summaries.put("all", Map.of(
                "coverage", coverage.size(),
                "ruleCount", rules.size(),
                "generatorVersion", GENERATOR_VERSION));
        return summaries;
    }

    /**
     * 快照 ID（B1-R03：必须包含范围段）。
     *
     * <p>★ 首版缺陷（由 InsightScopeIsolationTest 的 RED 运行逮住）：ID 只含
     * 目录/规则/窗口，不含范围 ⇒ A/B 同窗不同授权生成**相同** ID，
     * `bySnapshotId` 索引互相覆盖 —— 后构建者「偷走」先构建者的快照，
     * A 取自己的 ID 会命中 B 的条目被误判 404，refresh/撤权场景同样错乱。
     * 修复：追加 `指纹@授权版本`；该 ID 对前端只作不透明对账令牌使用，
     * 测试只断言 isNotEmpty/相等性，因此长度变化无兼容性影响。</p>
     */
    private String snapshotId(InsightWindow window, InsightScopeContext scope) {
        return "snap-" + catalog.catalogVersion() + "-" + rules.version()
                + "-" + window.range() + "-" + window.to().getEpochSecond()
                + "-" + scope.scopeSegment();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() || "N/A".equals(value) ? null : value;
    }
}
