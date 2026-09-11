# 指标字典配置与版本发布 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在观测后台增加可查看、筛选、增删改、整表导入导出并经校验发布的指标字典页面，发布后所有目录消费者原子读取同一 ACTIVE 版本。

**Architecture:** H2 保存 ACTIVE/DRAFT/ARCHIVED 完整目录快照，内置 YAML 只负责空库初始化与恢复。编辑和导入只修改 DRAFT；服务端验证通过后事务切换版本，并以 `AtomicReference<CatalogSnapshot>` 刷新 `BackendMetricCatalog`。XLSX 使用 Apache POI 安全解析和导出，前端通过服务端分页、编辑抽屉和导入差异弹窗维护目录。

**Tech Stack:** Java 17、Spring Boot 3.5.5、Spring Data JPA、H2、Jackson、SnakeYAML、Apache POI、React 18、Ant Design 5、Axios、Vitest、Testing Library、Playwright。

**Spec:** `docs/specs/observability/design/21-指标字典配置与版本发布-0911.md`

## Global Constraints

- 设计、测试用例、实现、E2E、测试报告必须依次完成；发现设计遗漏要先回写设计和用例。
- 目录稳定 ID 不重排；新增 ID 符合 `^[A-Z]{3}-\d{3}$`，新指标默认 `WAITING_SOURCE`。
- AVAILABLE/PROXY/ALIAS 必须继续实行 evidence fail-closed；外部评测与安全围栏未接入时不得提升为 AVAILABLE。
- 页面编辑不直接修改仓库 Excel、TSV、YAML 或 Prometheus 规则。
- XLSX 只执行值读取，不执行公式、宏、OLE 或外部链接；上传上限 10 MB、2,000 行、100 列。
- 临时导入和 E2E 产物放 `tmp/test/`；可复跑测试放 `test/`；精选证据放 `docs/tests/observability/evidence/`。
- 保留当前脏工作区，不还原、不覆盖其他任务改动；每次提交只暂存本任务文件。
- 输入目录版本 `2026-09-10.5`；新增证据投影后的功能发布基线为 `2026-09-11.1`，95 个稳定 ID 不变。

---

### Task 1: 固化测试方案和目录证据契约

**Files:**
- Create: `docs/tests/observability/指标字典配置与版本发布测试方案-20260911.md`
- Modify: `tools/observability/MetricCatalogGenerator.java`
- Modify: `src/main/resources/observability/metric-catalog-v1.yaml`
- Modify: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogGeneratorEvidenceValidationTest.java`
- Modify: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogGeneratorParityTest.java`
- Modify: `observability/backend/src/test/java/com/observability/metrics/V10MetricCatalogContractTest.java`

**Interfaces:**
- Consumes: `metric-implementation-evidence.tsv` 的九列证据契约。
- Produces: YAML 每行新增 `evidence_type`、`producer_ref`、`source_signal`、`query_ref`、`test_ref`、`dependency_owner`、`missing_contract`；目录版本 `2026-09-11.1`。

- [x] **Step 1: 写生成器失败测试**

在 parity test 中加载 `RUN-024` 与 `QLT-003`，分别断言已实现证据和等待依赖被投影：

```java
assertThat(run024).containsEntry("evidence_type", "PROMETHEUS_RULE");
assertThat(run024.get("producer_ref").toString()).isNotBlank();
assertThat(qlt003).containsEntry("dependency_owner", "外部测评系统");
assertThat(qlt003.get("missing_contract").toString()).isNotBlank();
```

- [x] **Step 2: 运行测试确认 RED**

Run: `./mvnw.cmd -q '-Dtest=MetricCatalogGeneratorEvidenceValidationTest,MetricCatalogGeneratorParityTest' test`

Expected: FAIL，YAML 条目缺少证据字段或目录版本仍为 `2026-09-10.5`。

- [x] **Step 3: 最小实现证据投影并重新生成 YAML**

