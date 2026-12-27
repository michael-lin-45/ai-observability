package com.observability.display;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.DisplayConfigRecord;
import com.observability.repository.DisplayConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DisplayConfigServiceTest {

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final AtomicReference<DisplayConfigRecord> stored = new AtomicReference<>();
    private DisplayConfigService service;

    @BeforeEach
    void setUp() {
        DisplayConfigRepository repo = mock(DisplayConfigRepository.class);
        when(repo.findById(DisplayConfigService.SINGLETON_ID))
                .thenAnswer(inv -> Optional.ofNullable(stored.get()));
        when(repo.findByIdForUpdate(DisplayConfigService.SINGLETON_ID))
                .thenAnswer(inv -> Optional.ofNullable(stored.get()));
        when(repo.insertIfAbsent(any(DisplayConfigRecord.class)))
                .thenAnswer(inv -> stored.compareAndSet(null, inv.getArgument(0)));
        when(repo.save(any(DisplayConfigRecord.class))).thenAnswer(inv -> {
            DisplayConfigRecord record = inv.getArgument(0);
            stored.set(record);
            return record;
        });
        service = new DisplayConfigService(repo, catalog, new ObjectMapper());
    }

    @Test
    void emptyStorePersistsDefaultCockpitAndHidesWaitingMetrics() {
        DisplayConfigDocument doc = service.getOrCreate();

        assertThat(doc.dashboard().zones()).extracting(DisplayConfigDocument.ZoneSpec::id)
                .containsExactly("diagnosis", "A", "B", "C", "D", "E");
        assertThat(cardTitles("diagnosis")).isEmpty();
        assertThat(doc.schemaVersion()).isEqualTo(2);
        assertThat(doc.version()).isEqualTo(1);
        assertThat(primaryExpr("A", "智能体提问次数")).isEqualTo("USG-003");
        assertThat(doc.dashboard().zones().get(5).hidden()).isTrue();
        assertThat(doc.monitor().hiddenMetricIds()).contains("QLT-003", "BUS-020");
        assertThat(doc.monitor().hiddenMetricIds()).doesNotContain("USG-001", "BUS-001");
        assertThat(stored.get()).isNotNull();
    }

    @Test
    void upgradesTheLegacyDefaultDashboardOnceAndPreservesSavedMonitorSettings() {
        var previous = DefaultDisplayConfigFactory.create(catalog);
        var monitor = new DisplayConfigDocument.MonitorSpec(List.of("USG-001"));
        var legacy = service.save(new DisplayConfigDocument(1, 0, previous.dashboard(), monitor));
        String legacyPayload = stored.get().getPayloadJson();

        var migrated = service.getOrCreate();
        assertThat(migrated.schemaVersion()).isEqualTo(2);
        assertThat(migrated.version()).isEqualTo(legacy.version() + 1);
        assertThat(primaryExpr("A", "智能体提问次数")).isEqualTo("USG-003");
        assertThat(migrated.monitor()).isEqualTo(monitor);
        assertThat(stored.get().getLegacyPayloadJson()).isEqualTo(legacyPayload);
        assertThat(service.getOrCreate()).isEqualTo(migrated);
    }

    @Test
    void preservesAUserCustomizedLegacyDashboard() {
        var customized = seedCustomizedLegacyDashboard();
        assertThat(service.getOrCreate()).isEqualTo(customized);
    }

    @Test
    void saveRejectsUnknownMetricId() {
        DisplayConfigDocument doc = service.getOrCreate();
        DisplayConfigDocument.CardSpec bad = new DisplayConfigDocument.CardSpec(
                "x", "坏卡", null,
                new DisplayConfigDocument.ExprSpec("NOT_A_METRIC", null),
                List.of());
        DisplayConfigDocument.ZoneSpec zone = new DisplayConfigDocument.ZoneSpec(
                "A", "kpi", "系统健康", "A", "#1677ff", List.of(bad));
        DisplayConfigDocument incoming = new DisplayConfigDocument(
                1, 1, new DisplayConfigDocument.DashboardSpec(List.of(zone)), doc.monitor());

        assertThatThrownBy(() -> service.save(incoming))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown identifier");
    }

    @Test
    void migratesLegacySemanticQualityToRecommendedTwoCards() {
        DisplayConfigDocument stale = seedCustomizedLegacyDashboard();
        var oldC = new DisplayConfigDocument.ZoneSpec(
                "C", "kpi", "语义质量", "C", "#52c41a",
                List.of(new DisplayConfigDocument.CardSpec(
                        "c-feedback", "用户反馈", null,
                        new DisplayConfigDocument.ExprSpec("QLT-021", "点赞率"),
                        List.of(new DisplayConfigDocument.ExprSpec("QLT-022", "点踩率")))));
        List<DisplayConfigDocument.ZoneSpec> zones = stale.dashboard().zones().stream()
                .map(z -> "C".equals(z.id()) ? oldC : z)
                .toList();
        DisplayConfigDocument incoming = new DisplayConfigDocument(
                1, stale.version(), new DisplayConfigDocument.DashboardSpec(zones), stale.monitor());
        service.save(incoming);

        DisplayConfigDocument migrated = service.getOrCreate();
        assertThat(cardTitles("C")).containsExactly("用户反馈", "检索空结果");
        assertThat(primaryExpr("C", "检索空结果")).isEqualTo("QLT-011");
        assertThat(migrated.version()).isGreaterThan(incoming.version());
    }

    @Test
    void migratesLegacyDiagnosisAccuracyAndConversionCards() {
        DisplayConfigDocument stale = seedCustomizedLegacyDashboard();
        var oldDiagnosis = new DisplayConfigDocument.ZoneSpec(
                "diagnosis", "diagnosis", "诊断摘要", null, "#1677ff",
                List.of(
                        new DisplayConfigDocument.CardSpec(
                                "diag-perf", "性能瓶颈", "#ff4d4f",
                                new DisplayConfigDocument.ExprSpec("P95(RUN-003)", "首个可见内容 P95"),
                                List.of(new DisplayConfigDocument.ExprSpec("P50(RUN-003)", "P50"))),
                        new DisplayConfigDocument.CardSpec(
                                "diag-accuracy", "准确率风险", "#faad14",
                                new DisplayConfigDocument.ExprSpec("QLT-021", "点赞率"),
                                List.of(new DisplayConfigDocument.ExprSpec("QLT-022", "点踩率"))),
                        new DisplayConfigDocument.CardSpec(
                                "diag-conversion", "转化流失", "#722ed1",
                                new DisplayConfigDocument.ExprSpec("COCKPIT.BUSINESS_COMPLETION", "业务办结率"),
                                List.of()),
                        new DisplayConfigDocument.CardSpec(
                                "diag-sat", "用户反馈", "#52c41a",
                                new DisplayConfigDocument.ExprSpec("QLT-023", "有评价回答覆盖率"),
                                List.of())));
        List<DisplayConfigDocument.ZoneSpec> zones = stale.dashboard().zones().stream()
                .map(z -> "diagnosis".equals(z.id()) ? oldDiagnosis : z)
                .toList();
        service.save(new DisplayConfigDocument(
                1, stale.version(), new DisplayConfigDocument.DashboardSpec(zones), stale.monitor()));

        DisplayConfigDocument migrated = service.getOrCreate();
        assertThat(cardTitles("diagnosis")).isEmpty();
        assertThat(migrated.version()).isGreaterThan(stale.version());
    }

    @Test
    void migratesInProgressFallbackAndGuideDiagnosisCards() {
        DisplayConfigDocument stale = seedCustomizedLegacyDashboard();
        var oldDiagnosis = new DisplayConfigDocument.ZoneSpec(
                "diagnosis", "diagnosis", "诊断摘要", null, "#1677ff",
                List.of(
                        new DisplayConfigDocument.CardSpec(
                                "diag-perf", "性能瓶颈", "#ff4d4f",
                                new DisplayConfigDocument.ExprSpec("P95(RUN-003)", "P95"),
                                List.of()),
                        new DisplayConfigDocument.CardSpec(
                                "diag-fallback", "兜底与闲聊", "#faad14",
                                new DisplayConfigDocument.ExprSpec("BUS-003", "兜底/闲聊率"),
                                List.of(new DisplayConfigDocument.ExprSpec("BUS-002", "次数"))),
                        new DisplayConfigDocument.CardSpec(
                                "diag-guide", "提示问引导", "#722ed1",
                                new DisplayConfigDocument.ExprSpec("BUS-008", "提示问点击率"),
                                List.of(new DisplayConfigDocument.ExprSpec("BUS-007", "点击次数"))),
                        new DisplayConfigDocument.CardSpec(
                                "diag-sat", "用户反馈", "#52c41a",
                                new DisplayConfigDocument.ExprSpec("QLT-023", "有评价回答覆盖率"),
                                List.of())));
        List<DisplayConfigDocument.ZoneSpec> zones = stale.dashboard().zones().stream()
                .map(z -> "diagnosis".equals(z.id()) ? oldDiagnosis : z)
                .toList();
        service.save(new DisplayConfigDocument(
                1, stale.version(), new DisplayConfigDocument.DashboardSpec(zones), stale.monitor()));

        DisplayConfigDocument migrated = service.getOrCreate();
        assertThat(cardTitles("diagnosis")).isEmpty();
    }

    @Test
    void clearsPersistedDiagnosisKpiCards() {
        DisplayConfigDocument current = seedCustomizedLegacyDashboard();
        var legacyDiagnosis = new DisplayConfigDocument.ZoneSpec(
                "diagnosis", "diagnosis", "诊断摘要", null, "#1677ff",
                List.of(new DisplayConfigDocument.CardSpec(
                        "diag-token", "Token成本", "#722ed1",
                        new DisplayConfigDocument.ExprSpec("RUN-014", "单轮均耗 Token"),
                        List.of(new DisplayConfigDocument.ExprSpec("RUN-011 + RUN-012", "周期总量")))));
        var zones = current.dashboard().zones().stream()
                .map(zone -> "diagnosis".equals(zone.id()) ? legacyDiagnosis : zone)
                .toList();
        service.save(new DisplayConfigDocument(
                current.schemaVersion(), current.version(),
                new DisplayConfigDocument.DashboardSpec(zones), current.monitor()));

        DisplayConfigDocument migrated = service.getOrCreate();
        assertThat(cardTitles("diagnosis")).isEmpty();
        assertThat(migrated.version()).isGreaterThan(current.version());
    }

    @Test
    void migratesLegacyTokenCardToRun024() {
        DisplayConfigDocument current = seedCustomizedLegacyDashboard();
        var zoneB = current.dashboard().zones().stream()
                .filter(zone -> "B".equals(zone.id()))
                .findFirst()
                .orElseThrow();
        var legacyCards = zoneB.cards().stream().map(card ->
                "b-token".equals(card.id())
                        ? new DisplayConfigDocument.CardSpec(
                                card.id(), card.title(), card.color(),
                                new DisplayConfigDocument.ExprSpec("RUN-011 + RUN-012", "输入+输出"),
                                List.of(new DisplayConfigDocument.ExprSpec("RUN-011", "输入"),
                                        new DisplayConfigDocument.ExprSpec("RUN-012", "输出")))
                        : card)
                .toList();
        var zones = current.dashboard().zones().stream()
                .map(zone -> "B".equals(zone.id()) ? zone.withCards(legacyCards) : zone)
                .toList();
        service.save(new DisplayConfigDocument(
                current.schemaVersion(), current.version(),
                new DisplayConfigDocument.DashboardSpec(zones), current.monitor()));

        DisplayConfigDocument migrated = service.getOrCreate();
        assertThat(primaryExpr("B", "单轮交互平均总Token")).isEqualTo("RUN-024");
        assertThat(secondaryExprs("B", "单轮交互平均总Token")).containsExactly("RUN-014");
        assertThat(migrated.version()).isGreaterThan(current.version());
    }

    @Test
    void removesNewlyAvailableMetricsFromLegacyAutoHiddenMonitorList() {
        DisplayConfigDocument current = seedCustomizedLegacyDashboard();
        List<String> legacyHidden = new java.util.ArrayList<>(current.monitor().hiddenMetricIds());
        legacyHidden.addAll(List.of("QLT-023", "BUS-002", "BUS-003", "BUS-008", "RUN-024", "REL-006"));
        Map<String, List<String>> moduleOrder = Map.of("D1", List.of("会话与留存", "访问与激活"));
        Map<String, List<String>> metricOrder = Map.of(
                "D1::访问与激活", List.of("USG-002", "USG-001"));
        service.save(new DisplayConfigDocument(
                current.schemaVersion(), current.version(), current.dashboard(),
                new DisplayConfigDocument.MonitorSpec(legacyHidden, moduleOrder, metricOrder)));

        DisplayConfigDocument migrated = service.getOrCreate();

        assertThat(migrated.monitor().hiddenMetricIds())
                .doesNotContain("QLT-023", "BUS-002", "BUS-003", "BUS-008", "RUN-024");
        assertThat(migrated.monitor().hiddenMetricIds()).contains("REL-006");
        assertThat(migrated.monitor().moduleOrderByDimension()).isEqualTo(moduleOrder);
        assertThat(migrated.monitor().metricOrderByModule()).isEqualTo(metricOrder);
    }

    @Test
    void migratesLegacyBusinessCardsToTheCorrelatedSearchFunnel() {
        DisplayConfigDocument current = seedCustomizedLegacyDashboard();
        var oldD = new DisplayConfigDocument.ZoneSpec(
                "D", "kpi", "业务效果", "D", "#d48806", List.of(
                new DisplayConfigDocument.CardSpec(
                        "d-complete", "业务完成率", null,
                        new DisplayConfigDocument.ExprSpec("COCKPIT.BUSINESS_COMPLETION", "Agent 图内结果"),
                        List.of()),
                new DisplayConfigDocument.CardSpec(
                        "d-guide", "业务引导", null,
                        new DisplayConfigDocument.ExprSpec("BUS-007", "提示问点击次数"),
                        List.of()),
                new DisplayConfigDocument.CardSpec(
                        "d-handoff", "转人工", null,
                        new DisplayConfigDocument.ExprSpec("BUS-001", "主动转人工次数"),
                        List.of())));
        var zones = current.dashboard().zones().stream()
                .map(zone -> "D".equals(zone.id()) ? oldD : zone)
                .toList();
        service.save(new DisplayConfigDocument(
                1, current.version(), new DisplayConfigDocument.DashboardSpec(zones), current.monitor()));

        DisplayConfigDocument migrated = service.getOrCreate();
        assertThat(cardTitles("D")).containsExactly("业务跳转转化率", "业务引导办理", "转人工");
        assertThat(primaryExpr("D", "业务跳转转化率")).isEqualTo("BUS-012");
        assertThat(primaryExpr("D", "业务引导办理")).isEqualTo("BUS-018");
        assertThat(secondaryExprs("D", "业务引导办理")).containsExactly("BUS-017", "BUS-009");
        assertThat(migrated.version()).isGreaterThan(current.version());
    }

    @Test
    void savesAndReadsMonitorOrdering() {
        DisplayConfigDocument current = service.getOrCreate();
        var monitor = new DisplayConfigDocument.MonitorSpec(
                current.monitor().hiddenMetricIds(),
                Map.of("D1", List.of("会话与留存", "访问与激活")),
                Map.of("D1::访问与激活", List.of("USG-002", "USG-001")));

        DisplayConfigDocument saved = service.save(new DisplayConfigDocument(
                current.schemaVersion(), current.version(), current.dashboard(), monitor));
        DisplayConfigDocument reloaded = service.getOrCreate();

        assertThat(saved.version()).isGreaterThan(current.version());
        assertThat(reloaded.monitor().moduleOrderByDimension())
                .containsEntry("D1", List.of("会话与留存", "访问与激活"));
        assertThat(reloaded.monitor().metricOrderByModule())
                .containsEntry("D1::访问与激活", List.of("USG-002", "USG-001"));
    }

    @Test
    void saveRejectsUnknownOrderedMetric() {
        DisplayConfigDocument current = service.getOrCreate();
        var monitor = new DisplayConfigDocument.MonitorSpec(
                List.of(), Map.of(), Map.of("D1::访问与激活", List.of("UNKNOWN-001")));

        assertThatThrownBy(() -> service.save(new DisplayConfigDocument(
                current.schemaVersion(), current.version(), current.dashboard(), monitor)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown ordered metric: UNKNOWN-001");
    }

    @Test
    void saveRejectsDuplicateOrderedMetricInOneModule() {
        DisplayConfigDocument current = service.getOrCreate();
        var monitor = new DisplayConfigDocument.MonitorSpec(
                List.of(), Map.of(), Map.of("D1::访问与激活", List.of("USG-001", "USG-001")));

        assertThatThrownBy(() -> service.save(new DisplayConfigDocument(
                current.schemaVersion(), current.version(), current.dashboard(), monitor)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate ordered metric: USG-001");
    }

    @Test
    void saveIncrementsVersion() {
        DisplayConfigDocument first = service.getOrCreate();
        DisplayConfigDocument second = service.save(first);
        assertThat(second.version()).isGreaterThan(first.version());
    }

    @Test
    void savePreservesHiddenZoneWithoutDroppingCards() {
        DisplayConfigDocument current = service.getOrCreate();
        List<DisplayConfigDocument.ZoneSpec> zones = current.dashboard().zones().stream()
                .map(zone -> "B".equals(zone.id()) ? zone.withHidden(true) : zone)
                .toList();
        service.save(new DisplayConfigDocument(
                current.schemaVersion(), current.version(),
                new DisplayConfigDocument.DashboardSpec(zones), current.monitor()));

        DisplayConfigDocument stored = service.getOrCreate();
        DisplayConfigDocument.ZoneSpec hiddenB = stored.dashboard().zones().stream()
                .filter(zone -> "B".equals(zone.id()))
                .findFirst()
                .orElseThrow();
        assertThat(hiddenB.hidden()).isTrue();
        assertThat(hiddenB.cards()).isEqualTo(current.dashboard().zones().get(2).cards());
    }

    private DisplayConfigDocument seedCustomizedLegacyDashboard() {
        var previous = DefaultDisplayConfigFactory.create(catalog);
        var zones = previous.dashboard().zones().stream()
                .map(zone -> "A".equals(zone.id()) ? zone.withHidden(true) : zone)
                .toList();
        return service.save(new DisplayConfigDocument(
                1, 0, new DisplayConfigDocument.DashboardSpec(zones), previous.monitor()));
    }

    @Test
    void readsLegacyZoneJsonWithoutHiddenAsVisible() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String json = """
                {"schemaVersion":1,"version":1,"dashboard":{"zones":[{
                  "id":"E","kind":"kpi","name":"知识检索","letter":"E","color":"#08979c",
                  "cards":[{"id":"e-vec","title":"向量检索耗时","color":null,
                    "primary":{"expr":"RUN-006","label":null},"secondary":[]}]}]},
                 "monitor":{"hiddenMetricIds":[]}}
                """;
        DisplayConfigDocument doc = mapper.readValue(json, DisplayConfigDocument.class);
        assertThat(doc.dashboard().zones()).hasSize(1);
        assertThat(doc.dashboard().zones().get(0).hidden()).isFalse();
        assertThat(doc.dashboard().zones().get(0).cards()).hasSize(1);
        assertThat(doc.monitor().moduleOrderByDimension()).isEmpty();
        assertThat(doc.monitor().metricOrderByModule()).isEmpty();
    }

    private List<String> cardTitles(String zoneId) {
        return service.getOrCreate().dashboard().zones().stream()
                .filter(z -> zoneId.equals(z.id()))
                .findFirst()
                .orElseThrow()
                .cards()
                .stream()
                .map(DisplayConfigDocument.CardSpec::title)
                .toList();
    }

    private String primaryExpr(String zoneId, String title) {
        return service.getOrCreate().dashboard().zones().stream()
                .filter(z -> zoneId.equals(z.id()))
                .findFirst()
                .orElseThrow()
                .cards()
                .stream()
                .filter(c -> title.equals(c.title()))
                .findFirst()
                .orElseThrow()
                .primary()
                .expr();
    }

    private List<String> secondaryExprs(String zoneId, String title) {
        return service.getOrCreate().dashboard().zones().stream()
                .filter(z -> zoneId.equals(z.id()))
                .findFirst()
                .orElseThrow()
                .cards()
                .stream()
                .filter(c -> title.equals(c.title()))
                .findFirst()
                .orElseThrow()
                .secondary()
                .stream()
                .map(DisplayConfigDocument.ExprSpec::expr)
                .toList();
    }
}
