# Instrument 描述冲突治理设计（2026-09-14）

## 1. 背景与目标

当前 Collector 的 `Instrument description conflict` 有两类来源：

1. Java Agent runtime telemetry 与应用 Micrometer 重复上报 `jvm.memory.used/committed`；两侧样本均有价值，但本 Demo 没有使用 Agent 特有 JVM 标签。
2. RUN-011（输入 Token）与 RUN-012（输出 Token）正确共用 `gen_ai.client.token.usage`，但 Recorder 错把各自业务定义传给 Micrometer description，导致同一物理 Instrument 的 description 随注册顺序变化。

目标是消除重复/不稳定 description，同时保留业务定义、canonical name、固定标签和已有查询语义。

## 2. 设计决策

### 2.1 JVM 指标

- 保留应用 Micrometer JVM 指标（`area`/`id` 标签）。
- 在观测栈启动参数加入 `-Dotel.instrumentation.runtime-telemetry.enabled=false`。
- 不使用已废弃的 Java8/Java17 分拆开关组合。
- 重启 bank-app 与 Collector 后，以 Collector 日志和 Prometheus scrape 验证冲突为零且 Micrometer 时序仍在。

### 2.2 Token 物理 Instrument

- RUN-011 与 RUN-012 继续使用 `gen_ai.client.token.usage`。
- 继续使用固定标签 `gen_ai.token.type=input|output`。
- 在权威工作簿“指标主数据”增加 `instrument_description` 列；同一物理 `(canonical_name, instrument, unit)` 必须使用同一非空 description。
- RUN-011 与 RUN-012 的物理 description 统一为：

  `模型调用使用的 Token 数量，输入与输出由 gen_ai.token.type 区分。`

- `definition` 仍保留每个业务指标自身的输入/输出口径，供字典、接口和页面展示。
- Excel → MetricCatalogGenerator → YAML → 根应用/观测后端模型的字段必须同步；YAML 禁止手工修改。
- Recorder 的 Counter/Timer/Summary/Gauge 注册统一读取 `instrumentDescription`，不得再读取业务 `definition`。

## 3. 数据流与兼容性

```text
指标主数据.instrument_description
        ↓
MetricCatalogGenerator
        ↓
metric-catalog-v1.yaml
        ↓
MetricCatalogLoader / BackendMetricCatalog
        ↓
MicrometerMetricRecorder.description(...)
        ↓
OTLP prometheusexporter HELP
```

`instrument_description` 是新增字段；已有管理接口 payload 采用向后兼容读取，旧草稿缺字段时仅允许生成阶段按 canonical 组校验并拒绝发布，不静默使用业务 definition 作为物理 description。

## 4. 校验与测试

- 生成器校验同一物理 Instrument 的 description 一致且非空。
- 根应用 Catalog 合同校验 RUN-011/012 的 description 一致、业务 definition 仍不同、canonical/fixed tags 不变。
- `MeterInstrumentContractTest` 实际注册 RUN-011 和 RUN-012，验证注册后的同名 meter 只出现一个 description。
- 观测后端 Catalog/API 合同校验新字段可读写，热加载后保持一致。
- 启动参数合同检查 runtime telemetry 开关。
- 证据矩阵/总体验证脚本读取目录 `metric_count`，并显式解析当前权威工作簿，避免新增指标或历史备份使验证脚本误报。
- 运行 Maven 定向/全量、前端构建（接口字段兼容）、Collector 观察窗和 Prometheus scrape 检查。

## 5. 上线与回滚

先发布生成后的目录与代码，再滚动重启应用/Collector。若启动后发现 Micrometer JVM 序列缺失，回滚启动参数即可恢复 Agent runtime telemetry；Token 字段回滚必须回到上一套 Excel/YAML/代码一致版本，不允许单独回滚 YAML。

## 6. 问题处理及跟踪记录

| 日期 | 问题 | 处理结论 | 状态 |
|---|---|---|---|
| 2026-09-14 | JVM description conflict 约 40 条/分钟 | 确认是 Agent/Micrometer 双来源，保留 Micrometer、关闭 Agent runtime telemetry；已重启 Agent/Collector，干净观察窗冲突为 0 | 已实施并验证 |
| 2026-09-14 | RUN-011/012 description 冲突 | 确认 canonical 共用和业务 definition 差异均合理，新增独立物理 description 字段；Excel→YAML→根应用/后端/Recorder 链路已同步 | 已实施并验证 |
| 2026-09-14 | Start-Process 曾拆分 spring-boot JVM 参数 | 启动脚本将完整 `spring-boot.run.jvmArguments` 作为一个带引号的参数传入；`jcmd` 已确认 forked JVM 实际带禁用开关 | 已修复并验证 |
| 2026-09-14 | 证据/总体验证脚本仍假定 95 项且 glob 误选历史工作簿 | 改为读取 YAML `metric_count=96`，并显式绑定 `..._公式修复.xlsx` 与 `backup/..._0830V10.xlsx`；两个脚本均通过 | 已修复并验证 |
| 2026-10-07 | `release-check` 报 `READY` 却 `publish` 必抛（两侧同缺 `instrumentDescription` 时闸门漏跑完备性校验） | **D-1 缺陷A 已修**：`MetricDictionaryService.releaseCheck()` 接入 `validator.validate(draftRows)`，不通过即 `REQUIRES_DEPLOYMENT`（`00 §2 R-71`）。**注：DB 侧 96/96 缺 `instrumentDescription`（缺陷B）仍开放** | 缺陷A 已修复并验证（33/33 绿）；缺陷B 开放 |