扩展生成器 `Metric` record 和 YAML writer，将 `EvidenceRow` 七个业务字段原样投影；将 `CATALOG_VERSION` 改为 `2026-09-11.1`。运行：

```powershell
java "-Dfile.encoding=UTF-8" tools/observability/MetricCatalogGenerator.java `
  docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版_0910全链路口径同步_公式修复.xlsx `
  src/main/resources/observability/metric-catalog-v1.yaml `
  tools/observability/metric-implementation-evidence.tsv
```

- [x] **Step 4: 验证 GREEN 和 95 项状态不漂移**

Run: `./mvnw.cmd -q '-Dtest=MetricCatalogGeneratorEvidenceValidationTest,MetricCatalogGeneratorParityTest' test`

Expected: PASS；目录计数仍为 95，状态仍为 AVAILABLE 38 / WAITING_SOURCE 21 / WAITING_EXTERNAL 36 / WAITING_EVALUATION 0。

- [x] **Step 5: 提交证据契约**

```powershell
git add docs/tests/observability/指标字典配置与版本发布测试方案-20260911.md tools/observability/MetricCatalogGenerator.java src/main/resources/observability/metric-catalog-v1.yaml src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogGeneratorEvidenceValidationTest.java src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogGeneratorParityTest.java observability/backend/src/test/java/com/observability/metrics/V10MetricCatalogContractTest.java
git commit -m "feat(metrics): project catalog evidence into runtime yaml"
```

### Task 2: 建立版本化 H2 目录仓库和空库初始化

**Files:**
- Modify: `observability/backend/src/main/resources/schema.sql`
- Create: `observability/backend/src/main/java/com/observability/model/MetricCatalogVersionRecord.java`
- Create: `observability/backend/src/main/java/com/observability/model/MetricCatalogEntryRecord.java`
- Create: `observability/backend/src/main/java/com/observability/model/MetricCatalogImportJobRecord.java`
- Create: `observability/backend/src/main/java/com/observability/repository/MetricCatalogVersionRepository.java`
- Create: `observability/backend/src/main/java/com/observability/repository/MetricCatalogEntryRepository.java`
- Create: `observability/backend/src/main/java/com/observability/repository/MetricCatalogImportJobRepository.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/catalog/MetricCatalogDocument.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/catalog/MetricCatalogStore.java`
- Test: `observability/backend/src/test/java/com/observability/metrics/catalog/MetricCatalogStoreTest.java`

**Interfaces:**
- Consumes: `BackendMetricCatalog.catalogEnvelope()` 的 95 项启动目录。
- Produces: `MetricCatalogStore.initializeIfEmpty()`, `activeVersion()`, `draftVersion()`, `listEntries(CatalogEntryQuery)`, `replaceDraft(List<MetricCatalogDocument>)`。

- [x] **Step 1: 写空库初始化失败测试**

```java
@Test
void initializesOneActiveAndOneDraftFromEmbeddedCatalog() {
    store.initializeIfEmpty();
    assertThat(store.activeVersion().versionCode()).isEqualTo("2026-09-11.1");
    assertThat(store.draftVersion().rowCount()).isEqualTo(95);
    assertThat(store.listAll(store.activeVersion().id())).hasSize(95);
}
```

同时断言重复调用幂等、ACTIVE 恰好一个、DRAFT 最多一个、`contentSha256` 为 64 位。

- [x] **Step 2: 运行测试确认 RED**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricCatalogStoreTest' test`

Expected: FAIL，版本表、实体或 Store 尚不存在。

- [x] **Step 3: 增加表、实体、Repository 和事务 Store**

`MetricCatalogStore.initializeIfEmpty()` 使用 `@Transactional`，先查询 ACTIVE；空库时保存 YAML 快照为 ACTIVE，再复制同内容为 DRAFT。内容 SHA 通过稳定字段顺序的 JSON UTF-8 字节计算：

```java
String contentSha256(List<MetricCatalogDocument> rows) {
    byte[] bytes = objectMapper.writeValueAsBytes(rows.stream()
            .sorted(comparing(MetricCatalogDocument::metricId)).toList());
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
}
```

