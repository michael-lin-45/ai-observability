package com.observability.display;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.DisplayConfigRecord;
import com.observability.repository.DisplayConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.List;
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
        assertThat(cardTitles("A")).containsExactly("访问用户量", "请求负载", "运行健康");
        assertThat(cardTitles("D")).contains("业务完成率", "业务引导", "转人工");
        assertThat(primaryExpr("D", "业务完成率")).isEqualTo("COCKPIT.BUSINESS_COMPLETION");
        assertThat(cardTitles("C")).containsExactly("用户反馈", "检索空结果");
        assertThat(primaryExpr("C", "用户反馈")).isEqualTo("QLT-021");
        assertThat(primaryExpr("C", "检索空结果")).isEqualTo("QLT-011");
        assertThat(cardTitles("E")).containsExactly("向量检索耗时", "Rerank 耗时");
        assertThat(primaryExpr("B", "Token 消耗")).isEqualTo("RUN-011 + RUN-012");
        assertThat(doc.monitor().hiddenMetricIds()).contains("QLT-003", "BUS-020");
        assertThat(doc.monitor().hiddenMetricIds()).doesNotContain("USG-001", "BUS-001");
        assertThat(stored.get()).isNotNull();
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
        DisplayConfigDocument stale = service.getOrCreate();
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
    void saveIncrementsVersion() {
        DisplayConfigDocument first = service.getOrCreate();
        DisplayConfigDocument second = service.save(first);
        assertThat(second.version()).isGreaterThan(first.version());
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
}
