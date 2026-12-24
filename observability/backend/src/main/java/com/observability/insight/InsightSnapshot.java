package com.observability.insight;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 同一页面访问共享的只读快照（设计 39 §4.1）。
 *
 * 信封字段（`snapshotId/catalogVersion/sourceSha256/ruleVersion/window`）必须随快照一起返回：
 * 目录或规则版本一变，旧快照即失效，不允许新旧定义混在一页里对账。
 *
 * ★ 为什么还需要 `historicalReferences`（P2 新增，落地 I-29 ①）：
 *   `topInsights` 按 §4.2 **刻意**排除了 STALE —— 于是「44 项有值、thresholdStatus 有
 *   `RISK:4/WARN:1`、但 topInsights=0」时，这些越阈事实**没有任何出口**，页面只能一片
 *   空白，运维读不出「到底有没有问题、问题在哪」。故单列本分区承载「曾经越阈、但最新点
 *   已超出新鲜度 SLA」的项，并以 `referenceOnly=true` + `referenceSeverity` 封顶
 *   **明确它不是当前告警**。与 `topInsights` 是互补关系，不是同一清单的两种排序。
 *
 * ★ 为什么还需要 `dataBacklog`（P2 新增，落地 §4.2「进入数据待办而非业务异常 Top5」）：
 *   等待态 / 无点 / 源查询失败 / 未定义判定 / 样本不足 这五类**都不是业务异常**，而是
 *   缺口与责任方问题。把它们从 `topInsights` 里排除之后必须有地方登记，否则「缺口」
 *   会退化成「页面上什么都没有」。
 *
 * ★ `dataBacklog` 是**目录级**事实，在 overview 与所有 Tab 切片中内容一致（与页面级
 *   `InsightReadinessBar` 同源）；Tab 若只关心自己的指标，可自行按 `buckets[].metricIds`
 *   过滤 —— 这样保持单一真值，不引入第二套口径。`historicalReferences` 则**按 Tab 收窄**。
 */