- [x] **Step 4: 运行 Store 测试**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricCatalogStoreTest' test`

Expected: PASS，95 项、ACTIVE/DRAFT、SHA 和幂等性均通过。

- [x] **Step 5: 提交目录仓库**

```powershell
git add observability/backend/src/main/resources/schema.sql observability/backend/src/main/java/com/observability/model/MetricCatalogVersionRecord.java observability/backend/src/main/java/com/observability/model/MetricCatalogEntryRecord.java observability/backend/src/main/java/com/observability/model/MetricCatalogImportJobRecord.java observability/backend/src/main/java/com/observability/repository/MetricCatalogVersionRepository.java observability/backend/src/main/java/com/observability/repository/MetricCatalogEntryRepository.java observability/backend/src/main/java/com/observability/repository/MetricCatalogImportJobRepository.java observability/backend/src/main/java/com/observability/metrics/catalog/MetricCatalogDocument.java observability/backend/src/main/java/com/observability/metrics/catalog/MetricCatalogStore.java observability/backend/src/test/java/com/observability/metrics/catalog/MetricCatalogStoreTest.java
git commit -m "feat(metrics): add versioned metric catalog store"
```

### Task 3: 实现草稿 CRUD、筛选和发布校验

**Files:**
- Create: `observability/backend/src/main/java/com/observability/metrics/catalog/CatalogEntryQuery.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/catalog/MetricCatalogValidator.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/catalog/MetricDictionaryService.java`
- Modify: `observability/backend/src/main/java/com/observability/repository/MetricFactRepository.java`
- Modify: `observability/backend/src/main/java/com/observability/repository/AlertRuleRepository.java`
- Modify: `observability/backend/src/main/java/com/observability/repository/DisplayConfigRepository.java`
- Test: `observability/backend/src/test/java/com/observability/metrics/catalog/MetricDictionaryServiceTest.java`
- Test: `observability/backend/src/test/java/com/observability/metrics/catalog/MetricCatalogValidatorTest.java`

**Interfaces:**
- Consumes: `MetricCatalogStore` 和当前展示配置、告警、metric_fact 引用。
- Produces: `createDraftEntry`, `updateDraftEntry`, `deleteDraftEntry`, `validateDraft`, `publishDraft`, `resetDraft`, `restoreVersion`。

- [x] **Step 1: 写 CRUD、过滤和校验失败测试**

覆盖：新建默认 WAITING_SOURCE、修改时 ID 不变、删除只改 DRAFT、dimension/dataSource/collection/priority/status 组合筛选、revision 冲突返回领域异常。

```java
assertThatThrownBy(() -> service.createDraft(availableWithoutEvidence, revision))
        .isInstanceOf(CatalogValidationException.class)
        .hasMessageContaining("AVAILABLE requires producer_ref");
```

- [x] **Step 2: 运行测试确认 RED**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricDictionaryServiceTest,MetricCatalogValidatorTest' test`

Expected: FAIL，Service 和 Validator 尚不存在。

- [x] **Step 3: 实现验证器和草稿服务**

验证器返回 `CatalogValidationReport(errors, warnings)`，每项含 `code, metricId, field, message`。发布检查稳定 ID、枚举、派生依赖环、canonicalName+fixedTags 歧义、AVAILABLE 证据、等待态缺失契约和外部系统禁升规则。

删除检查新增以下 Repository 方法：

```java
boolean existsByMetricId(String metricId);
boolean existsByMetricIdAndEnabledTrue(String metricId);
```

展示配置中的表达式复用 `DisplayFormula` 提取 ID，不用字符串模糊匹配。

- [x] **Step 4: 运行测试确认 GREEN**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricDictionaryServiceTest,MetricCatalogValidatorTest' test`

Expected: PASS；阻塞错误不改变 ACTIVE，草稿 revision 每次成功写入后递增。

- [x] **Step 5: 提交草稿服务**

