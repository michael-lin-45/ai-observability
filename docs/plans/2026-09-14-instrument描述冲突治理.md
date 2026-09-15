# Instrument 描述冲突治理实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 消除 JVM 重复 Instrument description 噪音，并让共享 Token Instrument 使用稳定、可治理的物理 description。

**Architecture:** 保留 Micrometer JVM 指标并通过 Java Agent 的统一 runtime-telemetry 开关停止重复来源。Token 指标在权威工作簿新增物理 description，经生成器写入 YAML，根应用和观测后端加载后由 Recorder 使用；业务 definition、canonical name 和 input/output 固定标签保持不变。

**Tech Stack:** Java 17、Spring Boot、Micrometer、OpenTelemetry Java Agent 2.28.1、SnakeYAML、Maven、权威 XLSX、Prometheus/OTLP。

**Spec:** `docs/specs/observability/design/35-Instrument描述冲突治理-0914.md`

## Global Constraints

- 权威来源仍为 `docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版_0910全链路口径同步_公式修复.xlsx`。
- YAML 只能由 `tools/observability/MetricCatalogGenerator.java` 生成。
- RUN-011/RUN-012 保留 `gen_ai.client.token.usage` 和 `gen_ai.token.type=input|output`。
- JVM 保留 Micrometer，关闭 `otel.instrumentation.runtime-telemetry.enabled`。
- 每个生产代码变更必须先有看过失败的回归测试；临时产物仅放 `tmp/`。

### Task 1: 目录字段与生成链路

**Files:**
- Modify: `docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版_0910全链路口径同步_公式修复.xlsx`（指标主数据新增 `instrument_description`）
- Modify: `tools/observability/MetricCatalogGenerator.java`
- Modify: `src/main/resources/observability/metric-catalog-v1.yaml`（仅生成）
- Test: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java`
- Test: 生成器/证据验证现有合同测试

- [x] 先增加目录合同断言：RUN-011/012 具有相同非空物理 description，且 definition 仍分别描述输入/输出。
- [x] 运行定向合同测试，确认当前 YAML 因缺字段失败（RED）。
- [x] 用 Artifact Tool 在原工作簿“指标主数据”追加列并写入 96 行物理 description；保留原公式、样式和其他列。
- [x] 生成器读取该列，输出 `instrument_description`，并按物理 Instrument 分组校验一致性。
- [x] 重新生成 YAML，升级 catalog version，核对 workbook SHA/source SHA。
- [x] 重新运行目录、生成器和 YAML 同步合同测试（GREEN）。

### Task 2: 根应用与观测后端模型

**Files:**
- Modify: `src/main/java/com/mobileagent/app/observability/metrics/MetricCatalog.java`
- Modify: `src/main/java/com/mobileagent/app/observability/metrics/MetricCatalogLoader.java`
- Modify: `observability/backend/src/main/java/com/observability/metrics/BackendMetricCatalog.java`
- Modify: `observability/backend` 相关 catalog/API 合同测试

- [x] 先补 loader/backend 测试，要求 `instrumentDescription` 可读取并通过 catalog list/热加载往返（RED）。
- [x] 在根应用 `MetricDefinition`、loader、后端 Definition/Entry/descriptor 中增加字段。
- [x] 对旧管理 payload 缺字段实施显式发布校验，不以业务 definition 静默回退。
- [x] 运行根应用和观测后端定向测试（GREEN）。

### Task 3: Micrometer 注册与 JVM 开关

**Files:**
- Modify: `src/main/java/com/mobileagent/app/observability/metrics/MicrometerMetricRecorder.java`
- Modify: `src/test/java/com/mobileagent/app/observability/MeterInstrumentContractTest.java`
- Modify: `observability/scripts/start-observability-stack.ps1`
- Test: Recorder and startup-script contract tests

- [x] 先让契约测试实际注册 RUN-011/012 并断言物理 description 一致，观察当前失败（RED）。
- [x] 将 Counter/Timer/Summary/Gauge builder 的 description 改为 `instrumentDescription`。
- [x] 启动参数加入 `-Dotel.instrumentation.runtime-telemetry.enabled=false`。
- [x] 运行 Recorder、应用全量测试和启动脚本合同测试（GREEN）。
- [x] 同步修复证据矩阵/总体验证脚本中的旧 95 项硬编码与工作簿 glob 选择，改为目录 `metric_count=96` 和明确基线路径。

### Task 4: 运行态验证与报告

**Files:**
- Create: `tmp/test/20260914-instrument-conflict-verification.*`
- Modify: `docs/tests/observability/` 新增测试报告
- Modify: `progress.md`、`task_plan.md`

- [x] 重启 bank-app 与 Collector，记录进程/端口和启动参数。
- [x] 观察至少 3 个 OTLP 导出周期，统计 JVM/Token description conflict。
- [x] scrape Prometheus，确认 Micrometer JVM 序列、RUN-011 input 和 RUN-012 output 均存在。
- [x] 运行已有前端/监控 E2E，确认目录接口新增字段不改变页面数据。
- [x] 汇总测试报告，记录 promtool/外部环境门禁（若仍不可用）。

运行态验收证据：2026-09-14 20:54:45 重启 Collector 后，错误日志仅含启动信息，`Instrument description conflict` 为 0；`/metrics` 返回 200、runtime telemetry scope 序列为 0，Micrometer JVM 序列仍在。Agent PID=2432 的实际 `jcmd` 命令行包含完整禁用开关。完整结果见 `docs/tests/observability/仪表物理描述冲突治理测试报告-20260914.md`。
