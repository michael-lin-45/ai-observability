package com.observability.metrics.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.MetricCatalogEntryRecord;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.DisplayConfigRepository;
import com.observability.repository.MetricCatalogEntryRepository;
import com.observability.repository.MetricCatalogImportJobRepository;
import com.observability.repository.MetricCatalogVersionRepository;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * D-1 缺陷 B 的本机"旧库修复"演练（一次性 H2）。
 *
 * <p>目的：云端旧库（ACTIVE 缺 {@code instrumentDescription}）的修复路径能否走通，只能在
 * "旧库场景"下验证 —— 健康的库永远触发不到发布闸门，因此不能靠"本机库正常"外推。
 *
 * <p>本测试用一次性 H2 复现四种状态并逐段断言：
 * <ol>
 *   <li>造旧库（ACTIVE+DRAFT 同缺）⇒ 缺陷 A 修复后 {@code release-check} 不再误报 READY，publish 抛校验错；</li>
 *   <li>只补 DRAFT（"方案 A 字面"）⇒ <b>被发布闸门拒</b>（TECHNICAL_CONTRACT_REQUIRES_DEPLOYMENT）；</li>
 *   <li>out-of-band 回填 ACTIVE + reset DRAFT ⇒ {@code READY} 且 publish 成功、产生新版本；</li>
 *   <li>baseline 漂移归零（ACTIVE 追平内嵌 YAML）。</li>
 * </ol>
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricCatalogDescriptionBackfillRehearsalTest {

    private static final String FIELD = "instrumentDescription";

    @Autowired MetricCatalogVersionRepository versions;
    @Autowired MetricCatalogEntryRepository entries;
    @Autowired MetricCatalogImportJobRepository imports;
    @Autowired MetricFactRepository facts;
    @Autowired AlertRuleRepository alerts;
    @Autowired DisplayConfigRepository displays;

    private ObjectMapper mapper;
    private MetricCatalogStore store;
    private MetricDictionaryService service;
    private BackendMetricCatalog catalog;

    /** 原始（= 内嵌 YAML）payload，用于"回填"时恢复成与 YAML 逐字段一致。 */
    private final Map<String, String> originalJson = new HashMap<>();

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper().findAndRegisterModules();
        catalog = new BackendMetricCatalog();
        store = new MetricCatalogStore(versions, entries, imports, mapper, catalog);
        store.initializeIfEmpty();
        service = new MetricDictionaryService(
                store, new MetricCatalogValidator(), facts, alerts, displays, mapper, catalog);
        originalJson.clear();
        entries.findByVersionIdOrderByMetricIdAsc(store.activeVersion().id())
                .forEach(row -> originalJson.put(row.getMetricId(), row.getPayloadJson()));
    }

    private void strip(Long versionId) {
        mutate(versionId, true);
    }

    private void restoreFromBaseline(Long versionId) {
        mutate(versionId, false);
    }

    private void mutate(Long versionId, boolean remove) {
        for (MetricCatalogEntryRecord row : entries.findByVersionIdOrderByMetricIdAsc(versionId)) {
            try {
                Map<String, Object> payload = mapper.readValue(
                        row.getPayloadJson(), new TypeReference<LinkedHashMap<String, Object>>() { });
                if (remove) {
                    payload.remove(FIELD);
                } else {
                    String baseline = originalJson.get(row.getMetricId());
                    row.setPayloadJson(baseline);
                    entries.save(row);
                    continue;
                }
                row.setPayloadJson(mapper.writeValueAsString(payload));
                entries.save(row);
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }
        entries.flush();
    }

    @Test
    void oldDbBackfillUnblocksPublish() {
        // 0) 起点：bootstrap 出的库是好的（与缺陷 B 的结论一致）
        assertThat(store.listAll(store.activeVersion().id()))
                .allSatisfy(row -> assertThat(row.payload().get(FIELD))
                        .as("bootstrap 应已带描述").isNotNull());
        assertThat(store.baselineStatus().baselineDriftCount()).isZero();

        // 1) 造旧库：ACTIVE 与 DRAFT 同时缺字段
        strip(store.activeVersion().id());
        strip(store.draftVersion().id());
        assertThat(store.baselineStatus().baselineDriftCount())
                .as("ACTIVE 缺描述 ⇒ 与内嵌 YAML 的 96 处技术漂移").isEqualTo(96);
        assertThat(service.releaseCheck().status())
                .as("缺陷 A 修复后：不再因'两侧同缺'而误报 READY")
                .isEqualTo(MetricCatalogReleaseGate.REQUIRES_DEPLOYMENT);
        assertThatThrownBy(() -> service.publishDraft(
                "旧库直接发布", store.draftVersion().revision()))
                .as("两侧同缺 ⇒ publish 被校验挡（CatalogValidationException）")
                .isInstanceOf(CatalogValidationException.class);

        // 2) 只补 DRAFT（"方案 A 字面"）：会被发布闸门拒
        restoreFromBaseline(store.draftVersion().id());
        assertThat(service.releaseCheck().status())
                .as("ACTIVE 仍缺、DRAFT 已补 ⇒ 技术上差异非空")
                .isEqualTo(MetricCatalogReleaseGate.REQUIRES_DEPLOYMENT);
        assertThatThrownBy(() -> service.publishDraft(
                "只补 DRAFT", store.draftVersion().revision()))
                .as("★方案 A 字面不成立：被技术契约闸门拒")
                .isInstanceOf(TechnicalContractChangeException.class)
                .hasMessageContaining("TECHNICAL_CONTRACT_REQUIRES_DEPLOYMENT");

        // 3) out-of-band 回填 ACTIVE + reset DRAFT ⇒ 闸门转 READY ⇒ publish 成功
        restoreFromBaseline(store.activeVersion().id());
        service.resetDraft(store.draftVersion().revision());
        assertThat(service.releaseCheck().status())
                .as("ACTIVE 追平 YAML、DRAFT 跟随 ACTIVE ⇒ 无技术差异")
                .isEqualTo(MetricCatalogReleaseGate.READY);

        MetricDictionaryService.PublishResult result = service.publishDraft(
                "补齐 instrumentDescription（缺陷 B 回填）", store.draftVersion().revision());
        assertThat(result.active().versionCode()).isEqualTo("2026-09-14.5");

        // 4) 漂移归零：ACTIVE 已追平内嵌 YAML
        assertThat(store.baselineStatus().baselineDriftCount())
                .as("回填后 ACTIVE == 内嵌 YAML ⇒ drift 0")
                .isZero();
        assertThat(catalog.listCatalog())
                .allSatisfy(entry -> assertThat(entry.instrumentDescription()).isNotBlank());
    }
}