```powershell
git add observability/backend/src/main/java/com/observability/metrics/catalog observability/backend/src/main/java/com/observability/repository/MetricFactRepository.java observability/backend/src/main/java/com/observability/repository/AlertRuleRepository.java observability/backend/src/main/java/com/observability/repository/DisplayConfigRepository.java observability/backend/src/test/java/com/observability/metrics/catalog
git commit -m "feat(metrics): add governed metric dictionary drafts"
```

### Task 4: 实现安全 XLSX 导入、差异预检和导出

**Files:**
- Modify: `observability/backend/pom.xml`
- Modify: `observability/backend/src/main/resources/application.yml`
- Create: `observability/backend/src/main/java/com/observability/metrics/catalog/MetricDictionaryWorkbookService.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/catalog/MetricCatalogDiffService.java`
- Test: `observability/backend/src/test/java/com/observability/metrics/catalog/MetricDictionaryWorkbookServiceTest.java`
- Test fixtures: `observability/backend/src/test/resources/metric-dictionary/`

**Interfaces:**
- Consumes: XLSX `InputStream`、当前 DRAFT、`CatalogEntryQuery`。
- Produces: `validateImport(MultipartFile, revision) -> ImportPreview`, `commitImport(jobId, revision)`, `exportXlsx(versionId, query) -> byte[]`。

- [x] **Step 1: 写 XLSX 往返和恶意输入失败测试**

```java
byte[] exported = workbookService.exportXlsx(activeId, CatalogEntryQuery.all());
ImportPreview preview = workbookService.validateImport(file(exported), draftRevision);
assertThat(preview.errors()).isEmpty();
assertThat(preview.rows()).isEqualTo(95);
```

另测缺 Sheet、缺必填列、重复 ID、2,001 行、101 列、公式无缓存、过期 job、基线 revision 冲突、以 `= + - @` 开头文本的导出转义。

- [x] **Step 2: 运行测试确认 RED**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricDictionaryWorkbookServiceTest' test`

Expected: FAIL，POI 依赖和 WorkbookService 尚不存在。

- [x] **Step 3: 增加 Apache POI 并实现安全读写**

使用 `poi-ooxml`，配置 Spring multipart `max-file-size: 10MB`。解析时设置 ZipSecureFile 限制，拒绝宏、外部链接和非 XLSX；读取公式只使用缓存结果，不调用 FormulaEvaluator。导出创建“指标字典”和“导出说明”，冻结首行、开启筛选、设置合理列宽。

```java
ZipSecureFile.setMinInflateRatio(0.01d);
ZipSecureFile.setMaxEntrySize(20L * 1024 * 1024);
ZipSecureFile.setMaxTextSize(10L * 1024 * 1024);
```

- [x] **Step 4: 运行 XLSX 测试并用表格工具检查样例**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricDictionaryWorkbookServiceTest' test`

Expected: PASS。将一次导出保存到 `tmp/test/metric-dictionary-roundtrip.xlsx`，检查两张 Sheet、95 行、版本、来源 SHA、内容 SHA 和公式错误扫描。

- [x] **Step 5: 提交工作簿服务**

```powershell
git add observability/backend/pom.xml observability/backend/src/main/resources/application.yml observability/backend/src/main/java/com/observability/metrics/catalog/MetricDictionaryWorkbookService.java observability/backend/src/main/java/com/observability/metrics/catalog/MetricCatalogDiffService.java observability/backend/src/test/java/com/observability/metrics/catalog/MetricDictionaryWorkbookServiceTest.java observability/backend/src/test/resources/metric-dictionary
git commit -m "feat(metrics): add governed metric dictionary xlsx exchange"
```

### Task 5: 暴露管理 API 并保持目录查询兼容

**Files:**
- Create: `observability/backend/src/main/java/com/observability/controller/MetricDictionaryController.java`
- Create: `observability/backend/src/main/java/com/observability/dto/MetricDictionaryDtos.java`
- Modify: `observability/backend/src/main/java/com/observability/controller/MetricsQueryController.java`
- Test: `observability/backend/src/test/java/com/observability/controller/MetricDictionaryControllerTest.java`
- Modify test: `observability/backend/src/test/java/com/observability/controller/MetricsCatalogControllerTest.java`

