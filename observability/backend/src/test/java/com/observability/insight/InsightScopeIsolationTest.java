package com.observability.insight;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.service.MetricsQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * B1-R03 范围隔离合同（用例 210）：A/B 同窗不同授权**结构性**不共用快照。
 *
 * <p>钉住的不变量（设计 §N.6）：</p>
 * <ul>
 *   <li>同窗不同授权集合 ⇒ 不同缓存键 ⇒ 两份独立快照，各自有可用的 snapshotId；</li>
 *   <li>`snapshotId` 必须随范围变化 —— 否则 A/B 互相覆盖 `bySnapshotId` 索引，
 *       后构建者偷走先构建者的快照，A 取自己的 ID 会误 404（本缺陷首版真实存在，
 *       由本用例逮住后修复：snapshotId 追加范围段）；</li>
 *   <li>猜他域 snapshotId / 撤权后的旧 ID ⇒ 与「不存在」同形 404；</li>
 *   <li>七 Tab 共用同 scope 快照（scanCount==1）；refresh 只失效当前范围；</li>
 *   <li>cache 诊断只暴露本范围 keys，不泄漏他域正在看什么。</li>
 * </ul>
 */
class InsightScopeIsolationTest {

    private static final Instant NOW = Instant.parse("2026-10-03T06:13:00Z");

    /** A：只看 L0。B：只看 L1。两者同窗、同目录版本、同规则版本。 */
    private static final InsightScopeContext SCOPE_A =
            InsightScopeContext.of(List.of("L0-DomainRouter"), "authv-1");
    private static final InsightScopeContext SCOPE_B =
            InsightScopeContext.of(List.of("L1-Manager"), "authv-1");
    /** A 撤权后重建：同集合、新授权版本 —— 旧快照必须结构性失效。 */
    private static final InsightScopeContext SCOPE_A_REVOKED =
            InsightScopeContext.of(List.of("L0-DomainRouter"), "authv-2");

