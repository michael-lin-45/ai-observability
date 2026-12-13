package com.observability.insight;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.service.MetricsQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P1 统一证据快照的合同用例（组 B 子集）。
 *
 * 这些用例钉住的是**诚实性**，不是实现细节：
 *   - 覆盖必须 N/N，且 N 与发布目录版本/源 SHA 一致（§7 第一门槛）；
 *   - WAITING_* 必须短路，不发无意义源查询（I-24）；
 *   - 单项失败必须隔离，不能让整份快照塌掉（§4.1）；
 *   - 小样本不得自动升 HIGH（§7 第三门槛 / I-13）；
 *   - STALE 只作历史参考，不得出当前结论（§4.2）；
 *   - **STALE 也不得人间蒸发**：越阈的项必须从 `historicalReferences` 出去（I-29 ①）；
 *   - 数据待办六桶必须逐行可对账，且 `unavailable` 不得混作 `noData`（P2-1）；
 *   - 比值型指标不得重复乘 100（§4.2 / AIINS-SNP-11）。
 */
class InsightSnapshotServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-17T06:13:00Z");

    /**
     * B1-R03：既有合同用例统一挂单系统授权范围。
     * mock 的 queryGovernedBatch 不区分 grantedSystemKeys，因此覆盖/阈值/待办等
     * 合同断言语义零变化；范围隔离本身由 InsightScopeIsolationTest 单独钉住。
     */
    private static final InsightScopeContext SCOPE =
            InsightScopeContext.of(List.of("L0-DomainRouter"), "authv-test");

    private BackendMetricCatalog catalog;
    private MetricsQueryService metrics;
    private InsightSnapshotService service;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        metrics = mock(MetricsQueryService.class);
        service = new InsightSnapshotService(catalog, metrics, new InsightRuleRegistry());
    }

    /** 所有被请求的指标都返回「同一切片、FRESH、P95=1200ms、count=40」。 */
    private void answerEveryRequestWithFreshSingleSlice() {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.FRESH, query.to(), "prometheus",
                    List.of(point(query.to(), 1_200.0, 40.0, Map.of("result", "completed"))))));
            return results;
        });
    }

    private static MetricPoint point(Instant at, Double p95, Double count, Map<String, String> tags) {
        return new MetricPoint(at, p95, count, p95 * count, p95 * 0.5, p95, p95 * 1.2, tags);
    }

    private static MetricQueryResult result(
            MetricQuery query,
            MetricDataStatus status,
            Instant updatedAt,
            String source,
            List<MetricPoint> points) {
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(), points,
                status, updatedAt, 30, source);
    }

    private InsightMetricCoverage rowOf(InsightSnapshot snapshot, String metricId) {
        return snapshot.coverage().stream()
                .filter(row -> metricId.equals(row.metricId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("覆盖清单缺少 " + metricId));
    }

    @Test
    void snapshotCoversEveryPublishedMetricAndCarriesTheCatalogAndRuleEnvelope() {
        answerEveryRequestWithFreshSingleSlice();

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);

        assertThat(snapshot.coverage()).hasSize(catalog.listCatalog().size());
        assertThat(snapshot.catalogVersion()).isEqualTo(catalog.catalogVersion());
        assertThat(snapshot.sourceSha256()).isEqualTo(catalog.sourceSha256());
        assertThat(snapshot.ruleVersion()).isNotBlank();
        assertThat(snapshot.snapshotId()).isNotBlank();
        assertThat(snapshot.window().range()).isEqualTo(InsightWindow.RANGE_6H);
        assertThat(snapshot.window().step()).isEqualTo("5m");
        assertThat(snapshot.window().to()).isEqualTo(InsightWindow.floorToStep(NOW));
        assertThat(snapshot.generatedAt()).isNotNull();

        Map<String, Object> readiness = snapshot.dataReadiness();
        assertThat(readiness.get("coverageNumerator")).isEqualTo(snapshot.coverage().size());
        assertThat(readiness.get("coverageDenominator")).isEqualTo(catalog.listCatalog().size());
        assertThat(readiness.get("catalogVersion")).isEqualTo(catalog.catalogVersion());
    }

    @Test
    void waitingCatalogMetricsAreShortCircuitedWithoutAnySourceQuery() {
        answerEveryRequestWithFreshSingleSlice();

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);

        Set<String> waiting = catalog.listCatalog().stream()
                .filter(entry -> entry.status() == BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE
                        || entry.status() == BackendMetricCatalog.ImplementationStatus.WAITING_EXTERNAL
                        || entry.status() == BackendMetricCatalog.ImplementationStatus.WAITING_EVALUATION)
                .map(BackendMetricCatalog.MetricCatalogEntry::canonicalMetricId)
                .collect(Collectors.toSet());
        assertThat(waiting).isNotEmpty();

        ArgumentCaptor<Map<String, MetricQuery>> captor = ArgumentCaptor.forClass(Map.class);
        verify(metrics, atLeastOnce()).queryGovernedBatch(captor.capture());
        Set<String> queried = captor.getAllValues().stream()
                .flatMap(batch -> batch.keySet().stream())
                .collect(Collectors.toSet());
        assertThat(queried).doesNotContainAnyElementsOf(waiting);

        // 短路不等于从覆盖清单里消失：等待项仍须逐项列出并带责任域
        assertThat(snapshot.coverage()).hasSize(catalog.listCatalog().size());
        InsightMetricCoverage waitingRow = rowOf(snapshot, "QLT-025");
        assertThat(waitingRow.catalogStatus()).isEqualTo("WAITING_EXTERNAL");
        assertThat(waitingRow.value()).isNull();
        assertThat(waitingRow.queryStatus()).startsWith("WAITING_");
        assertThat(waitingRow.ruleStatus()).isEqualTo(InsightRuleStatus.WAITING.name());
        assertThat(waitingRow.reason()).contains("未发源查询");
        assertThat(waitingRow.responsibilityDomain()).isNotBlank();
    }

    @Test
    void oneFailingMetricIsIsolatedAndStillReportedInTheCoverageList() {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> {
                if ("RUN-001".equals(id)) {
                    results.put(id, MetricQueryResult.unavailable(query, "batch-query"));
                    return;
                }
                results.put(id, result(query, MetricDataStatus.FRESH, query.to(), "prometheus",
                        List.of(point(query.to(), 1_200.0, 40.0, Map.of()))));
            });
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);

        assertThat(snapshot.coverage()).hasSize(catalog.listCatalog().size());
        InsightMetricCoverage failed = rowOf(snapshot, "RUN-001");
        assertThat(failed.queryStatus()).isEqualTo(MetricDataStatus.UNAVAILABLE.name());
        assertThat(failed.value()).isNull();
        // ★ 「没拿到数」不得被写成「确实没有数」：UNAVAILABLE ≠ NO_DATA
        assertThat(failed.ruleStatus()).isEqualTo(InsightRuleStatus.UNAVAILABLE.name());
        assertThat(failed.ruleStatus()).isNotEqualTo(InsightRuleStatus.NO_DATA.name());
        assertThat(failed.reason()).contains("源查询不可用");
        assertThat(snapshot.dataReadiness().get("coverageDenominator"))
                .isEqualTo(catalog.listCatalog().size());
        assertThat(snapshot.dataReadiness().get("unavailable")).isEqualTo(1L);
    }

    @Test
    void smallSampleNeverEscalatesToHighEvenWhenTheCatalogThresholdIsExceeded() {
        // RUN-001 目录阈值 LTE 3000/5000 毫秒；这里给 count=4 且 P95=54000ms（远超 risk）
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.FRESH, query.to(), "prometheus",
                    List.of(point(query.to(), 54_000.0, 4.0, Map.of("agent_id", "bankAssistant"))))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);

        InsightMetricCoverage row = rowOf(snapshot, "RUN-001");
        assertThat(row.value()).isEqualTo(54_000.0);
        assertThat(row.sampleSize()).isEqualTo(4L);
        assertThat(row.ruleStatus()).isEqualTo(InsightRuleStatus.SAMPLE_BELOW_MINIMUM.name());
        assertThat(row.reason()).contains("还差 16", "仅作观测线索");
        assertThat(row.thresholdStatus()).isEqualTo("RISK");
        assertThat(snapshot.topInsights()).isEmpty();
    }

    @Test
    void waveFiveRulesExposeOnlyObservation() {
        InsightRuleRegistry registry = new InsightRuleRegistry();
        for (String id : List.of("AGT-016", "AGT-017", "AGT-018", "AGT-019", "AGT-020",
                "REL-003", "REL-006", "REL-015", "QLT-024", "BUS-019")) {
            assertThat(registry.forMetric(id)).as(id).isPresent().get()
                    .extracting(InsightRule::observationOnly).isEqualTo(true);
        }
        assertThat(registry.forMetric("BUS-015")).isEmpty();
        assertThat(registry.version()).isEqualTo(InsightRuleRegistry.RULE_VERSION);
    }

    @Test
    void staleMetricsStayReferenceOnlyAndNeverProduceACurrentConclusion() {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.STALE, query.to().minusSeconds(3600), "sql-fallback",
                    List.of(point(query.to().minusSeconds(3600), 999_999.0, 40.0, Map.of())))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);

        InsightMetricCoverage row = rowOf(snapshot, "RUN-001");
        assertThat(row.queryStatus()).isEqualTo(MetricDataStatus.STALE.name());
        assertThat(row.ruleStatus()).isEqualTo(InsightRuleStatus.STALE_REFERENCE_ONLY.name());
        assertThat(row.value()).isEqualTo(999_999.0);
        assertThat(row.ageSeconds()).isNotNull();
        assertThat(row.reason()).contains("历史参考");
        // STALE 不得进入「业务异常 Top5」—— 否则 12 小时前的点会被当成当前告警
        assertThat(snapshot.topInsights()).isEmpty();
        // 目录等待态的那批永不参与查询，因此 stale 只可能等于「可查询目录项数」，
        // 不能写成 coverage 总数（96）—— 这里按目录派生，不写死数字
        long waitingRows = catalog.listCatalog().stream()
                .filter(entry -> entry.status() == BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE
                        || entry.status() == BackendMetricCatalog.ImplementationStatus.WAITING_EXTERNAL
                        || entry.status() == BackendMetricCatalog.ImplementationStatus.WAITING_EVALUATION)
                .count();
        long queryableRows = catalog.listCatalog().size() - waitingRows;
        assertThat(queryableRows).isPositive();
        assertThat(snapshot.dataReadiness().get("stale")).isEqualTo(queryableRows);
        assertThat(snapshot.dataReadiness().get("waiting")).isEqualTo(waitingRows);
        assertThat(snapshot.dataReadiness().get("withValue")).isEqualTo(queryableRows);
    }

    @Test
    void ratioMetricsKeepFractionValuesAndAreNotScaledByHundredTwice() {
        // REL-005 服务错误率：unit=1、displayUnit=%，目录阈值 1% / 2%
        // 受治理返回的就是分数 0.012 → 应判 WARN（超过 1% 但未到 2%），且值本身不得被改动
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.FRESH, query.to(), "prometheus",
                    List.of(point(query.to(), 0.012, 200.0, Map.of("model", "qwen3-14b"))))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);

        InsightMetricCoverage row = rowOf(snapshot, "REL-005");
        assertThat(row.value()).isEqualTo(0.012);
        assertThat(row.displayUnit()).isEqualTo("%");
        assertThat(row.thresholdStatus()).isEqualTo("WARN");
        assertThat(row.thresholdNote()).contains("1%");
    }

    @Test
    void everyRuleMetricIsPresentInThePublishedCatalogSoNoGuessedIdEntersTheBatch() {
        answerEveryRequestWithFreshSingleSlice();

        service.build(InsightWindow.RANGE_6H, NOW, SCOPE);

        Set<String> published = catalog.listCatalog().stream()
                .map(BackendMetricCatalog.MetricCatalogEntry::canonicalMetricId)
                .collect(Collectors.toSet());
        ArgumentCaptor<Map<String, MetricQuery>> captor = ArgumentCaptor.forClass(Map.class);
        verify(metrics, atLeastOnce()).queryGovernedBatch(captor.capture());
        Set<String> batchIds = captor.getAllValues().stream()
                .flatMap(batch -> batch.keySet().stream())
                .collect(Collectors.toSet());
        assertThat(batchIds).isNotEmpty();
        // 封套校验是全有或全无：混入一个目录外 ID，整批 400（I-23）
        assertThat(published).containsAll(batchIds);
    }

    @Test
    void everyRuleBindsToAPublishedCatalogMetricSoNoRuleIsDeadCode() {
        Set<String> published = catalog.listCatalog().stream()
                .map(BackendMetricCatalog.MetricCatalogEntry::canonicalMetricId)
                .collect(Collectors.toSet());
        Set<String> ruleIds = new InsightRuleRegistry().rules().stream()
                .map(InsightRule::metricId)
                .collect(Collectors.toSet());

        assertThat(ruleIds).isNotEmpty();
        // 规则表里写错一个 ID 不会报错，只会静默变成永不命中的死规则 —— 这条用例钉住它
        assertThat(published).containsAll(ruleIds);
        assertThat(new InsightRuleRegistry().judgedCount()).isPositive();
    }

    @Test
    void unsupportedWindowIsRejectedInsteadOfSilentlyFallingBackToTwentyFourHours() {
        assertThat(InsightWindow.supportedRanges()).containsExactly("30m", "1h", "6h", "24h", "7d", "30d", "90d");
        assertThat(InsightWindow.of("7d", NOW).step()).isEqualTo("1h");
        assertThat(InsightWindow.of("7d", NOW).mode()).isEqualTo(InsightWindow.MODE_REVIEW);
        assertThat(InsightWindow.of("30d", NOW).step()).isEqualTo("1d");
        assertThat(InsightWindow.of("90d", NOW).step()).isEqualTo("1d");

        List<String> accepted = new ArrayList<>();
        for (String range : List.of("14d", "120d", "", "1H")) {
            try {
                service.build(range, NOW, SCOPE);
                accepted.add(range);
            } catch (IllegalArgumentException expected) {
                // 期望被显式拒绝
            }
        }
        assertThat(accepted).isEmpty();
    }

    // ─────────────────────────────────────────────── P2-1：仅历史参考 / 数据待办分区

    /**
     * ★ I-29 的核心用例：把「STALE 不得进当前告警」与「STALE 不得人间蒸发」**同时**钉住。
     *
     * 只做前者（本仓 P1 时的状态）会让真实数据下的异常区恒为空 —— 实测 24h 的
     * `RISK:4 / WARN:1` 全部落在 STALE 项上，于是 `topInsights=0`，页面一片空白，
     * 运维无法区分「确实没问题」与「压根判不了」。
     */
    @Test
    void staleRiskRowsMustStillBeReportedButOnlyAsHistoricalReferences() {
        // ★ 点必须建在 NOW 上而不是 window.to() 上：`ageSeconds` 是「now − 点时间」，
        //   用 to() 建点会白吃一个对齐偏移（floorToStep 的 3 分钟），让断言变成猜数
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.STALE, NOW.minusSeconds(45_000), "sql-fallback",
                    List.of(point(NOW.minusSeconds(45_000), 999_999.0, 40.0,
                            Map.of("agent_id", "bankAssistant"))))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);

        // ① 仍然不得进入「当前告警」
        assertThat(snapshot.topInsights()).isEmpty();
        // ② 但必须有出口承载它们，否则页面无法区分「没问题」与「判不了」
        assertThat(snapshot.historicalReferences()).isNotEmpty();

        Map<String, Object> reference = snapshot.historicalReferences().get(0);
        // ③ 三条反误读标记缺一不可：字段名 / 显式标记 / 封顶 MEDIUM
        assertThat(reference).doesNotContainKey("severity");
        assertThat(reference.get("referenceSeverity")).isIn("LOW", "MEDIUM");
        assertThat(reference.get("referenceSeverity")).isNotEqualTo("HIGH");
        assertThat(reference.get("referenceOnly")).isEqualTo(true);
        // ④ 原始事实不丢（供人阅读），但文案必须点明「不构成当前告警」
        assertThat(reference.get("thresholdStatus")).isEqualTo("RISK");
        assertThat(String.valueOf(reference.get("conclusion"))).contains("仅历史参考");
        assertThat(String.valueOf(reference.get("conclusion"))).contains("不构成当前告警");
        assertThat(String.valueOf(reference.get("limitations"))).contains("不得作为当前告警");
        // ⑤ 年龄必须带出来：只说「参考」不带时间，读者无法判断有多旧
        assertThat(((Number) reference.get("ageSeconds")).longValue()).isEqualTo(45_000L);
        assertThat(String.valueOf(reference.get("ageText"))).contains("小时前");
        // ⑥ 证据同源：与 topInsights 共用一份证据结构，可跨页对账
        assertThat(String.valueOf(reference.get("evidence"))).contains("catalogVersion");
        // ⑦ 全量不变量：参考分区**只能**装下当时真的越过阈值的项
        assertThat(snapshot.historicalReferences())
                .allSatisfy(row -> assertThat(row.get("thresholdStatus")).isIn("RISK", "WARN"));
    }

    /** 反向：当窗新鲜且越阈的项只能出现在 `topInsights`，不得同时出现在参考分区（防重复计数）。 */
    @Test
    void freshRiskRowsGoToTopInsightsOnlyAndAreNeverDuplicatedAsReferences() {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.FRESH, query.to(), "prometheus",
                    List.of(point(query.to(), 999_999.0, 40.0, Map.of())))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);

        assertThat(snapshot.topInsights()).isNotEmpty();
        assertThat(snapshot.historicalReferences()).isEmpty();
    }

    /**
     * 边界：STALE 但**确实没越阈**的项，两个分区都不该出现 —— 参考分区不是「所有 STALE 的垃圾桶」。
     *
     * ★ 本用例的第一版曾用「全指标给同一个值」来造「没越阈」，结果被自己逮住：
     *   同一个 100.0 对毫秒型指标（RUN-001，阈值 3000/5000ms）是安全值，
     *   对**比率型指标**（unit=1、阈值 1%/2%）却是巨值 ⇒ 大批项照样 RISK。
     *   一个值不可能对全目录都安全，故这里改成「对着某个具体 ID 断言 + 全量不变量」。
     */
    @Test
    void staleRowsThatNeverCrossedAThresholdStayOutOfTheReferencePartition() {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.STALE, query.to().minusSeconds(3_600), "sql-fallback",
                    List.of(point(query.to().minusSeconds(3_600), 100.0, 40.0, Map.of())))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);

        // RUN-001 的阈值是毫秒级 LTE 3000/5000 ⇒ 100ms 不可能越阈
        InsightMetricCoverage run001 = rowOf(snapshot, "RUN-001");
        assertThat(run001.ruleStatus()).isEqualTo(InsightRuleStatus.STALE_REFERENCE_ONLY.name());
        assertThat(run001.thresholdStatus()).isEqualTo("OK");
        assertThat(snapshot.topInsights()).isEmpty();
        assertThat(snapshot.historicalReferences())
                .noneMatch(row -> "RUN-001".equals(row.get("metricId")));
        assertThat(snapshot.historicalReferences())
                .allSatisfy(row -> assertThat(row.get("thresholdStatus")).isIn("RISK", "WARN"));
    }

    /**
     * 数据待办必须**逐行可对账**：`各桶 + autoJudged + unclassified == 目录覆盖行数`。
     *
     * 这条用例防的是「桶按 ruleStatus 分组但漏掉了某个状态」—— 漏一个状态不会报错，
     * 只会让缺口在页面上少算，读者以为覆盖更完整。
     * ★ 本用例首跑就逮住了我自己的过度声明：首版 note 写「各桶之和恒等于目录项数」，
     *   而 `DEFINED`（可自动判定、不是缺口）不在六桶里 ⇒ 实测 62 ≠ 96。
     */
    @Test
    void dataBacklogBucketsAccountForEveryRowInTheCatalogCoverage() {
        answerEveryRequestWithFreshSingleSlice();

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);
        Map<String, Object> backlog = snapshot.dataBacklog();

        assertThat(backlog.get("total")).isEqualTo(snapshot.coverage().size());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> buckets = (List<Map<String, Object>>) backlog.get("buckets");
        // 契约稳定：桶恒定存在（计数可为 0），前端与 E2E 不需要按「桶是否出现」分支
        assertThat(buckets).hasSize(6);
        assertThat(buckets.stream().map(bucket -> String.valueOf(bucket.get("bucket"))))
                .containsExactly("waiting", "unavailable", "noData", "stale",
                        "scannedUndefined", "sampleBelowMinimum");

        long sum = buckets.stream()
                .mapToLong(bucket -> ((Number) bucket.get("count")).longValue())
                .sum();
        assertThat(sum).isEqualTo(((Number) backlog.get("bucketed")).longValue());
        // 闭合关系：任何一行都必须落进「六桶之一 / 可自动判定 / 无法分类」三者且仅其一
        assertThat(sum
                + ((Number) backlog.get("autoJudged")).longValue()
                + ((Number) backlog.get("unclassified")).longValue())
                .isEqualTo((long) snapshot.coverage().size());
        // 无法分类的行应为 0；非 0 就意味着有缺口被静默吞掉
        assertThat(((Number) backlog.get("unclassified")).longValue()).isZero();
        assertThat(String.valueOf(backlog.get("note"))).contains("autoJudged");

        // 等待桶的计数必须与 readiness 的 waiting 一致，否则同一事实两个数
        Map<String, Object> waitingBucket = buckets.stream()
                .filter(bucket -> "waiting".equals(bucket.get("bucket")))
                .findFirst()
                .orElseThrow();
        assertThat(((Number) waitingBucket.get("count")).longValue())
                .isEqualTo(((Number) snapshot.dataReadiness().get("waiting")).longValue());
        assertThat(((Number) waitingBucket.get("count")).longValue()).isPositive();
        // 每个桶都要交代「下一步做什么」，否则待办清单等于只报忧不给出路
        buckets.forEach(bucket -> assertThat(String.valueOf(bucket.get("nextStep"))).isNotBlank());
    }

    /** 「没拿到数」必须落进 `unavailable` 桶，不得被算作 `noData`（I-25 同源纪律）。 */
    @Test
    void unavailableRowsLandInTheirOwnBacklogBucketAndNeverAsNoData() {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> {
                if ("RUN-001".equals(id)) {
                    results.put(id, MetricQueryResult.unavailable(query, "snapshot-batch"));
                    return;
                }
                results.put(id, result(query, MetricDataStatus.FRESH, query.to(), "prometheus",
                        List.of(point(query.to(), 1_200.0, 40.0, Map.of()))));
            });
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> buckets = (List<Map<String, Object>>) snapshot.dataBacklog().get("buckets");
        Map<String, Object> unavailable = bucketOf(buckets, "unavailable");
        Map<String, Object> noData = bucketOf(buckets, "noData");

        assertThat(((Number) unavailable.get("count")).longValue()).isEqualTo(1L);
        assertThat(String.valueOf(unavailable.get("metricIds"))).contains("RUN-001");
        assertThat(((Number) noData.get("count")).longValue()).isZero();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> bucketOf(List<Map<String, Object>> buckets, String key) {
        return buckets.stream()
                .filter(bucket -> key.equals(bucket.get("bucket")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("数据待办缺少桶 " + key));
    }

    /**
     * ★ 同一份清单不得有两个数：诊断 Tab 是**全目录巡检**，它的切片回全量候选与全量参考，
     *   因此 `tabSummaries.diagnosis` 的计数也必须按全量算。
     *
     * 这条用例钉的是运行态实测到的不一致：`tabSummaries.diagnosis.referenceCount=1`
     * 而 `/tabs/diagnosis` 实际回 5 条参考项 —— 读者无从判断哪个数才对。
     */
    @Test
    void diagnosisTabSummaryCountsMustMatchItsOwnWholeCatalogSlice() {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.STALE, query.to().minusSeconds(3_600), "sql-fallback",
                    List.of(point(query.to().minusSeconds(3_600), 999_999.0, 40.0,
                            Map.of("agent_id", "bankAssistant"))))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);

        @SuppressWarnings("unchecked")
        Map<String, Object> diag = (Map<String, Object>) snapshot.tabSummaries().get("diagnosis");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sliceRefs =
                (List<Map<String, Object>>) service.tab(InsightWindow.RANGE_24H, "diagnosis", SCOPE)
                        .get("historicalReferences");

        assertThat(snapshot.historicalReferences()).isNotEmpty();
        assertThat(sliceRefs).hasSameSizeAs(snapshot.historicalReferences());
        // 汇总数 == 切片数（这正是运行态对不上的那个数）
        assertThat(((Number) diag.get("referenceCount")).intValue()).isEqualTo(sliceRefs.size());
        assertThat(((Number) diag.get("candidateCount")).intValue())
                .isEqualTo(snapshot.topInsights().size());
        // 必须自带标记，避免有人把诊断的目录级计数与其它 Tab 的同名字段横向比较
        assertThat(diag.get("wholeCatalog")).isEqualTo(true);

        @SuppressWarnings("unchecked")
        Map<String, Object> perf = (Map<String, Object>) snapshot.tabSummaries().get("perf");
        assertThat(perf.get("wholeCatalog")).isEqualTo(false);
        // 非诊断 Tab 仍按各自规则收窄，且不超过全量
        long perfScoped = snapshot.historicalReferences().stream()
                .filter(reference -> "perf".equals(reference.get("tabKey")))
                .count();
        assertThat(((Number) perf.get("referenceCount")).intValue()).isEqualTo((int) perfScoped);
    }

    /* ==================== P2-2：面向人的文案（模板替换 / 精度 / 量纲 / 切片） ==================== */

    /**
     * 让所有指标都返回「FRESH、超阈」⇒ 既有 `topInsights` 也有 `historicalReferences`。
     *
     * ★ **必须按 metricId 给量纲相符的值**：首版对所有指标都灌 23999.999999999985，
     *   而 REL-005 是 `unit=1` / `displayUnit=%` 的比值型 ⇒ 被渲染成 `2400000%`，用例自伤。
     *   「一个值不可能对全目录都安全」与 I-31 同族。
     */
    private void answerEveryRequestWithFreshBreachingValues(Map<String, String> tags) {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.FRESH, query.to(), "prometheus",
                    List.of(point(query.to(), breachValueOf(id), 40.0, tags)))));
            return results;
        });
    }

    /** RUN-001 用运行态实测的浮点噪声值；REL-005（比值型）用分数 0.012（= 1.2%，超 1% 预警）。 */
    private static double breachValueOf(String metricId) {
        return "REL-005".equals(metricId) ? 0.012 : 23_999.999999999985;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> insightOf(InsightSnapshot snapshot, String metricId) {
        return snapshot.topInsights().stream()
                .filter(insight -> metricId.equals(insight.get("metricId")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("候选池缺少 " + metricId));
    }

    /** 依次收集三个面向人的字段，用于统一断言。 */
    private static List<String> proseFieldsOf(Map<String, Object> entry) {
        List<String> texts = new ArrayList<>();
        // ★ P3 起把 `reviewCondition` 一并纳入：它同样会原样渲染到页面上，
        //   如果将来它的模板里带 `{...}`，这条守卫必须能拦住（I-47「守卫要覆盖所有会渲染文案的面」）。
        for (String key : List.of("conclusion", "impact", "recommendedAction", "reviewCondition")) {
            if (entry.get(key) != null) {
                texts.add(String.valueOf(entry.get(key)));
            }
        }
        return texts;
    }

    /**
     * ★ 面向人的三个字段**都**必须完成模板替换（I-37）。
     *
     * 运行态实测：P1 只给 `conclusion` 做了替换，`impact` / `recommendedAction` 原样透传模板 ⇒
     * 接口与页面上真的出现「用户在 {scope} 切片下等待时间变长」这种字面占位符。
     * 这条用例同时覆盖候选池与历史参考两个分区，防止只修一处。
     */
    @Test
    void everyUserFacingTextFieldMustBeFullySubstitutedInBothPartitions() {
        answerEveryRequestWithFreshBreachingValues(
                Map.of("agent_id", "bankAssistant", "model", "qwen3-14b"));

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);

        assertThat(snapshot.topInsights()).isNotEmpty();
        List<Map<String, Object>> entries = new ArrayList<>(snapshot.topInsights());
        entries.addAll(snapshot.historicalReferences());
        assertThat(entries).isNotEmpty();

        for (Map<String, Object> entry : entries) {
            for (String text : proseFieldsOf(entry)) {
                assertThat(text)
                        .as("%s 的文案未替换：%s", entry.get("metricId"), text)
                        .doesNotContain("{")
                        .doesNotContain("}");
            }
        }
    }

    /* ==================== P3：下钻链接与复核条件 ==================== */

    /**
     * ★★ 下钻链接必须指向**真实存在的路由**，且复核条件必须由后端唯一生成（P3）。
     *
     * 本条钉住一个已发生的真缺陷：`links` 此前硬编码 `/metrics?metricId=…`，
     * 而前端路由表里**没有 `/metrics`**（只有 `/catalog` 与 `/metric-dictionary`）
     * ⇒ 该链接在任何页面上点开都是死链。它之所以长期没被发现，是因为前端从未渲染
     * `links` 字段 —— 「后端给了但没人用」的字段不会自证正确（与 I-37 同族）。
     *
     * 因此断言分两层：
     *   ① 结构：每条链接都是 `{kind,label,href}`，前端靠 `kind` 分派，路由变更只改一处；
     *   ② **负向**：不得再出现 `/metrics?` 这种不存在的路由前缀。
     */
    @Test
    void deepLinksMustPointAtRoutesThatActuallyExistAndCarryAReviewCondition() {
        answerEveryRequestWithFreshBreachingValues(Map.of("result", "completed"));

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);
        assertThat(snapshot.topInsights()).isNotEmpty();
        List<Map<String, Object>> entries = new ArrayList<>(snapshot.topInsights());
        entries.addAll(snapshot.historicalReferences());

        for (Map<String, Object> entry : entries) {
            String metricId = String.valueOf(entry.get("metricId"));
            Object links = entry.get("links");
            assertThat(links).as("%s 必须带结构化下钻链接", metricId).isInstanceOf(List.class);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> linkList = (List<Map<String, Object>>) links;
            assertThat(linkList).as("%s 至少要有指标实时监控入口", metricId).isNotEmpty();
            for (Map<String, Object> link : linkList) {
                assertThat(link.get("kind")).isNotNull();
                assertThat(String.valueOf(link.get("label"))).isNotBlank();
                String href = String.valueOf(link.get("href"));
                assertThat(href).as("死链回归：%s", href).doesNotStartWith("/metrics?");
                assertThat(href).contains("metricId=" + metricId);
            }
            assertThat(linkList.stream().map(link -> String.valueOf(link.get("kind"))))
                    .as("%s 的链接要覆盖「查指标」与「查字典」两条路", metricId)
                    .contains("metric-catalog");

            // 复核条件：必须写明「先恢复产出 + 连续 N 窗不越阈」，而不是一句「请复核」
            String reviewCondition = String.valueOf(entry.get("reviewCondition"));
            assertThat(reviewCondition).contains("复核条件：");
            assertThat(reviewCondition).contains(metricId);
            assertThat(reviewCondition).contains("连续 " + InsightRule.DEFAULT_REVIEW_WINDOWS + " 个同窗周期");
            assertThat(reviewCondition).contains("保持开启");
        }
    }

    /**
     * ★ 数值必须按展示口径渲染（I-38）。
     *
     * 两条运行态实测原文：
     *   - `RUN-003 … 达 21188.505326699997毫秒` —— 浮点噪声直接进了句子；
     *   - 比值型（unit=1、displayUnit=%）若原样打印 `0.012`，与同句阈值「风险=2%」不同量纲。
     * 审计所需的原始精度**不丢**：它仍在 `evidence.value` 里。
     */
    @Test
    void proseRendersRoundedValuesAndPercentRatiosWithoutLosingAuditPrecision() {
        answerEveryRequestWithFreshBreachingValues(Map.of("agent_id", "bankAssistant"));

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);

        // 时延：两位小数封顶、去掉多余的 0，且单位前有一个空格
        InsightMetricCoverage run001 = rowOf(snapshot, "RUN-001");
        assertThat(run001.value()).isEqualTo(23_999.999999999985);
        String latency = String.valueOf(insightOf(snapshot, "RUN-001").get("conclusion"));
        assertThat(latency).contains("24000 毫秒");
        assertThat(latency).doesNotContain("23999.999999999985");
        assertThat(latency).doesNotContain("23999.99");

        // 比值：0.012（unit=1 / displayUnit=%）在文案里应写成 1.2%，且与阈值同量纲
        Map<String, Object> rel005 = insightOf(snapshot, "REL-005");
        String rate = String.valueOf(rel005.get("conclusion"));
        assertThat(rate).contains("1.2%");
        assertThat(rate).doesNotContain("0.012");
        assertThat(rate).contains("预警=1%");
        assertThat(rate).contains("风险=2%");
        // 未丢审计精度
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> evidence = (List<Map<String, Object>>) rel005.get("evidence");
        assertThat(evidence).isNotEmpty();
        assertThat(evidence.get(0).get("value")).isEqualTo(0.012);
    }

    /**
     * ★ 阈值必须给两个视图：**短语**进句子、**完整出处**留在字段里（I-38 同批）。
     *
     * 运行态实测原文曾是「…高于目录阈值 目录阈值 LTE 预警=3000 风险=5000；已按 unit=ms 归一到与受治理值
     * 同量纲（解析值 预警=3000.0 风险=5000.0）」。半句重复，句尾还挂着面向开发者的括号。
     */
    @Test
    void thresholdPhraseIsShortInProseWhileThresholdNoteKeepsTheFullProvenance() {
        answerEveryRequestWithFreshBreachingValues(Map.of());

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);

        InsightMetricCoverage run001 = rowOf(snapshot, "RUN-001");
        assertThat(run001.thresholdPhrase()).isEqualTo("预警=3000 风险=5000");
        // 完整出处仍在：量纲归一过程不得因为「文案变短」而消失
        assertThat(run001.thresholdNote())
                .contains("目录阈值")
                .contains("已按 unit=ms 归一到与受治理值同量纲");

        String prose = String.valueOf(insightOf(snapshot, "RUN-001").get("conclusion"));
        assertThat(prose).contains("高于目录阈值（预警=3000 风险=5000）");
        assertThat(prose).doesNotContain("目录阈值 目录阈值");
        assertThat(prose).doesNotContain("解析值");
        assertThat(prose).doesNotContain("LTE");
        // ★ 完整出处只在 `coverage` 行上（候选池条目不带 thresholdNote），审计从覆盖清单取
        assertThat(run001.toMap()).containsEntry("thresholdNote", run001.thresholdNote());
    }

    /**
     * ★ 切片短语必须是可读文案，不能是 Java 的 `Map.toString()`，空切片必须写「总体」（I-37 同批）。
     *
     * ★ 本用例需要**两种切片**：带 `agent_id` 的（证明可读）与空切片的（证明写「总体」）。
     *   首版假设 REL-005 会是空切片，但夹具给所有指标都打了同一组 tag ⇒ 自伤（与 I-31 同族）。
     */
    @Test
    void scopeInProseIsHumanReadableAndNeverAJavaMapToString() {
        answerEveryRequestWithFreshBreachingValues(Map.of("agent_id", "bankAssistant", "model", "qwen3-14b"));
        InsightSnapshot tagged = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);

        String impact = String.valueOf(insightOf(tagged, "RUN-001").get("impact"));
        assertThat(impact).contains("agent_id=bankAssistant");
        // 不得是 Java Map 表示（`{agent_id=…}`），也不得残留占位符
        assertThat(impact).doesNotContain("{agent_id=");
        assertThat(impact).doesNotContain("{");
        assertThat(impact).doesNotContain("}");

        // 空切片：文案须写「总体」，而不是空串、`{}` 或 Java Map
        answerEveryRequestWithFreshBreachingValues(Map.of());
        InsightSnapshot untagged = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);

        assertThat(rowOf(untagged, "REL-005").scope()).isEmpty();
        String untaggedAction = String.valueOf(insightOf(untagged, "REL-005").get("recommendedAction"));
        assertThat(untaggedAction).contains("按 总体 切片核对");
        assertThat(untaggedAction).doesNotContain("{");
    }

    /* ─────────────── I-42：逐行「数据点时刻」不得被源级时刻冒充 ─────────────── */

    /**
     * ★ I-42 回归：`sourceUpdatedAt`/`ageSeconds` 是**源级**基准（同一次查询里所有行共享），
     * 「本行的数究竟取自几点」必须看逐行 `latestPointAt`/`pointAgeSeconds`。
     *
     * 运行态反例（2026-09-17 token 切片实测）：4 行的 `ageSeconds` 完全相同（70,697s），
     * 而 `RUN-024` 的末点（16:10）比 `RUN-011` 的末点（18:45）早 **2h35m**。
     * 直接拿 `ageSeconds` 描述本行时刻 ⇒ 把 22.2 小时的陈旧**低报成 19.6 小时**，
     * 于是「总量 0（18:45）」与「单轮平均 3556（16:10）」被并列成同一时刻的读数，
     * 读者只能读出「没有消耗却每轮 3556」这种自相矛盾的结论。
     */
    @Test
    void perRowPointTimeMustNotBeFakedByTheSharedSourceLevelTimestamp() {
        Instant sharedSourceStamp = NOW.minusSeconds(3_600); // 全行共享：1 小时前
        Instant newerRowPointAt = NOW.minusSeconds(600);     // RUN-011 末点：10 分钟前
        Instant olderRowPointAt = NOW.minusSeconds(9_000);   // 其余行末点：2.5 小时前

        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> {
                Instant at = "RUN-011".equals(id) ? newerRowPointAt : olderRowPointAt;
                results.put(id, result(query, MetricDataStatus.STALE, sharedSourceStamp, "redis-cache",
                        List.of(point(at, 1_200.0, 40.0, Map.of()))));
            });
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);
        InsightMetricCoverage newer = rowOf(snapshot, "RUN-011");
        InsightMetricCoverage older = rowOf(snapshot, "RUN-024");

        // ① 逐行点时刻如实带出，且与源级基准分离
        assertThat(newer.latestPointAt()).isEqualTo(newerRowPointAt);
        assertThat(newer.pointAgeSeconds()).isEqualTo(600L);
        assertThat(newer.sourceUpdatedAt()).isEqualTo(sharedSourceStamp);
        assertThat(newer.ageSeconds()).isEqualTo(3_600L);

        assertThat(older.latestPointAt()).isEqualTo(olderRowPointAt);
        assertThat(older.pointAgeSeconds()).isEqualTo(9_000L);

        // ② ★ 本用例的核心：两行 ageSeconds 相同，pointAgeSeconds 必须不同
        assertThat(older.ageSeconds()).isEqualTo(newer.ageSeconds());
        assertThat(older.pointAgeSeconds()).isNotEqualTo(newer.pointAgeSeconds());

        // ③ 契约字段名必须真的出门（前端与 E2E 都按这两个键对账）
        Map<String, Object> mapped = older.toMap();
        assertThat(mapped.get("latestPointAt")).isEqualTo(olderRowPointAt.toString());
        assertThat(mapped.get("pointAgeSeconds")).isEqualTo(9_000L);
    }

    /**
     * ★ I-42 边界：只有空闲心跳（`count=0` 且 `value=null`）时**不得**借源级时刻当点时刻。
     *
     * 心跳不是观测点。若此时回退到 `sourceUpdatedAt`，页面就会对一行「没有数」的指标
     * 显示出「刚刚还有数」的假新鲜度 —— 与 I-16/I-20 同族（把「没拿到」渲染成「已获得」）。
     */
    @Test
    void heartbeatsAloneMustNotBorrowTheSourceTimestampAsTheirPointTime() {
        Instant sourceStamp = NOW.minusSeconds(120);
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.STALE, sourceStamp, "redis-cache",
                    List.of(new MetricPoint(sourceStamp, null, 0.0, 0.0, null, null, null, Map.of())))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);
        InsightMetricCoverage row = rowOf(snapshot, "RUN-011");

        assertThat(row.value()).isNull();
        assertThat(row.latestPointAt()).isNull();
        assertThat(row.pointAgeSeconds()).isNull();
        // 源级基准照旧带出（审计用），但**没有**被拿来充当逐行点时刻
        assertThat(row.sourceUpdatedAt()).isEqualTo(sourceStamp);
        assertThat(row.ageSeconds()).isEqualTo(120L);
    }

    /**
     * ★ I-42 第三处受害者：历史参考的结论文案自称「基于最新点 …」，
     *   就必须引**逐行点时刻**；引源级时刻等于把 2.5 小时的陈旧说成 45 分钟。
     */
    @Test
    void historicalReferenceNarrativeMustCiteTheRowsOwnLatestPointNotTheSourceTimestamp() {
        Instant sourceStamp = NOW.minusSeconds(45_000);
        Instant pointStamp = NOW.minusSeconds(100_000);
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.STALE, sourceStamp, "sql-fallback",
                    List.of(point(pointStamp, 999_999.0, 40.0, Map.of())))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);
        Map<String, Object> reference = snapshot.historicalReferences().stream()
                .filter(row -> "RUN-001".equals(row.get("metricId")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("参考分区缺少 RUN-001"));

        String conclusion = String.valueOf(reference.get("conclusion"));
        assertThat(conclusion).contains(pointStamp.toString());
        assertThat(conclusion).doesNotContain(sourceStamp.toString());
        assertThat(reference.get("observedAt")).isEqualTo(pointStamp.toString());
        assertThat(((Number) reference.get("ageSeconds")).longValue()).isEqualTo(100_000L);
        // 源级基准不丢，只是改由独立字段承载（审计仍可对账两套口径）
        assertThat(((Number) reference.get("sourceAgeSeconds")).longValue()).isEqualTo(45_000L);
    }

    // ──────────────────────────────── P1 补测：SNP-02 / SNP-03 / SNP-09 / SNP-10 / SNP-12

    /**
     * AIINS-SNP-02：**同窗共享一份快照**，七个 Tab 不得各扫一遍目录。
     *
     * ★ 这条用例保护的到底是什么（不是性能）：
     *   页面顶栏摘要条发 1 次 `overview`，七个 Tab 各发 1 次切片 —— 共 8 次。
     *   若每次都整目录重扫，就会得到**八份各自成文的快照**。任一次跨越 5 分钟窗口边界，
     *   页头与 Tab 的 `snapshotId` 就不同，而两处的数字都「看起来对」，
     *   没人能从界面上发现这一屏混了两个窗口。
     *
     * ★ 为什么用**固定时钟**：本用例要断言「8 次请求只扫一次」。若用真实时钟，
     *   恰好在 5 分钟边界上跑就会自然产生两次扫描 —— 那会把一个 0.03% 概率的
     *   环境抖动写成间歇性红（I-58 同族：让用例的判据依赖真实墙钟）。
     */
    @Test
    void overviewAndSevenTabSlicesShareASingleCatalogScan() {
        AtomicInteger batchCalls = new AtomicInteger();
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            batchCalls.incrementAndGet();
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.FRESH, query.to(), "prometheus",
                    List.of(point(query.to(), 1_200.0, 40.0, Map.of("result", "completed"))))));
            return results;
        });
        InsightSnapshotService fixedClock = new InsightSnapshotService(
                catalog, metrics, new InsightRuleRegistry(), Clock.fixed(NOW, ZoneOffset.UTC));

        InsightSnapshot overview = fixedClock.build(InsightWindow.RANGE_6H, SCOPE);
        int batchesForOneSnapshot = batchCalls.get();
        assertThat(batchesForOneSnapshot).as("一次快照至少要发一批查询").isPositive();

        List<Map<String, Object>> slices = new ArrayList<>();
        for (String tabKey : InsightTabKey.orderedKeys()) {
            slices.add(fixedClock.tab(InsightWindow.RANGE_6H, tabKey, SCOPE));
        }

        assertThat(slices).hasSize(InsightTabKey.orderedKeys().size());
        assertThat(batchCalls.get())
                .as("七个 Tab 切片只允许复用同一份快照，不得再发任何源查询")
                .isEqualTo(batchesForOneSnapshot);
        assertThat(slices).allSatisfy(slice ->
                assertThat(slice.get("snapshotId")).as("每个切片都必须与页头同一快照")
                        .isEqualTo(overview.snapshotId()));
        assertThat((long) fixedClock.cacheStats(SCOPE).get("scanCount")).isEqualTo(1L);
        assertThat((long) fixedClock.cacheStats(SCOPE).get("hitCount"))
                .isEqualTo((long) InsightTabKey.orderedKeys().size());
    }

    /**
     * AIINS-SNP-02 后半：带着 `snapshotId` 来取切片时**必须回那一份**，
     * 而不是「顺手给一份最新的」。
     *
     * ★ 这条直接决定「跨窗口边界时用户看到什么」：宁可给一份略微过时但完全自洽的切片，
     *   也不要让页头（窗口 A）与表格（窗口 B）两套数同时落在屏幕上。
     */
    @Test
    void askingForASpecificSnapshotIdReturnsThatSnapshotInsteadOfTheLatest() {
        answerEveryRequestWithFreshSingleSlice();
        InsightSnapshotService fixedClock = new InsightSnapshotService(
                catalog, metrics, new InsightRuleRegistry(), Clock.fixed(NOW, ZoneOffset.UTC));

        Map<String, Object> answered = fixedClock.tab(
                InsightWindow.RANGE_6H, InsightTabKey.TOKEN_COST.key(),
                "snap-does-not-exist", SCOPE);
        // 未知 ID ⇒ 如实回最新的一份，并**明确告知没匹配上**，绝不假装命中
        assertThat(answered.get("snapshotIdMatched")).isEqualTo(false);
        assertThat(answered.get("requestedSnapshotId")).isEqualTo("snap-does-not-exist");
        assertThat(String.valueOf(answered.get("snapshotIdNote")))
                .contains("已失效").contains("不混合");

        String live = String.valueOf(answered.get("snapshotId"));
        Map<String, Object> matched = fixedClock.tab(
                InsightWindow.RANGE_6H, InsightTabKey.TOKEN_COST.key(), live, SCOPE);
        assertThat(matched.get("snapshotIdMatched")).isEqualTo(true);
        assertThat(matched.get("snapshotId")).isEqualTo(live);
        assertThat(String.valueOf(matched.get("snapshotIdNote"))).contains("同一快照");
    }

    /**
     * AIINS-SNP-03：扫描中目录换版 ⇒ 旧快照**结构性**失效，不混合新旧定义与数量。
     *
     * ★ 「结构性」是关键：这里**没有**任何 `invalidate()` 调用。失效完全由缓存键里的
     *   `catalogVersion` 承担 —— 只要版本变了，键就变了，旧条目自然不再被命中。
     *   若实现改成「忘记在键里放版本」，本用例立刻变红；而若失效靠人工调用，
     *   一旦有人新增一条发布路径忘了调，就会静默混版。
     */
    @Test
    void aCatalogVersionChangeInvalidatesTheCachedSnapshotWithoutMixingDefinitions() {
        AtomicReference<String> version = new AtomicReference<>("catalog-v-old");
        BackendMetricCatalog spied = spy(new BackendMetricCatalog());
        when(spied.catalogVersion()).thenAnswer(invocation -> version.get());
        answerEveryRequestWithFreshSingleSlice();

        InsightSnapshotService fixedClock = new InsightSnapshotService(
                spied, metrics, new InsightRuleRegistry(), Clock.fixed(NOW, ZoneOffset.UTC));

        InsightSnapshot before = fixedClock.build(InsightWindow.RANGE_6H, SCOPE);
        assertThat(before.catalogVersion()).isEqualTo("catalog-v-old");
        assertThat((long) fixedClock.cacheStats(SCOPE).get("scanCount")).isEqualTo(1L);

        version.set("catalog-v-new");
        InsightSnapshot after = fixedClock.build(InsightWindow.RANGE_6H, SCOPE);

        assertThat(after.snapshotId()).as("换版必须得到新的 snapshotId").isNotEqualTo(before.snapshotId());
        assertThat(after.catalogVersion()).isEqualTo("catalog-v-new");
        // ★ 不得混版：每一行都来自同一次扫描，覆盖数与分母都取自同一份目录
        assertThat(after.coverage()).hasSize(before.coverage().size());
        assertThat(after.dataReadiness().get("catalogVersion")).isEqualTo("catalog-v-new");
        assertThat(after.dataReadiness().get("coverageDenominator")).isEqualTo(after.coverage().size());
        assertThat((long) fixedClock.cacheStats(SCOPE).get("scanCount")).as("换版必须真的重扫").isEqualTo(2L);
    }

    /**
     * AIINS-SNP-09：`FRESH` 但**目录没有判定规则** ⇒ 状态必须是
     * 「已扫描、未定义自动判定」，不得产出任何健康结论。
     *
     * ★ 为什么这条必须存在：`SCANNED_UNDEFINED` 是「有值 ≠ 能判」的**唯一**出口。
     *   漏了它，一个没有阈值的指标就会带着一个漂亮的数值落在页面上，
     *   读者默认它是健康的 —— 而产品其实从未对它做出过任何判断。
     */
    @Test
    void aFreshMetricWithoutARuleIsScannedUndefinedAndNeverClaimsHealth() {
        // 前提断言：目录里确实存在「可查询、有值，但没有规则」的项。
        // 没有这一句，下面的断言集合若为空就会**真空通过**（I-46 同族）。
        Set<String> ruleIds = new InsightRuleRegistry().rules().stream()
                .map(InsightRule::metricId)
                .collect(Collectors.toSet());
        Optional<String> unruled = catalog.listCatalog().stream()
                .filter(entry -> entry.status() == BackendMetricCatalog.ImplementationStatus.AVAILABLE)
                .map(BackendMetricCatalog.MetricCatalogEntry::canonicalMetricId)
                .filter(id -> !ruleIds.contains(id))
                .findFirst();
        assertThat(unruled).as("目录中应存在「可查询但无规则」的指标，否则本用例恒真").isPresent();

        // 给所有指标一个远超任何阈值的值：若实现漏了 SCANNED_UNDEFINED，
        // 这一行就会带着 RISK 混进「业务异常 Top5」
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.FRESH, query.to(), "prometheus",
                    List.of(point(query.to(), 999_999.0, 40.0, Map.of("result", "completed"))))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);
        InsightMetricCoverage row = rowOf(snapshot, unruled.get());

        assertThat(row.queryStatus()).isEqualTo(MetricDataStatus.FRESH.name());
        assertThat(row.value()).as("值必须照实保留，不因无规则而抹掉").isEqualTo(999_999.0);
        assertThat(row.ruleStatus()).isEqualTo(InsightRuleStatus.SCANNED_UNDEFINED.name());
        assertThat(row.ruleId()).as("无规则就必须没有 ruleId，否则是伪造出处").isNull();
        assertThat(row.reason()).isNotBlank();

        // ① 有值、且数值巨大，但仍**不得**进入当前异常候选
        assertThat(snapshot.topInsights())
                .filteredOn(insight -> unruled.get().equals(insight.get("metricId")))
                .isEmpty();
        // ② 也不得伪装成「曾越阈的历史参考」
        assertThat(snapshot.historicalReferences())
                .filteredOn(reference -> unruled.get().equals(reference.get("metricId")))
                .isEmpty();
        // ③ 必须登记进数据待办，且落在「已扫描、未定义自动判定」这一桶
        Map<String, Object> bucket = backlogBucket(snapshot, "scannedUndefined");
        assertThat(((Number) bucket.get("count")).longValue()).isPositive();
        assertThat(String.valueOf(bucket.get("nextStep"))).contains("指标字典");
        assertThat((long) snapshot.dataReadiness().get("ruleUndefined")).isPositive();
    }

    /**
     * AIINS-SNP-21（I-71）：**观察项规则不得计入「可自动判定」**。
     *
     * ★ 缺陷形态（修复前）：观察项规则（目录 `thresholdOperator=NONE`，规则表自述
     *   「不可能产出候选」）在 FRESH 且样本达标时落进 `DEFINED`，于是
     *   `dataReadiness.ruleDefined` 把「永远给不出结论的项」数成当前可判定 ——
     *   页面「本窗可自动判定 N 项」虚高，运维据此以为判定面已就绪。
     *   与 I-52 同族：**不许产出结论的项不得进入判定分母**；这次错在**后端计数**，
     *   而不是前端数法。
     */
    @Test
    void anObservationOnlyRuleWithEnoughSampleNeverCountsAsAutoJudged() {
        InsightRuleRegistry registry = new InsightRuleRegistry();
        Optional<InsightRule> observed = registry.rules().stream()
                .filter(InsightRule::observationOnly)
                .filter(rule -> catalog.listCatalog().stream()
                        .anyMatch(entry -> entry.canonicalMetricId().equals(rule.metricId())
                                && entry.status() == BackendMetricCatalog.ImplementationStatus.AVAILABLE))
                .findFirst();
        assertThat(observed)
                .as("规则表里必须有目录 AVAILABLE 的观察项，否则本用例恒真")
                .isPresent();

        // 远超任何阈值的值 + 达标样本：修复前这一行会带着 DEFINED 混进判定分母
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.FRESH, query.to(), "prometheus",
                    List.of(point(query.to(), 999_999.0, 40.0, Map.of("result", "completed"))))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);
        InsightMetricCoverage row = rowOf(snapshot, observed.get().metricId());

        assertThat(row.ruleId()).as("观察项仍有规则出处（样本门禁/文案），不是无规则").isNotNull();
        assertThat(row.ruleStatus())
                .as("观察项即使 FRESH 且样本达标，也只能是「已扫描、未定义自动判定」")
                .isEqualTo(InsightRuleStatus.SCANNED_UNDEFINED.name());
        assertThat(row.thresholdStatus()).isEqualTo("UNKNOWN");
        assertThat(row.value()).as("值照实保留，不因归类而抹掉").isEqualTo(999_999.0);
        assertThat(snapshot.topInsights())
                .filteredOn(insight -> row.metricId().equals(insight.get("metricId")))
                .isEmpty();

        // 分母自洽：ruleDefined 必须逐行等于 DEFINED 行数 —— 观察项若混回 DEFINED 这里照样绿，
        // 所以上面的逐行断言与本条互为表里，缺一不可。
        long definedRows = snapshot.coverage().stream()
                .filter(coverageRow -> InsightRuleStatus.DEFINED.name().equals(coverageRow.ruleStatus()))
                .count();
        assertThat((long) snapshot.dataReadiness().get("ruleDefined")).isEqualTo(definedRows);
    }

    /**
     * AIINS-SNP-22（I-72，主人裁决方案①）：**同级候选按样本降序**，样本多者在前。
     *
     * 旧实现只按 severity → metricId 排序：同为 RISK 的两条结论，先后完全由 ID 字典序决定，
     * 与「优先行动建议」的可信度语义相悖。本用例刻意让**字典序靠前的 ID 拿小样本**，
     * 使旧排序必然产出反序 ⇒ 对旧实现是 RED，不是恒真。
     * 指标对**动态选取**（阈值规则 × 目录 AVAILABLE），写死 ID 会在目录换版后失效或恒真。
     * ★ 只选 **LTE 型**（越大越糟）：首版选了 AGT-002/BUS-012（GTE 型），
     *   999_999 对它们是「远超达标线 = OK」⇒ 候选池为空、用例红得毫无道理。
     */
    @Test
    void sameSeverityCandidatesPutTheBetterSampledOneFirst() {
        List<String> judged = new InsightRuleRegistry().rules().stream()
                .filter(rule -> !rule.observationOnly())
                .filter(rule -> catalog.listCatalog().stream()
                        .filter(entry -> entry.status() == BackendMetricCatalog.ImplementationStatus.AVAILABLE)
                        .filter(entry -> entry.thresholdOperator() == BackendMetricCatalog.ThresholdOperator.LTE)
                        .anyMatch(entry -> entry.canonicalMetricId().equals(rule.metricId())))
                .map(InsightRule::metricId)
                .distinct()
                .sorted()
                .toList();
        assertThat(judged).as("至少需要两个可判定指标，否则本用例恒真").hasSizeGreaterThanOrEqualTo(2);
        String lowSampleId = judged.get(0);
        String highSampleId = judged.get(1);

        // 两个都给远超阈值的值 ⇒ 同判 RISK；只差样本数（均 ≥ 门禁，避免落进 SAMPLE_BELOW_MINIMUM）
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> {
                double count = id.equals(highSampleId) ? 90.0 : id.equals(lowSampleId) ? 30.0 : 0.0;
                results.put(id, result(
                        query, count == 0.0 ? MetricDataStatus.NO_DATA : MetricDataStatus.FRESH,
                        query.to(), "prometheus",
                        count == 0.0 ? List.of()
                                : List.of(point(query.to(), 999_999.0, count, Map.of("result", "completed")))));
            });
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);
        List<String> order = snapshot.topInsights().stream()
                .map(insight -> String.valueOf(insight.get("metricId")))
                .toList();

        assertThat(order).as("两条候选都必须在册").contains(highSampleId, lowSampleId);
        assertThat(order.indexOf(highSampleId))
                .as("同严重度下样本 90 的 %s 必须排在样本 30 的 %s 之前（旧排序按 ID 字典序会把本用例判红）",
                        highSampleId, lowSampleId)
                .isLessThan(order.indexOf(lowSampleId));
        assertThat(insightOf(snapshot, highSampleId).get("severity"))
                .isEqualTo(insightOf(snapshot, lowSampleId).get("severity"));
    }

    /**
     * AIINS-SNP-10：**拒绝跨群计算** —— 一条结论只能引它自己那个切片的数，
     * 不得把多个切片的样本相加、也不得把某一维度的峰值冒充总量。
     *
     * ★ 为什么这是一条「结构性」用例而不是文案用例：跨群只在**没有**显式 cohort 合同时
     *   才会出错（P2-5 漏斗就是这么塌的）。这里钉两个不变式：
     *     1. 最差切片取胜时，`scope` 必须是**那一个**切片的标签，不是并集、也不是空；
     *     2. 证据里的 `sampleSize` 必须是那一个切片的样本数，不是全部切片之和。
     *   只要这两条成立，「拿 A 群的值配 B 群的样本」这类错误就无处藏身。
     */
    @Test
    void aConclusionNeverBlendsTwoSlicesOrTwoMetrics() {
        Map<String, String> riskSlice = Map.of("agent_id", "bankAssistant", "model", "qwen3-14b");
        Map<String, String> warnSlice = Map.of("agent_id", "bankAssistant", "model", "qwen3-72b");
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> {
                // RUN-001 阈值 LTE 3000/5000 毫秒：6000 判 RISK、3200 判 WARN
                boolean latency = "RUN-001".equals(id);
                List<MetricPoint> points = latency
                        ? List.of(point(query.to(), 6_000.0, 40.0, riskSlice),
                                  point(query.to(), 3_200.0, 25.0, warnSlice))
                        : List.of(point(query.to(), 1_200.0, 40.0, Map.of("result", "completed")));
                results.put(id, result(query, MetricDataStatus.FRESH, query.to(), "prometheus", points));
            });
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);

        InsightMetricCoverage row = rowOf(snapshot, "RUN-001");
        assertThat(row.sliceCount()).as("前提：这一行确实有多个切片").isEqualTo(2);
        assertThat(row.value()).as("取最差切片的值").isEqualTo(6_000.0);
        assertThat(row.scope()).as("scope 必须是那一个切片的标签，不是并集也不是空")
                .isEqualTo(riskSlice);
        assertThat(row.sampleSize()).as("样本数取自 RISK 那个切片，不得两切片相加").isEqualTo(40L);

        Map<String, Object> insight = snapshot.topInsights().stream()
                .filter(item -> "RUN-001".equals(item.get("metricId")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("RUN-001 应产出当前异常候选"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> evidence = (List<Map<String, Object>>) insight.get("evidence");
        assertThat(evidence).as("一条结论只允许引一份证据，不得跨指标拼装").hasSize(1);
        assertThat(evidence.get(0).get("metricId")).as("证据必须属于同一指标").isEqualTo("RUN-001");
        assertThat(evidence.get(0).get("sampleSize")).isEqualTo(40L);
        assertThat(evidence.get(0).get("sliceCount")).isEqualTo(2);
        assertThat(insight.get("window")).as("结论与证据必须同窗").isEqualTo(evidence.get(0).get("statisticWindow"));
        assertThat(String.valueOf(insight.get("limitations")))
                .as("多切片必须显式说明「不是总量」，否则读者会把最差切片当成整体")
                .contains("不是总量");
    }

    /**
     * AIINS-SNP-12：每条**当前结论**的输出字段齐备性（不是文案，是契约）。
     *
     * ★ 判据来自设计 §4.2：必须有指标 ID、样本/分母、源状态与时间、阈值/规则版本、
     *   结论/影响/动作/限制；确定性规则 `confidence` **必须为 null**。
     *   最后一条是反误读设计：一个「0.87 的信心度」会让人以为这是模型推断，
     *   而它其实是目录阈值比对的结果 —— 那种数字一出现就再也说不清了。
     */
    @Test
    void everyCurrentConclusionCarriesItsFullEvidenceContractAndANullConfidence() {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.FRESH, query.to(), "prometheus",
                    List.of(point(query.to(), 6_000.0, 40.0, Map.of("agent_id", "bankAssistant"))))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_6H, NOW, SCOPE);
        assertThat(snapshot.topInsights()).as("前提：本组断言必须真的有条目可查").isNotEmpty();

        for (Map<String, Object> insight : snapshot.topInsights()) {
            assertThat(insight).containsKeys("insightId", "metricId", "tabKey", "severity", "conclusion",
                    "impact", "recommendedAction", "reviewCondition", "ownerDomain", "generatorVersion",
                    "window", "scope", "confidence", "evidence", "limitations", "links");
            assertThat(String.valueOf(insight.get("metricId"))).isNotBlank();
            assertThat(String.valueOf(insight.get("conclusion"))).isNotBlank();
            assertThat(String.valueOf(insight.get("impact"))).isNotBlank();
            assertThat(String.valueOf(insight.get("recommendedAction"))).isNotBlank();
            assertThat(String.valueOf(insight.get("reviewCondition")))
                    .as("P3：每条命中都要能说清「凭什么算好了」").contains("复核条件");
            assertThat(String.valueOf(insight.get("ownerDomain"))).isNotBlank();
            assertThat(String.valueOf(insight.get("generatorVersion")))
                    .isEqualTo(InsightSnapshotService.GENERATOR_VERSION);
            // ★ 阈值必须可追到出处（不是只有一句「超过阈值」）
            assertThat(String.valueOf(insight.get("conclusion"))).contains("阈值");
            assertThat(insight.get("confidence")).as("确定性规则不得伪造信心度").isNull();

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> evidence = (List<Map<String, Object>>) insight.get("evidence");
            assertThat(evidence).isNotEmpty();
            for (Map<String, Object> item : evidence) {
                assertThat(item).containsKeys("metricId", "statistic", "statisticWindow", "value", "unit",
                        "sampleSize", "sliceCount", "status", "source", "sourceUpdatedAt",
                        "latestPointAt", "catalogVersion", "ruleVersion");
                assertThat(String.valueOf(item.get("statisticWindow"))).isNotBlank();
                assertThat(String.valueOf(item.get("status"))).isNotBlank();
                assertThat(((Number) item.get("sampleSize")).longValue()).isNotNegative();
                assertThat(String.valueOf(item.get("catalogVersion")))
                        .isEqualTo(snapshot.catalogVersion());
                assertThat(String.valueOf(item.get("ruleVersion"))).isEqualTo(snapshot.ruleVersion());
            }
        }
    }

    /**
     * SNP-12 的另一半：**仅历史参考**分区的契约。
     *
     * ★ 与当前结论的差别必须体现在字段本身，而不是靠调用方记得：
     *   它没有 `severity`（按 severity 取必得空），有 `referenceSeverity` 且封顶 MEDIUM，
     *   并带 `referenceOnly=true`。三者缺任何一条，页面都可能把它渲染成当前告警。
     */
    @Test
    void everyHistoricalReferenceCarriesReferenceOnlyMarkersAndItsOwnEvidence() {
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, result(
                    query, MetricDataStatus.STALE, NOW.minusSeconds(45_000), "sql-fallback",
                    List.of(point(NOW.minusSeconds(45_000), 999_999.0, 40.0,
                            Map.of("agent_id", "bankAssistant"))))));
            return results;
        });

        InsightSnapshot snapshot = service.build(InsightWindow.RANGE_24H, NOW, SCOPE);
        assertThat(snapshot.historicalReferences()).as("前提：本组断言必须真的有条目可查").isNotEmpty();

        for (Map<String, Object> reference : snapshot.historicalReferences()) {
            assertThat(reference).containsKeys("referenceId", "metricId", "displayName", "tabKey",
                    "referenceSeverity", "referenceOnly", "thresholdStatus", "thresholdNote",
                    "observedAt", "ageSeconds", "sourceAgeSeconds", "ageText", "conclusion",
                    "impact", "recommendedAction", "reviewCondition", "ownerDomain",
                    "generatorVersion", "window", "scope", "confidence", "evidence",
                    "limitations", "links");
            assertThat(reference).as("参考分区**不得**带 severity，否则会被读成当前告警")
                    .doesNotContainKey("severity");
            assertThat(reference.get("referenceOnly")).isEqualTo(true);
            assertThat(String.valueOf(reference.get("referenceSeverity")))
                    .as("历史参考的严重度封顶 MEDIUM，永不出现 HIGH").isIn("LOW", "MEDIUM");
            assertThat(String.valueOf(reference.get("conclusion"))).contains("仅历史参考");
            assertThat(String.valueOf(reference.get("observedAt"))).isNotBlank();
            assertThat(reference.get("confidence")).isNull();
            assertThat(String.valueOf(reference.get("limitations"))).contains("不得作为当前告警");
        }
    }

    /** 从数据待办里按桶键取一个桶（桶恒定存在，取不到即为缺陷）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> backlogBucket(InsightSnapshot snapshot, String bucketKey) {
        Map<String, Object> backlog = snapshot.dataBacklog();
        List<Map<String, Object>> buckets = (List<Map<String, Object>>) backlog.get("buckets");
        return buckets.stream()
                .filter(bucket -> bucketKey.equals(bucket.get("bucket")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("数据待办缺少桶：" + bucketKey));
    }
}