**Interfaces:**
- Consumes: `MetricDictionaryService` 和 `MetricDictionaryWorkbookService`。
- Produces: `/api/v1/metric-dictionary/**` REST 契约；现有 `/api/v1/metrics/catalog` 信封新增 `contentSha256`。

- [x] **Step 1: 写控制器失败测试**

使用 MockMvc 覆盖 versions、entries、facets、CRUD、validate、publish、reset、restore、import validate/commit 和 XLSX 下载。断言 400/409/410 错误码及下载 Content-Type：

```java
mockMvc.perform(get("/api/v1/metric-dictionary/export.xlsx"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
```

- [x] **Step 2: 运行测试确认 RED**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricDictionaryControllerTest,MetricsCatalogControllerTest' test`

Expected: FAIL，路由不存在或 catalog 信封缺少 contentSha256。

- [x] **Step 3: 实现 DTO、控制器和异常映射**

Controller 只做参数、HTTP 和下载头处理；领域规则留在 Service。导出文件名通过 RFC 5987 `filename*` 编码，不拼接上传文件名。统一将 `CatalogValidationException -> 400`、`CatalogRevisionConflictException -> 409`、`ExpiredImportJobException -> 410`。

- [x] **Step 4: 运行控制器和后端目录契约测试**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricDictionaryControllerTest,MetricsCatalogControllerTest,V10MetricCatalogContractTest' test`

Expected: PASS；旧数组响应仍有 89 项 STANDARD，信封仍兼容且增加内容 SHA。

- [x] **Step 5: 提交 API**

```powershell
git add observability/backend/src/main/java/com/observability/controller/MetricDictionaryController.java observability/backend/src/main/java/com/observability/dto/MetricDictionaryDtos.java observability/backend/src/main/java/com/observability/controller/MetricsQueryController.java observability/backend/src/test/java/com/observability/controller/MetricDictionaryControllerTest.java observability/backend/src/test/java/com/observability/controller/MetricsCatalogControllerTest.java
git commit -m "feat(metrics): expose metric dictionary management api"
```

### Task 6: 将运行目录切换到 ACTIVE 原子快照

**Files:**
- Modify: `observability/backend/src/main/java/com/observability/metrics/BackendMetricCatalog.java`
- Modify: `observability/backend/src/main/java/com/observability/metrics/catalog/MetricDictionaryService.java`
- Modify: `observability/backend/src/main/java/com/observability/metrics/CachedMetricQueryService.java`
- Modify: `observability/backend/src/main/java/com/observability/display/DisplayConfigService.java`
- Test: `observability/backend/src/test/java/com/observability/metrics/catalog/MetricCatalogPublishIntegrationTest.java`
- Modify test: `observability/backend/src/test/java/com/observability/metrics/BackendMetricCatalogTest.java`

**Interfaces:**
- Consumes: 已验证的 ACTIVE `List<MetricCatalogDocument>`。
- Produces: `BackendMetricCatalog.replaceSnapshot(CatalogSnapshot)`；一次调用固定读取一个 snapshot；缓存键含目录版本。

- [x] **Step 1: 写发布切换失败测试**

```java
service.updateDraft("RUN-024", row -> row.withDisplayName("单轮平均总 Token"), revision);
service.publishDraft("rename RUN-024", revision);
assertThat(catalog.catalogVersion()).isEqualTo("2026-09-11.2");
assertThat(catalog.listCatalog()).filteredOn(e -> e.metricId().equals("RUN-024"))
        .singleElement().extracting(BackendMetricCatalog.MetricCatalogEntry::displayName)
        .isEqualTo("单轮平均总 Token");
```

另测构造快照失败时 ACTIVE 不切换、旧查询请求不混入新快照、展示配置引用阻塞发布。