public record InsightSnapshot(
        String snapshotId,
        InsightWindow window,
        String catalogVersion,
        String sourceSha256,
        String ruleVersion,
        Instant generatedAt,
        List<InsightMetricCoverage> coverage,
        Map<String, Object> dataReadiness,
        List<Map<String, Object>> topInsights,
        List<Map<String, Object>> historicalReferences,
        Map<String, Object> dataBacklog,
        Map<String, Object> tabSummaries,
        List<String> appliedSystems,
        String scopeKind,
        String scopeFingerprint,
        String authorizationVersion,
        List<Map<String,Object>> factEvidenceRefs,
        String factEvidenceStatus,
        List<InsightMetricCoverage> sliceBreakdowns,
        Map<String, Object> observations,
        String scopeRevision,
        long accessRevision,
        long rollupRevision,
        String queryRevision) {

    public InsightSnapshot(String snapshotId, InsightWindow window, String catalogVersion, String sourceSha256,
                           String ruleVersion, Instant generatedAt, List<InsightMetricCoverage> coverage,
                           Map<String,Object> dataReadiness, List<Map<String,Object>> topInsights,
                           List<Map<String,Object>> historicalReferences, Map<String,Object> dataBacklog,
                           Map<String,Object> tabSummaries, List<String> appliedSystems, String scopeKind,
                           String scopeFingerprint, String authorizationVersion) {
        this(snapshotId,window,catalogVersion,sourceSha256,ruleVersion,generatedAt,coverage,dataReadiness,
                topInsights,historicalReferences,dataBacklog,tabSummaries,appliedSystems,scopeKind,scopeFingerprint,
                authorizationVersion,List.of(),"NOT_CONFIGURED",coverage,Map.of(),
                scopeFingerprint,1L,1L,"a1:r1");
    }

    public InsightSnapshot(String snapshotId, InsightWindow window, String catalogVersion, String sourceSha256,
                           String ruleVersion, Instant generatedAt, List<InsightMetricCoverage> coverage,
                           Map<String,Object> dataReadiness, List<Map<String,Object>> topInsights,
                           List<Map<String,Object>> historicalReferences, Map<String,Object> dataBacklog,
                           Map<String,Object> tabSummaries, List<String> appliedSystems, String scopeKind,
                           String scopeFingerprint, String authorizationVersion,
                           List<Map<String,Object>> factEvidenceRefs, String factEvidenceStatus) {
        this(snapshotId,window,catalogVersion,sourceSha256,ruleVersion,generatedAt,coverage,dataReadiness,
                topInsights,historicalReferences,dataBacklog,tabSummaries,appliedSystems,scopeKind,scopeFingerprint,
                authorizationVersion,factEvidenceRefs,factEvidenceStatus,coverage,Map.of(),
                scopeFingerprint,1L,1L,"a1:r1");
    }

    public InsightSnapshot(String snapshotId, InsightWindow window, String catalogVersion, String sourceSha256,
                           String ruleVersion, Instant generatedAt, List<InsightMetricCoverage> coverage,
                           Map<String,Object> dataReadiness, List<Map<String,Object>> topInsights,
                           List<Map<String,Object>> historicalReferences, Map<String,Object> dataBacklog,
                           Map<String,Object> tabSummaries, List<String> appliedSystems, String scopeKind,
                           String scopeFingerprint, String authorizationVersion,
                           List<Map<String,Object>> factEvidenceRefs, String factEvidenceStatus,
                           List<InsightMetricCoverage> sliceBreakdowns, Map<String, Object> observations) {
        this(snapshotId,window,catalogVersion,sourceSha256,ruleVersion,generatedAt,coverage,dataReadiness,
                topInsights,historicalReferences,dataBacklog,tabSummaries,appliedSystems,scopeKind,scopeFingerprint,
                authorizationVersion,factEvidenceRefs,factEvidenceStatus,sliceBreakdowns,observations,
                scopeFingerprint,1L,1L,"a1:r1");
    }

    public InsightSnapshot {
        coverage = List.copyOf(coverage);
        dataReadiness = Map.copyOf(dataReadiness);
        topInsights = List.copyOf(topInsights);
        historicalReferences = List.copyOf(historicalReferences);
        dataBacklog = Map.copyOf(dataBacklog);
        tabSummaries = Map.copyOf(tabSummaries);
        appliedSystems = List.copyOf(appliedSystems == null ? List.of() : appliedSystems);
        factEvidenceRefs = factEvidenceRefs == null ? List.of() : factEvidenceRefs.stream().map(Map::copyOf).toList();
        observations = Map.copyOf(observations);
        sliceBreakdowns = sliceBreakdowns == null || sliceBreakdowns.isEmpty() ? coverage : List.copyOf(sliceBreakdowns);
    }

    public Map<String, Object> toMap() {
        LinkedHashMap<String, Object> map = envelope();
        map.put("coverage", coverage.stream().map(InsightMetricCoverage::toMap).toList());
        map.put("dataReadiness", dataReadiness);
        map.put("topInsights", topInsights);
        map.put("historicalReferences", historicalReferences);
        map.put("dataBacklog", dataBacklog);
        map.put("tabSummaries", tabSummaries);
        if (observations.containsKey("diagnosis")) map.put("diagnosisObservations", observations.get("diagnosis"));
        return map;
    }

    /**
     * 只回某个 Tab 的切片（`GET /v2/tabs/{tabKey}` 用），信封与主快照完全一致。
     *
     * ★ `rows` 与 `insights` 由服务层按 Tab 归属算好再传入：诊断 Tab 是**全目录巡检**，
     *   需要「全部覆盖行 + 全部候选」，不能在此处按 `tabKey` 字段过滤掉其它域的候选。
     *
     * ★ `references` 同样由服务层按 Tab 收窄；`dataBacklog` 保持目录级（见类注释）。
     */
    public Map<String, Object> tabMap(
            String tabKey,
            List<Map<String, Object>> rows,
            List<Map<String, Object>> insights,
            List<Map<String, Object>> references) {
        return tabMap(tabKey, rows, insights, references, rows);
    }

    public Map<String, Object> tabMap(
            String tabKey,
            List<Map<String, Object>> rows,
            List<Map<String, Object>> insights,
            List<Map<String, Object>> references,
            List<Map<String, Object>> sliceRows) {
        LinkedHashMap<String, Object> map = envelope();
        map.put("tabKey", tabKey);
        if (observations.containsKey(tabKey)) map.put("observations", observations.get(tabKey));
        map.put("metrics", rows);
        map.put("sliceMetrics", sliceRows != null && !sliceRows.isEmpty() ? sliceRows : rows);
        map.put("topInsights", insights);
        map.put("historicalReferences", references);
        map.put("dataBacklog", dataBacklog);
        map.put("dataReadiness", dataReadiness);
        return map;
    }

    /** 信封件套：目录/规则版本、快照 ID 与授权范围一变，旧快照即作废（§4.1 + B1-R03）。 */
    private LinkedHashMap<String, Object> envelope() {
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        map.put("snapshotId", snapshotId);
        map.put("window", window.toMap());
        map.put("catalogVersion", catalogVersion);
        map.put("sourceSha256", sourceSha256);
        map.put("ruleVersion", ruleVersion);
        map.put("generatedAt", generatedAt.toString());
        map.put("appliedSystems", appliedSystems);
        map.put("scopeKind", scopeKind);
        map.put("scopeFingerprint", scopeFingerprint);
        map.put("scopeRevision", scopeRevision == null ? scopeFingerprint : scopeRevision);
        map.put("accessRevision", accessRevision);
        map.put("rollupRevision", rollupRevision);
        map.put("queryRevision", queryRevision == null ? ("a" + accessRevision + ":r" + rollupRevision) : queryRevision);
        map.put("authorizationVersion", authorizationVersion);
        map.put("fact_evidence_refs", factEvidenceRefs);
        map.put("factEvidenceStatus", factEvidenceStatus);
        return map;
    }
}