    private BackendMetricCatalog catalog;
    private InsightSnapshotService service;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        MetricsQueryService metrics = mock(MetricsQueryService.class);
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> results.put(id, new MetricQueryResult(
                    query.metricId(), query.canonicalName(), query.window(),
                    List.of(new MetricPoint(query.to(), 1_200.0, 40.0, null,
                            null, 1_200.0, null, Map.of("result", "completed"))),
                    MetricDataStatus.FRESH, query.to(), 30, "prometheus")));
            return results;
        });
        // 固定时钟：窗口与 TTL 都不前进，隔离判据不受时间干扰
        service = new InsightSnapshotService(
                catalog, metrics, new InsightRuleRegistry(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void differentAuthorizedScopesProduceDistinctSnapshotsInTheSameWindow() {
        InsightSnapshot snapshotA = service.build(InsightWindow.RANGE_6H, SCOPE_A);
        InsightSnapshot snapshotB = service.build(InsightWindow.RANGE_6H, SCOPE_B);

        // ★ snapshotId 必须随范围变化：否则 bySnapshotId 索引互相覆盖（首版真实缺陷）
        assertThat(snapshotA.snapshotId())
                .as("A/B 同窗不同授权必须得到不同的 snapshotId")
                .isNotEqualTo(snapshotB.snapshotId());
        assertThat(snapshotA.appliedSystems()).isEqualTo(SCOPE_A.appliedSystems());
        assertThat(snapshotB.appliedSystems()).isEqualTo(SCOPE_B.appliedSystems());
        assertThat(snapshotA.scopeFingerprint()).isEqualTo(SCOPE_A.scopeFingerprint());
        assertThat(snapshotB.scopeFingerprint()).isEqualTo(SCOPE_B.scopeFingerprint());
        // 两份快照都真实存在（各自范围的缓存条目）
        assertThat((List<?>) service.cacheStats(SCOPE_A).get("keys")).hasSize(1);
        assertThat((List<?>) service.cacheStats(SCOPE_B).get("keys")).hasSize(1);
    }

    @Test
    void buildingScopeBmustNotStealScopeAsSnapshotId() {
        InsightSnapshot snapshotA = service.build(InsightWindow.RANGE_6H, SCOPE_A);
        service.build(InsightWindow.RANGE_6H, SCOPE_B);

        // A 取自己的 snapshotId 仍必须命中自己的快照：B 的构建不得覆盖 bySnapshotId 索引
        Map<String, Object> slice = service.tab(
                InsightWindow.RANGE_6H, InsightTabKey.DIAGNOSIS.key(), snapshotA.snapshotId(), SCOPE_A);
        assertThat(slice.get("snapshotId")).isEqualTo(snapshotA.snapshotId());
        assertThat(slice.get("snapshotIdMatched")).isEqualTo(true);
    }

    @Test
    void missingIdRebuildsOnlyInsideTheCurrentScope() {
        var current = service.build(InsightWindow.RANGE_6H, SCOPE_A);
        service.build(InsightWindow.RANGE_6H, SCOPE_B);
        var fallback = service.tab(InsightWindow.RANGE_6H, InsightTabKey.DIAGNOSIS.key(), "expired-id", SCOPE_A);
        assertThat(fallback.get("snapshotIdMatched")).isEqualTo(false);
        assertThat(fallback.get("snapshotId")).isEqualTo(current.snapshotId());
        assertThat(current.appliedSystems()).isEqualTo(SCOPE_A.appliedSystems());
    }

    @Test
    void cachedSnapshotFromAnotherScopeIsRejected() {
        InsightSnapshot snapshotB = service.build(InsightWindow.RANGE_6H, SCOPE_B);

        // A 拿 B 缓存中的 snapshotId，返回对象不可见，不回 B 的任何内容。
        assertThatThrownBy(() -> service.tab(
                InsightWindow.RANGE_6H, InsightTabKey.DIAGNOSIS.key(), snapshotB.snapshotId(), SCOPE_A))
                .isInstanceOf(InsightObjectNotFoundException.class);
    }

    @Test
    void anAuthorizationRevocationInvalidatesOldSnapshotIdsStructurally() {
        InsightSnapshot before = service.build(InsightWindow.RANGE_6H, SCOPE_A);

        // 撤权（授权版本变化）后，缓存中的旧 ID 对新授权版本不可读。
        assertThatThrownBy(() -> service.tab(
                InsightWindow.RANGE_6H, InsightTabKey.DIAGNOSIS.key(), before.snapshotId(), SCOPE_A_REVOKED))
                .as("撤权后旧 snapshotId 不得继续作为可读证据")
                .isInstanceOf(InsightObjectNotFoundException.class);

        // 同窗重算得到新快照：键里的授权版本变了 ⇒ 结构性重扫，不混合新旧授权
        InsightSnapshot after = service.build(InsightWindow.RANGE_6H, SCOPE_A_REVOKED);
        assertThat(after.authorizationVersion()).isEqualTo("authv-2");
        assertThat(after.snapshotId()).isNotEqualTo(before.snapshotId());
    }

    @Test
    void sevenTabsOfOneScopeShareASingleScanWhileOtherScopeKeepsItsOwn() {
        InsightSnapshot overviewA = service.build(InsightWindow.RANGE_6H, SCOPE_A);
        long scansAfterOverview = (long) service.cacheStats(SCOPE_A).get("scanCount");

        for (String tabKey : InsightTabKey.orderedKeys()) {
            Map<String, Object> slice = service.tab(InsightWindow.RANGE_6H, tabKey, SCOPE_A);
            assertThat(slice.get("snapshotId")).isEqualTo(overviewA.snapshotId());
        }
        assertThat((long) service.cacheStats(SCOPE_A).get("scanCount"))
                .as("七个 Tab 切片只允许复用同一份快照")
                .isEqualTo(scansAfterOverview);

        // B 首次构建产生第二份快照（第二键），但不再增加 A 的扫描
        service.build(InsightWindow.RANGE_6H, SCOPE_B);
        assertThat((List<?>) service.cacheStats(SCOPE_B).get("keys")).hasSize(1);
    }

    @Test
    void refreshingOneScopeKeepsTheOtherScopesCachedSnapshotReadable() {
        service.build(InsightWindow.RANGE_6H, SCOPE_A);
        InsightSnapshot snapshotB = service.build(InsightWindow.RANGE_6H, SCOPE_B);
        long scansBefore = (long) service.cacheStats(SCOPE_A).get("scanCount");

        // A refresh：只失效 A 的缓存条目
        service.buildFresh(InsightWindow.RANGE_6H, SCOPE_A);

        // B 的快照仍在缓存：带 B 的 snapshotId 取切片必须命中而不重扫
        Map<String, Object> sliceB = service.tab(
                InsightWindow.RANGE_6H, InsightTabKey.DIAGNOSIS.key(), snapshotB.snapshotId(), SCOPE_B);
        assertThat(sliceB.get("snapshotIdMatched")).isEqualTo(true);
        long scansAfter = (long) service.cacheStats(SCOPE_A).get("scanCount");
        assertThat(scansAfter)
                .as("refresh(A) 只允许重扫 A：B 的缓存条目必须原样保留")
                .isEqualTo(scansBefore + 1);
    }

    @Test
    void actionRefreshEvictsOnlyTheMatchingReadScopeAndNeverReusesItsSnapshot() {
        var action = new InsightScopeContext(SCOPE_A.appliedSystems(), SCOPE_A.scopeKind(),
                SCOPE_A.scopeFingerprint(), SCOPE_A.authorizationVersion(),
                com.observability.security.PermissionCodes.OBS_INSIGHT_ACTION,
                SCOPE_A.accessRevision(), SCOPE_A.rollupRevision(), "action-revision", SCOPE_A.queryRevision());
        String range = InsightWindow.RANGE_6H;
        var oldRead = service.build(range, SCOPE_A);
        var other = service.build(range, SCOPE_B);
        var newAuthorization = service.build(range, SCOPE_A_REVOKED);
        var refreshed = service.buildFresh(range, action);
        var nextRead = service.build(range, SCOPE_A);

        assertThat(nextRead).isNotSameAs(oldRead).isNotSameAs(refreshed);
        assertThat(service.build(range, SCOPE_A)).isSameAs(nextRead);
        assertThat(service.build(range, action)).isSameAs(refreshed);
        assertThat(service.build(range, SCOPE_B)).isSameAs(other);
        assertThat(service.build(range, SCOPE_A_REVOKED)).isSameAs(newAuthorization);
    }

    @Test
    void cacheDiagnosticsNeverLeakAnotherScopesKeys() {
        service.build(InsightWindow.RANGE_6H, SCOPE_A);
        service.build(InsightWindow.RANGE_6H, SCOPE_B);

        Map<String, Object> statsA = service.cacheStats(SCOPE_A);
        assertThat(statsA.get("scopeFiltered")).isEqualTo(true);
        assertThat(statsA.get("keyCount")).isEqualTo(1);
        assertThat((List<?>) statsA.get("keys"))
                .as("A 的诊断视图只含 A 的缓存键")
                .hasSize(1)
                .allSatisfy(key -> assertThat(String.valueOf(key))
                        .contains(SCOPE_A.scopeFingerprint()));
        // B 的键名（含 B 的指纹）不得出现在 A 的诊断里
        Map<String, Object> statsB = service.cacheStats(SCOPE_B);
        assertThat(statsB.get("keyCount")).isEqualTo(1);
        List<?> keysB = (List<?>) statsB.get("keys");
        assertThat(keysB).hasSize(1);
        assertThat(String.valueOf(statsA.get("keys"))).doesNotContain(SCOPE_B.scopeFingerprint());
    }

    @Test
    void cacheDiagnosticsOnlyCountKeysForTheCurrentAuthorizationRevision() {
        service.build(InsightWindow.RANGE_6H, SCOPE_A);
        service.build(InsightWindow.RANGE_1H, SCOPE_A);
        assertThat(service.cacheStats(SCOPE_A).get("keyCount")).isEqualTo(2);

        // The current account still has the same readable set, but its authorization revision changed.
        Map<String, Object> emptyCurrent = service.cacheStats(SCOPE_A_REVOKED);
        assertThat(emptyCurrent.get("scopeFiltered")).isEqualTo(true);
        assertThat(emptyCurrent.get("keyCount")).isEqualTo(0);
        assertThat((List<?>) emptyCurrent.get("keys")).isEmpty();

        InsightSnapshot current = service.build(InsightWindow.RANGE_24H, SCOPE_A_REVOKED);
        String currentKey = service.cacheKey(current.window(), SCOPE_A_REVOKED);
        Map<String, Object> populatedCurrent = service.cacheStats(SCOPE_A_REVOKED);
        assertThat(populatedCurrent.get("keyCount")).isEqualTo(1);
        assertThat(populatedCurrent.get("keys")).isEqualTo(List.of(currentKey));
    }
}