- [x] **Step 2: 运行测试确认 RED**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricCatalogPublishIntegrationTest,BackendMetricCatalogTest' test`

Expected: FAIL，目录仍为启动时 final 字段。

- [x] **Step 3: 实现 `CatalogSnapshot` 与原子替换**

将 `catalogVersion/sourceSha256/contentSha256/definitions/byId` 封装为不可变快照。所有公共方法开头执行一次 `CatalogSnapshot snapshot = snapshotRef.get()`，后续只使用该局部变量。发布先构造新快照，再事务切换，提交后替换引用并驱逐目录版本相关缓存。

- [x] **Step 4: 运行集成测试和既有指标查询回归**

Run: `cd observability/backend; ../../mvnw.cmd -q '-Dtest=MetricCatalogPublishIntegrationTest,BackendMetricCatalogTest,MetricsQueryServiceGovernedQueryTest,DisplayConfigServiceTest' test`

Expected: PASS；发布后同一版本贯穿 catalog、governQuery、缓存与展示配置。

- [x] **Step 5: 提交原子发布**

```powershell
git add observability/backend/src/main/java/com/observability/metrics/BackendMetricCatalog.java observability/backend/src/main/java/com/observability/metrics/catalog/MetricDictionaryService.java observability/backend/src/main/java/com/observability/metrics/CachedMetricQueryService.java observability/backend/src/main/java/com/observability/display/DisplayConfigService.java observability/backend/src/test/java/com/observability/metrics/catalog/MetricCatalogPublishIntegrationTest.java observability/backend/src/test/java/com/observability/metrics/BackendMetricCatalogTest.java
git commit -m "feat(metrics): publish catalog snapshots atomically"
```

### Task 7: 增加前端 API、筛选模型和导航

**Files:**
- Modify: `observability/frontend/src/api/client.js`
- Modify: `observability/frontend/src/components/Sidebar.jsx`
- Modify: `observability/frontend/src/components/AppLayout.jsx`
- Create: `observability/frontend/src/pages/metric-dictionary/metricDictionaryModel.js`
- Test: `observability/frontend/src/pages/metric-dictionary/__tests__/metricDictionaryModel.test.js`
- Modify test: `observability/frontend/src/pages/display-config/__tests__/DisplayConfigPage.test.jsx`

**Interfaces:**
- Consumes: `/api/v1/metric-dictionary` REST 契约。
- Produces: `fetchMetricDictionaryVersions`, `fetchMetricDictionaryEntries`, `fetchMetricDictionaryFacets`, CRUD/import/publish/export API；`buildDictionaryQuery(filters, page)`。

- [x] **Step 1: 写导航和筛选模型失败测试**

```javascript
expect(buildDictionaryQuery({ dimension: 'D5', dataSource: '外部测评', q: '准确率' }, 2))
  .toEqual({ dimension: 'D5', dataSource: '外部测评', q: '准确率', page: 2, size: 20 });
```

组件测试断言管理菜单顺序为“指标展示配置 → 指标字典 → 系统设置”。

- [x] **Step 2: 运行测试确认 RED**

Run: `cd observability/frontend; npm.cmd test -- --run src/pages/metric-dictionary/__tests__/metricDictionaryModel.test.js src/pages/display-config/__tests__/DisplayConfigPage.test.jsx`

Expected: FAIL，模型和新菜单不存在。

- [x] **Step 3: 实现 API、模型、路由与菜单**

使用 `BookOutlined`，新增 `/metric-dictionary` route meta。查询构造器删除空字符串、`all` 和 undefined，确保筛选与导出复用完全相同参数。

- [x] **Step 4: 运行模型和导航测试**

Run: `cd observability/frontend; npm.cmd test -- --run src/pages/metric-dictionary/__tests__/metricDictionaryModel.test.js src/pages/display-config/__tests__/DisplayConfigPage.test.jsx`

Expected: PASS。

- [x] **Step 5: 提交前端契约**

```powershell
git add observability/frontend/src/api/client.js observability/frontend/src/components/Sidebar.jsx observability/frontend/src/components/AppLayout.jsx observability/frontend/src/pages/metric-dictionary/metricDictionaryModel.js observability/frontend/src/pages/metric-dictionary/__tests__/metricDictionaryModel.test.js observability/frontend/src/pages/display-config/__tests__/DisplayConfigPage.test.jsx
git commit -m "feat(metrics-ui): add metric dictionary route and api"
```

### Task 8: 实现指标字典表格、CRUD 和导入导出界面

**Files:**
- Create: `observability/frontend/src/pages/metric-dictionary/MetricDictionaryPage.jsx`
- Create: `observability/frontend/src/pages/metric-dictionary/MetricEditorDrawer.jsx`
- Create: `observability/frontend/src/pages/metric-dictionary/MetricImportModal.jsx`
- Create: `observability/frontend/src/pages/metric-dictionary/MetricPublishModal.jsx`
- Create: `observability/frontend/src/pages/metric-dictionary/metricDictionary.css`
- Test: `observability/frontend/src/pages/metric-dictionary/__tests__/MetricDictionaryPage.test.jsx`
- Test: `observability/frontend/src/pages/metric-dictionary/__tests__/MetricEditorDrawer.test.jsx`
- Test: `observability/frontend/src/pages/metric-dictionary/__tests__/MetricImportModal.test.jsx`

**Interfaces:**
- Consumes: Task 7 API 和模型。
- Produces: 完整管理页面；编辑抽屉提交 `draftRevision`；导入预检/提交；发布确认；筛选/整表导出。

- [x] **Step 1: 写页面行为失败测试**

覆盖 95 项摘要、组合筛选、新建默认 WAITING_SOURCE、编辑 ID 只读、删除确认、409 保留表单、导入 diff、无错误才能提交、发布必须填写摘要、导出带当前筛选。

```javascript
fireEvent.change(screen.getByLabelText('一级维度'), { target: { value: 'D5' } });
await waitFor(() => expect(fetchMetricDictionaryEntries)
  .toHaveBeenLastCalledWith(expect.objectContaining({ dimension: 'D5' })));
```

- [x] **Step 2: 运行页面测试确认 RED**

Run: `cd observability/frontend; npm.cmd test -- --run src/pages/metric-dictionary/__tests__`

Expected: FAIL，页面组件不存在。

- [x] **Step 3: 实现页面组件**

使用 Ant Design Table、Form、Drawer、Upload、Modal、Select、Tag、Pagination。表格容器 `overflowX:auto`，页面根节点 `minWidth:0; maxWidth:100%`。所有可交互图标有 aria-label；抽屉关闭后焦点返回触发按钮。

- [x] **Step 4: 运行页面测试和前端构建**

Run: `cd observability/frontend; npm.cmd test -- --run src/pages/metric-dictionary/__tests__; npm.cmd run build`

Expected: 页面测试 PASS，Vite build PASS。

- [x] **Step 5: 提交页面**

```powershell
git add observability/frontend/src/pages/metric-dictionary observability/frontend/src/components/AppLayout.jsx
git commit -m "feat(metrics-ui): add governed metric dictionary page"
```

### Task 9: 后端和前端全量回归

**Files:**
- Modify as needed: `docs/specs/observability/design/21-指标字典配置与版本发布-0911.md`
- Modify as needed: `docs/tests/observability/指标字典配置与版本发布测试方案-20260911.md`

**Interfaces:**
- Consumes: Tasks 1-8 完整实现。
- Produces: 无回归的构建结果；所有设计变更和意外问题写入“问题处理及跟踪记录”。

- [x] **Step 1: 运行根项目目录治理测试**

Run: `./mvnw.cmd -q '-Dtest=MetricCatalogGeneratorEvidenceValidationTest,MetricCatalogGeneratorParityTest,MetricCatalogContractTest' test`

Expected: PASS。

- [x] **Step 2: 运行观测后端全量测试**

Run: `cd observability/backend; ../../mvnw.cmd test`

Expected: 0 failures，0 errors。

- [x] **Step 3: 运行观测前端全量测试和构建**

Run: `cd observability/frontend; npm.cmd test; npm.cmd run build`

Expected: 全部 PASS。

- [x] **Step 4: 修复范围内回归并回写设计/用例**

任何失败先记录复现、根因、设计影响、修复和验证命令；小问题直接修复。涉及发布模型、导入语义或权限边界的大变更停止并请求用户确认。

- [x] **Step 5: 提交回归修正**

```powershell
git add docs/specs/observability/design/21-指标字典配置与版本发布-0911.md docs/tests/observability/指标字典配置与版本发布测试方案-20260911.md
git commit -m "test(metrics): close metric dictionary regression gaps"
```

### Task 10: 真实浏览器 E2E、XLSX 验证和测试报告

**Files:**
- Create: `test/observability/e2e-metric-dictionary.spec.mjs`
- Create: `docs/tests/observability/指标字典配置与版本发布测试报告-20260911.md`
- Create selected evidence: `docs/tests/observability/evidence/20260911-metric-dictionary-*.png`
- Temporary outputs: `tmp/test/metric-dictionary-20260911/`

**Interfaces:**
- Consumes: 可运行的 backend/frontend、当前 95 项目录。
- Produces: 可复跑 Playwright E2E、精选截图、XLSX 核验结果和最终测试报告。

- [x] **Step 1: 写 E2E 并确认在未启动服务时失败**

用例覆盖菜单顺序、95 项、全部筛选、草稿 CRUD、导入 diff、非法导入、发布切换、恢复版本、下载 XLSX、键盘和无整页横向溢出。

Run: `npx.cmd playwright test test/observability/e2e-metric-dictionary.spec.mjs --reporter=line`

Expected: 服务未启动时连接失败，证明用例不是静态假通过。

- [x] **Step 2: 启动全栈并执行种子/健康检查**

复用仓库现有启动方式；所有一次性日志写入 `tmp/test/metric-dictionary-20260911/`。确认 backend 9090、frontend 8765 和 `/actuator/health` 正常。

- [x] **Step 3: 运行 E2E 与浏览器证据采集**

Run: `npx.cmd playwright test test/observability/e2e-metric-dictionary.spec.mjs --reporter=line`

Expected: 全部 PASS；console error 为 0；1024、1366、1557 视口均满足 `document.documentElement.scrollWidth <= clientWidth`。

- [x] **Step 4: 验证导出 XLSX**

将下载文件保存到 `tmp/test/metric-dictionary-20260911/export.xlsx`，用工作区表格工具检查“指标字典”和“导出说明”、95 行、基线内容 SHA、首行筛选和公式错误扫描；E2E 发布/恢复会按原子发布规则递增版本号，不能把递增后的版本号误判为内容漂移；将精选证据提升到 `docs/tests/observability/evidence/`。

- [x] **Step 5: 写报告并做最终差异检查**

报告记录测试环境、命令、用例矩阵、通过数、XLSX 检查、截图、问题处理和剩余边界。运行：

```powershell
git diff --check -- docs/plans/2026-09-11-metric-dictionary-management.md docs/specs/observability/design/21-指标字典配置与版本发布-0911.md docs/tests/observability/指标字典配置与版本发布测试方案-20260911.md docs/tests/observability/指标字典配置与版本发布测试报告-20260911.md observability/backend observability/frontend test/observability/e2e-metric-dictionary.spec.mjs tools/observability/MetricCatalogGenerator.java src/main/resources/observability/metric-catalog-v1.yaml
```

Expected: 退出码 0；只允许行尾转换 warning，不允许 whitespace error。

```powershell
git add test/observability/e2e-metric-dictionary.spec.mjs docs/tests/observability/指标字典配置与版本发布测试报告-20260911.md docs/tests/observability/evidence/20260911-metric-dictionary-*.png
git commit -m "test(metrics): verify metric dictionary end to end"
```
