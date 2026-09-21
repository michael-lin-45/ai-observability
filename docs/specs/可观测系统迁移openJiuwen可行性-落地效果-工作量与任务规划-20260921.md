# 可观测系统迁移 openJiuwen 评估：可行性 / 落地效果 / 工作量与任务规划

> **文档类型**：开发设计规格（评估 + 方案）
> **生成日期**：2026-09-21
> **评估对象（双仓版本锚点）**
> - 被测侧：`openJiuwen/jiuwenswarm` @ 分支 `dev/enterprise_kub`，commit **`ea98feca242b0d3a94cbef4680b07a9ffa459f2c`**（2026-08-28 15:00:47 +0800，`!5541 merge kub into dev/enterprise_kub`），本地路径 `D:\GitHub\jiuwenswarm`
> - 我方：`mobile-ai-bank-demo` 可观测系统（backend 250 文件 / 34,092 行 Java；frontend 172 文件 / 36,468 行；collector 4 文件 / 364 行；E2E 38 文件 / 8,101 行；App 埋点 SDK 60 文件 / 7,963 行）
> **方法声明**：本文所有 openJiuwen 结论**均来自逐文件读代码**，不采信其设计文档（`observability/docs/observability_design.md`）的自述。凡文档与代码不一致处，本文以代码为准并单独标注。
> **约束**：本文为评估与规划，**未改动任何生产代码**（符合 `AGENTS.md` §1）。

---

## §0 结论摘要

**一句话结论**：openJiuwen 的可观测是**「框架级三信号底座」**（OTel 原生 + Prometheus/Loki/Tempo + 浏览器直查），架构干净、可移植性高；但我方 96 指标体系的核心资产是**「语义契约 + 业务/治理埋点」**，这部分**任何通用 Agent 框架都给不了**。因此把被测 Agent 从 Spring AI 换到 openJiuwen，**技术上可行、成本可估，但收益主要体现在"框架可自动供数"的约 1/4 指标上，不影响其余约 3/4 的工程量**。

### 五个关键数字

| # | 数字 | 含义 |
|---|---|---|
| 1 | **2 / 96 ≈ 2%** | openJiuwen 原生开箱即可被我方后端解析并落到指标 ID 的指标数（仅 RUN-005、RUN-011/012） |
| 2 | **~20~26 / 96 ≈ 21~27%** | 补完适配层（`ai.metric.id` 注入 + 映射表 + 语义属性）后的乐观覆盖率 |
| 3 | **3 条** | 阻断性合规逃逸路径（内容走 span events、身份走 `jiuwenclaw.*` 前缀键、名字不匹配）→ 详见 §3.2 |
| 4 | **~88 人日 / ~4.2 人月** | 方向 A（我方系统承接 openJiuwen）工作量；若改采其 Prom/Loki/Tempo 为主存储再追加 25~40 人日 |
| 5 | **~65 人日 / ~3.1 人月** | 方向 B（把 openJiuwen 审计/治理能力沉淀进我方产品，对应「目标 1」）工作量 |

### 三条核心判断

1. **语义契约层才是资产，框架是可替换的。** openJiuwen 全仓 `ai.metric.id` / `agent.layer` / `metric_catalog` / `metric_fact` / `resolveMetricId` 关键词命中 **全部为 0**；而我方 96 条指标中，绝大多数由 App 侧自建埋点产出（60 文件 / 7,963 行 / 29 处注入）。换框架动不到这块。
2. **openJiuwen 的审计/治理（AuditRail）与我方"审计"完全不重叠，是纯增量能力。** 我方 `audit` 命中 21 个文件，全部是**管理面操作审计**（`InsightAudit*`、`SecurityAuditEvent`）与 AI 洞察证据留痕；我方 `rule_engine` / `injection` / `jailbreak` / `safety` 命中 **0**。这是「目标 1」值得移植的东西。
3. **最大的技术风险不是"能不能通"，而是"内容会不会漏"。** openJiuwen 把 prompt/response/tool 参数结果**全部写进 span *events***（10 种事件），而我方 `transform/redact` 只对 `span.attributes` 生效 → **内容零脱敏直穿**。这是 P0 级合规缺陷，且**必须在上线前解决**。

---

## §1 评估对象与方法

### 1.1 两仓能力规模对照（代码级实测）

| 维度 | openJiuwen（可观测相关） | 我方（可观测系统） | 倍差 |
|---|---|---|---|
| 埋点 SDK | `jiuwenclaw/telemetry/` **26 文件 / 4,265 行**（代码 3,262） | `src/.../app/observability/` **60 文件 / 7,963 行** | 我方 1.9× |
| 采集/传输配置 | `deploy/templates/`（otel/prom/loki/tempo/obs）58 文件 / 8,073 行（含全套 k8s RBAC/PV/PVC） | `observability/otel-collector/` **4 文件 / 364 行** | jiuwen 22× |
| 观测服务端 | `observability/src/` **4 文件 / 623 行**（FastAPI，纯反代） | `observability/backend/` **250 文件 / 34,092 行 Java** | 我方 55× |
| 观测前端 | `observability/web/src/` **22 文件 / 4,068 行**（含 1,057 行 CSS） | `observability/frontend/src/` **172 文件 / 36,468 行** | 我方 9× |
| 脱敏/日志安全 | `jiuwenclaw/infrastructure/log_masking/` **4 文件 / 543 行** | collector `transform/redact` + App 侧 `RedactingObservationHandler` | — |
| 遥测测试 | `tests/**` 遥测相关 **11 文件 / 5,953 行** | backend test 102 文件 / 16,562 行 + E2E 38 文件 / 8,101 行 | 我方 4.2× |
| 指标目录 | **无**（指标名硬编码在 `metrics.py` + 前端 14 个符号） | `metric-catalog-v1.yaml` **96 条 / 5,196 行**，含 workbook + sha256 溯源 | 我方独有 |
| 全仓体量 | 1,614 tracked files / 1,141 commits / `.py` 842 文件 255,006 行 | 693 文件 / 133,950 行（可观测口径） | — |

### 1.2 openJiuwen 的架构分层（实测）

```
被测 Agent（JiuWenClaw AgentServer）
  ├─ TelemetryRail  (priority=10)  ── 3 span / 10 span event / 20 metric instrument
  └─ AuditRail      (priority=20)  ── 3 detector / 24 规则 / action=log|warn|block
        │  均为 openjiuwen.harness.rails.base.DeepAgentRail 子类（外部 pip 包）
        │  Provider: opentelemetry-sdk（Tracer+Meter+Logger 三 Provider 全开）
        ▼  OTLP (grpc 默认 / http 可选)
OTel Collector (DaemonSet, k8s)
        │  processors: memory_limiter + batch + filter/ownmetrics + filter/drop-session
        │  ⚠️ 无 transform/redact、无 tail_sampling、无 attributes/resource processor
        │  ⚠️ debug exporter（verbosity: detailed）常开
        ├─ traces  → Tempo     (otlp/tempo, backend: local, 单副本)
        ├─ metrics → Prometheus(prometheus exporter :8889, 15s 拉取)
        └─ logs    → Loki      (otlphttp/loki, 文件系统 tsdb, retention 168h)
        ▼
jiuwenclaw-observability (FastAPI, :5274)  ── 纯静态 dist + 3 条反向代理 + 5 条规则 CRUD
        ▼
浏览器端直发 PromQL / TraceQL / LogQL（服务端零查询逻辑、零聚合、零鉴权）
```

**与我方架构的关键差异（决定了移植的性质）**：

| | openJiuwen | 我方 |
|---|---|---|
| 真值存储 | 三个 OSS 存储（Prom/Loki/Tempo） | **自研 Java 后端**（H2 `metric_fact` + 会话/指标表），Prometheus 仅做热查询层 |
| 查询执行位置 | **浏览器**（PromQL/TraceQL/LogQL） | **服务端**（`MetricQueryPort`、`TraceQueryService`） |
| 指标归属 | 无（只有指标名） | `catalog` 96 条 + `resolveMetricId()` 回退链 |
| 采集侧脱敏 | **无** | `transform/redact`（`span.attributes` / `log.attributes` / datapoint `attributes`） |
| 审计/治理规则引擎 | **有**（DB 驱动 + 热加载 + block） | **无** |
| 控制台鉴权 | **无** | Spring Security（25 文件 security 包） |

> **结论**：这不是"把 Java 代码翻译成 Python"，而是**"把语义契约与查询能力接到 OpenTelemetry 标准出口上"**。代码复用率低，契约复用率高。

### 1.3 openJiuwen 埋点层实测清单（对账基线）

**span（3 个）**
| span 名 | SpanKind | 承载 |
|---|---|---|
| `jiuwenclaw.agent.invoke` | SERVER | 根 span，`gen_ai.agent.name`/`gen_ai.conversation.id`/`gen_ai.span.type=agent` |
| `gen_ai.chat` | INTERNAL | LLM 调用，`gen_ai.system`/`gen_ai.request.model`/`gen_ai.usage.*`/`jiuwenclaw.iteration` |
| `gen_ai.tool.execute: {tool_name}` | INTERNAL | 工具调用，`gen_ai.tool.name`/`gen_ai.tool.call.id` |

**span events（10 种）——内容全部在这里，不在 attributes**
`gen_ai.system.message` / `gen_ai.user.message` / `gen_ai.assistant.message` / `gen_ai.tool.message` / `gen_ai.tools.available` / `gen_ai.decision.tool_call` / `gen_ai.decision.answer` / `gen_ai.first_token` / `tool.arguments` / `tool.result`

**metric instrument（20 个）**
- Histogram×6：`jiuwenclaw.request.duration`、`jiuwenclaw.agent.duration`、`gen_ai.client.operation.duration`、`gen_ai.tool.duration`、`jiuwenclaw.session.stuck_age_ms`、`jiuwenclaw.queue.wait_duration`
- Counter×12：`jiuwenclaw.request.count`、`jiuwenclaw.request.error.count`、`gen_ai.client.operation.count`、`gen_ai.client.token.usage`、`gen_ai.tool.call.count`、`gen_ai.tool.error.count`、`jiuwenclaw.session.created.count`、`jiuwenclaw.session.state`、`jiuwenclaw.session.stuck`、`jiuwenclaw.queue.enqueued`、`jiuwenclaw.queue.dequeued`、`jiuwenclaw.message.processed`
- ObservableGauge×2：`jiuwenclaw.session.active`、`jiuwenclaw.queue.depth`

**Rail hook（7 个）**
`before_invoke` / `after_invoke` / `before_model_call` / `after_model_call` / `before_tool_call` / `after_tool_call` / `on_model_exception`

**工程健壮性（值得吸收的两处设计）**
1. **熔断器**：`_hook_safe` 装饰器统计 hook 失败次数，超过 `OTEL_HOOK_FAILURE_THRESHOLD`（默认 10）即 `_degraded=True`，**全部 hook 停摆直到进程重启** → 遥测故障不会拖垮业务。
2. **HITL resume 修复**：`before_invoke` 用 `context.attach(trace.set_span_in_context(agent_span))` 激活；`after_invoke` 用 `context.detach(ctx_token)` 释放；resume 场景用实例级 `_last_agent_span` 兜底作父 span，**避免人工介入后 trace 裂变成孤儿链路**。这是同类框架里少见的细节。
3. **异步隔离**：请求态全部放 `ContextVar`（`_request_context` / `_agent_span_ctx`），并发请求互不污染。

---

## §2 逐层可行性判定

### 2.1 五层可行性矩阵

| 层 | openJiuwen 实际能力 | 承接我方能力的可行性 | 判定 |
|---|---|---|---|
| **① 埋点** | 7 hook / 3 span / 10 span event / 20 instrument；GenAI semconv；熔断；异步隔离；HITL 修复 | **部分可行**。信号种类齐全，但**无 `ai.metric.id`、无 `agent.layer`、无 `intent`**；内容走 events | ⚠️ 需补语义契约 |
| **② 采集** | otelcol DaemonSet；`memory_limiter`+`batch`+`filter/ownmetrics`+`filter/drop-session` | **不可直接承接**。**无脱敏、无采样、无属性/资源处理**，且 `debug` exporter（detailed）常开 | ❌ 必须补 processor |
| **③ 传输** | OTLP grpc(4317)/http(4318)；标准 exporter | **完全可行**，零改动 | ✅ |
| **④ 存储** | Prometheus（NFS PV，15s 拉）+ Loki（168h）+ Tempo（local 单副本） | **不同构**。我方真值在自研后端 `metric_fact`，Prom 仅热层 | ⚠️ 需裁决 |
| **⑤ 前台 UI** | FastAPI :5274 纯静态 dist + 3 反代 + 5 条规则 CRUD；**服务端零查询逻辑** | **不能直接承载**。我方 96 指标视图/会话视图/AI 洞察需服务端聚合 | ❌ 需重写或裁决 |

### 2.2 三条硬阻塞（H1/H2/H3）

#### H1 — 内容走 `span.events`，我方脱敏只覆盖 `span.attributes`（P0 合规缺陷）

**证据（双向）**
- openJiuwen `jiuwenclaw/telemetry/instrumentors/telemetry_rail.py`：`_record_input_messages()` 用 `span.add_event("gen_ai.user.message", {"content": content_str})`、`_record_output_message()` 用 `span.add_event("gen_ai.assistant.message", ...)`、`before_tool_call` 用 `span.add_event("tool.arguments", {"arguments": ...[:4096]})`、`after_tool_call` 用 `span.add_event("tool.result", {"result": result_str})`、`_record_tools()` 用 `span.add_event("gen_ai.tools.available", ...)`。
- 我方 `observability/otel-collector/config-demo.yaml`：`transform/redact` 的**全部**语句是 `delete_key(span.attributes, ...)`（L21–L34）、`delete_key(log.attributes, ...)`（L36–L46）、`delete_key(attributes, ...)`（L50–L56 datapoint context）。**全文没有任何一条针对 `span.events` 的语句。**

**后果**：openJiuwen 的 prompt、模型回复、工具入参、工具返回值、可用工具清单会**原样穿过我方 collector 进入后端与存储**，而 Spring AI 侧同样的内容会被 `gen_ai.input.messages` / `gen_ai.output.messages` / `ai.io.prompt` 规则删除。**同一套脱敏策略在两个被测系统上效果相反。**

**必须的修复**：在 `transform/redact` 增加 `span.events` 维度的处理（OTTL 对 events 的支持需实测；若不支持，需改用自定义 processor 或在后端入库前加一层事件脱敏），并纳入回归测试用例。

#### H2 — 身份键名字不匹配，`jiuwenclaw.*` 前缀身份全量逃逸

**证据**
- openJiuwen `telemetry/attributes.py` 定义身份键：`jiuwenclaw.session.id`、`jiuwenclaw.user.id`、`jiuwenclaw.group.id`、`jiuwenclaw.bot.id`、`jiuwenclaw.channel.id`、`jiuwenclaw.request.id`、`jiuwenclaw.claw.id`。
- `metrics.py` 的 `_with_resource_labels()` 把这些身份键注入到 **metric datapoint attributes**（`JIUWENCLAW_USER_ID` / `GROUP_ID` / `BOT_ID` / `CHANNEL_ID`）；`provider.py` 还把 `jiuwenclaw.claw.id` 写进 **Resource**。
- 我方 `config-demo.yaml` L50–L55 删除的是**无前缀**键名：`session.id` / `session_id` / `user.id` / `user_id` / `trace.id` / `trace_id`。

**后果**：键名不匹配 → 身份维度**零命中**。且我方 L56 的兜底正则 `(?i).*(prompt|response|graph[_.]?state|password|secret|api[_-]?key|authorization).*` 对 `jiuwenclaw.*` 身份键同样不命中。

**必须的修复**：脱敏键表与白名单策略改为**按契约声明**而非按字面枚举（这正是我方 `redaction-policy-v1.yaml` 的 `default_attribute_action: DROP` 思路，需把 openJiuwen 前缀纳入）。

#### H3 — 无指标语义契约，96 指标体系失去挂载点

**证据**：openJiuwen 全仓关键词命中实测

| 关键词 | 命中文件数 |
|---|---|
| `ai.metric.id` | **0** |
| `agent.layer` | **0** |
| `metric_catalog` | **0** |
| `metric_fact` | **0** |
| `resolveMetricId` | **0** |
| `metricCatalog` | **0** |

**后果**：我方 `OtlpParserService.resolveMetricId()` 的解析链（`attributes["ai.metric.id"]` → 硬编码旧名映射 → `null`）在 openJiuwen 数据上**只有硬编码旧名那一段能命中**，其余全部落到 `null`。

**必须的修复**：二选一 —— （a）在 openJiuwen 侧加一条 `SemanticContractRail` 注入 `ai.metric.id`/`agent.layer`/`intent`；或（b）在 collector 侧用 `transform` 按 metric 名反查补齐。**推荐 (a)**，因为 `ai.metric.id` 是"谁埋点谁声明"的语义，在采集侧反查会引入第二份真值源（违反我方「真值源两层」原则）。

### 2.3 三条软阻塞（S1/S2/S3）

| # | 内容 | 影响 | 处置建议 |
|---|---|---|---|
| **S1** | 存储异构：jiuwen 用 Prom/Loki/Tempo 作真值，我方真值在自研后端 `metric_fact` + H2 | 若非引入 Tempo/Loki，则其 trace/log 能力用不上；若引入，则前端要同时掌握 PromQL/TraceQL/LogQL 三套 | 建议**维持我方后端为真值源**，把 jiuwen 的 OTLP 出口直连我方 collector，Tempo/Loki 不进生产（见 §5.2 W5） |
| **S2** | 会话模型不一致：jiuwen 是 `channel / session / request / bot / group / claw` 六级；我方是单一 `sessionId` | 会话视图、会话事件、trace 归属需重映射 | 定义映射表：`jiuwenclaw.session.id → sessionId`；`channel/bot/group` 降级为标签列 |
| **S3** | 控制台零鉴权、零服务端聚合；且 `_relay()` 是**通用方法透传反代**（任意 method + body 转发到上游） | 若采用其控制台，等保/信创合规不通过 | 不采用其控制台；沿用我方前端（已有 Spring Security 25 文件 security 包） |

### 2.4 额外发现的四个真实缺陷（影响移植排期，需提前认知）

| # | 缺陷 | 证据 | 影响 |
|---|---|---|---|
| D1 | **累积时序 vs 我方可能假设增量** | `provider.py` 用 `_CUMULATIVE_TEMPORALITY` 覆盖全部 6 类 instrument，`PeriodicExportingMetricReader(export_interval_millis=30000)` | 我方 `metric_fact` 写入路径若按 delta 处理，**计数与耗时会对不上**；需在 W3.2 专项验证 |
| D2 | **session 指标被 collector 主动丢弃** | `otel.template.yaml` 的 `filter/drop-session` 用正则 `jiuwenclaw\.session\..*` 排除指标 | 20 个 instrument 中 **`jiuwenclaw.session.*` 全部（5 个）永不导出**；UI 上这几个卡片必然 NO_DATA |
| D3 | **工具错误判定靠字符串匹配** | `telemetry_rail.after_tool_call`：`is_error = "error" in lower or "exception" in lower or "traceback" in lower` | 工具正常返回含 "error" 字样的文本（银行场景极常见，如"错误码/失败原因"）会被误判为失败 → 工具错误率虚高 |
| D4 | **Rule 热加载每次 hook 都打 DB** | `audit/detectors/base.py` `_maybe_reload()` → `rule_loader.get_last_updated()` 执行 `SELECT MAX(updated_at) FROM audit_rules` | 每个 LLM 调用触发多次 DB 往返（`before_model_call` + `after_model_call` + 工具 hook），**N+1 查询**；高并发下成为瓶颈 |

---

## §3 落地效果差异评估

### 3.1 指标侧映射对账表（核心量化）

以我方 `OtlpParserService.resolveMetricId()` + `normalizeLegacyMetricName()` 的实测回退链为基准，逐项对账 openJiuwen 的 20 个 instrument：

| openJiuwen 产出的指标名 | 我方回退链能否识别 | 落到哪个指标 ID |
|---|---|---|
| `gen_ai.client.operation.duration` | ✅ 命中 | **RUN-005** |
| `gen_ai.client.token.usage` + `gen_ai.token.type=input` | ✅ 命中 | **RUN-011** |
| `gen_ai.client.token.usage` + `gen_ai.token.type=output` | ✅ 命中 | **RUN-012** |
| `gen_ai.client.token.usage` + `gen_ai.token.type=cache_read` | ❌ 不在链中 | 无（丢） |
| `gen_ai.client.token.usage` + `gen_ai.token.type=cache_creation` | ❌ | 无（丢） |
| `gen_ai.client.token.usage` + `gen_ai.token.type=reasoning` | ❌ | 无（丢） |
| `gen_ai.client.operation.count` | ❌ | 无 |
| `gen_ai.tool.duration` / `.call.count` / `.error.count` | ❌ | 无 |
| `jiuwenclaw.request.duration` / `.count` / `.error.count` | ❌ | 无 |
| `jiuwenclaw.agent.duration` | ❌ | 无 |
| `jiuwenclaw.session.*`（5 个） | ❌（且被 D2 丢弃） | 无 |
| `jiuwenclaw.queue.*`（5 个） | ❌ | 无 |
| `jiuwenclaw.message.processed` | ❌ | 无 |
| **反向缺口**：我方 `RUN-004`（TTFT，链中期望 `gen_ai.client.operation.time_to_first_chunk`） | openJiuwen **不产**（只有 `gen_ai.first_token` span event，无耗时指标） | **无法供数** |

**成品结论：开箱命中 2 / 20 instrument ≈ 10%；折算到我方 96 指标 = 3 条（RUN-005/011/012）≈ 3.1%。**

### 3.2 覆盖率模型（分档）

| 档位 | 覆盖指标数 | 占比 | 说明 |
|---|---|---|---|
| **A. 开箱（零改动）** | 3 / 96 | **3%** | 仅 RUN-005、RUN-011/012，靠硬编码旧名映射 |
| **B. 补适配层后** | ~20~26 / 96 | **~21~27%** | 注入 `ai.metric.id` + 补映射表 + 补 `agent.layer`/`intent` + 会话 ID 对齐。可覆盖 RUN 系列主体、USG 的 token 类、AGT 的一部分 |
| **C. 完全对等** | 96 / 96 | 100% | 但差额的 ~70~76 条（QLT-20 / BUS-12 / GOV-16 / REL-10 等）**与框架无关**，必须业务侧自建埋点，或复用我方 App SDK 思路 |

**差额分类（为什么框架给不了）**

| 指标族 | 条数 | 语义 | 为何框架无法提供 |
|---|---|---|---|
| `RUN-*` | 18 | 运行时（时延/调用/Token/错误） | ✅ 框架可大部分提供（适配后） |
| `USG-*` | 13 | 用量（Token/成本/缓存） | ⚠️ 部分可提供（token 类），成本需模型单价表 |
| `AGT-*` | 7 | 智能体（分层/工具/编排） | ⚠️ 需 `agent.layer` 契约，框架不产 |
| `QLT-*` | 20 | 质量（准确/意图/满意度/MOS） | ❌ 业务语义，需评测链路 |
| `BUS-*` | 12 | 业务（转账/理财/账单等） | ❌ 银行业务事件，必须自建 |
| `GOV-*` | 16 | 治理（合规/风险/审计） | ❌ 需审计规则引擎在业务侧运行 |
| `REL-*` | 10 | 可靠性（重试/降级/一致性） | ❌ 需业务侧故障注入与语义标注 |

> **这是最有价值的一条结论**：换 Agent 框架影响的只是「框架可自动供数」的约 1/4；**剩余约 3/4 的工程量由"语义契约 + 业务埋点"决定，与框架选型无关**。这反过来证明我方把重心放在 `metric-catalog`（96 条 / 5,196 行）+ `redaction-policy` + 三入口契约上是正确的资产配置。

### 3.3 能力对比矩阵（逐能力）

| 能力 | openJiuwen | 我方 | 移植方向 |
|---|---|---|---|
| OTel 三信号（trace/metric/log） | ✅ 全部，含 LoggerProvider | ✅ OTLP 接收 | 对等 |
| GenAI semconv 属性 | ✅ 较完整（含 cache/reasoning token） | ✅ 较完整 | **jiiuwen 更全**（cache_read/cache_creation/reasoning） |
| 指标语义契约（metric_id / 分层） | ❌ 无 | ✅ 96 条 + 回退链 | **我方独有** |
| 指标目录真值源 + 漂移检测 | ❌ 无 | ✅ 四态 `health.metricCatalog` | **我方独有** |
| 会话事件流 | ❌ 仅 session 指标（且被丢弃） | ✅ `SessionEventIngestController` | **我方独有** |
| 业务事件流 | ❌ 无 | ✅ `BusinessEventController` | **我方独有** |
| 服务端查询/聚合 | ❌ 浏览器直查 | ✅ `MetricQueryPort` / `TraceQueryService` | **我方独有** |
| 审计/治理规则引擎 | ✅ 3 detector + 24 规则 + 热加载 + block | ❌ 无 | **← 目标 1 移植方向** |
| 内容安全阻断（force_finish） | ✅ `ctx.request_force_finish()` | ❌ 无 | **← 目标 1 移植方向** |
| 采集侧脱敏 | ❌ 无 | ✅ `transform/redact`（23 键 + 正则兜底） | **我方独有** |
| 上报端脱敏（SpanProcessor 级） | ❌ 无 | ✅ `RedactingObservationHandler` | **我方独有** |
| 正则安全（ReDoS 防护） | ✅ 静态结构 + 性能探测双校验 | ❌ 无 | **← 吸收** |
| 遥测熔断降级 | ✅ `_hook_safe` + 阈值熔断 | ❌ 无 | **← 吸收** |
| HITL/trace 裂变处理 | ✅ `_last_agent_span` 兜底 | ❌ 无（我方无 HITL） | 视业务需要 |
| 队列/会话卡死监控 | ✅ `queue.depth` / `session.stuck` | ❌ 无 | **← 可吸收** |
| 多租户 | ⚠️ `claw.id` 多机器人维度，非多系统租户 | ⚠️ 单 H2，无租户 | 双方都缺 |
| 采集侧采样 | ❌ 无 | ❌ 无（明确不启用 tail sampling） | 双方都缺 |
| 控制台鉴权 | ❌ 无 | ✅ Spring Security | **我方独有** |
| 部署形态 | ✅ 全套 k8s（含 RBAC/PV/PVC/NFS 调优） | ⚠️ 单机 DEMO 为主 | **jiiuwen 更成熟** |

### 3.4 反向收益：openJiuwen 强于我方的 6 项（建议吸收）

1. **审计/治理规则引擎**（DB 驱动 + 热加载 + 三档 action + block 执行）—— 我方完全空白，且带 24 条可用规则。
2. **正则 ReDoS 双校验**（`validate_pattern_structure` 拒绝 `(.*)*`；`validate_pattern_performance` 在 5 个探测样例上限时 50ms）—— 我方若引入规则引擎**必须**带上这一层，否则开放正则即开放 DoS 面。
3. **遥测熔断降级**（hook 失败 10 次全停）—— 我方应有等价机制，避免遥测故障反噬业务。
4. **GenAI token 语义更全**（cache_read / cache_creation / reasoning 三类）—— 我方当前 token 采集仅 input/output（RUN-011/012）。
5. **队列与会话健康指标**（`queue.depth`/`queue.enqueued`/`queue.dequeued`/`queue.wait_duration`/`session.stuck`/`session.active`）—— 我方缺"积压与卡死"这一维度。
6. **k8s 部署工程细节**（Loki active WAL 放 emptyDir 规避 NFS 目录删除非原子 bug；PV 用 `soft` 挂载避免节点卡死；`internalTrafficPolicy: Local` 强制 DaemonSet 本地流量）—— 这是踩过坑的经验，我方 DEMO 单机形态尚未覆盖。

---

## §4 工作量估算与任务规划

### 4.1 估算口径

- 单位：**人日（pd）**，按 1 人月 = 21 pd 折算。
- 假设：1 名高级后端（Java + Python 双栈）+ 1 名高级前端可投入；不含业务侧（银行 Agent 团队）配合人力，凡标注「含联调」的条目按 50% 计业务侧投入。
- 不含：openJiuwen 自身缺陷修复（属上游责任，见 §5）；不含采购/等保测评。
- 引用我方既有资产（collector 脱敏框架、前端空态三态框架、E2E 体系）按"改造"而非"新建"计。

### 4.2 方向 A：我方可观测系统承接 openJiuwen（正向，主问题）

| WBS | 任务 | 交付物 | pd |
|---|---|---|---|
| **W1 契约适配层**（Python，openJiuwen 侧） | | | **14** |
| W1.1 | `SemanticContractRail`（priority=5，先于 TelemetryRail）注入 `ai.metric.id`；优先复用官方扩展点 `TelemetryProviderExtension`（`provider.py` 已有 `ExtensionRegistry` 钩子） | Python 包 + 单测 | 6 |
| W1.2 | 注入 `agent.layer`（L0/L1/L2 分层判定） | 同上 | 2 |
| W1.3 | 注入 `intent` 业务语义（需银行侧意图路由配合，含联调） | 同上 | 3 |
| W1.4 | 会话/请求 ID 对齐（`jiuwenclaw.session.id`→`sessionId`；channel/bot/group 降为标签） | 映射表 + 单测 | 3 |
| **W2 采集侧合规（P0，不可省）** | | | **11** |
| W2.1 | **`transform/redact` 覆盖 `span.events`**（H1）——OTTL 支持性实测；不支持则落自定义 processor | collector 配置/processor + 回归用例 | 4 |
| W2.2 | 脱敏键表改为**按契约声明**（H2），纳入 `jiuwenclaw.*` 前缀身份键 | `redaction-policy` v2 + collector 同步 | 1 |
| W2.3 | 多系统并存：`resource/environment` 硬编码 `deployment.environment.name=demo` / `service.version=1.0.0` 改为按来源分流 | collector 配置 | 3 |
| W2.4 | 采样策略（tail_sampling，两侧当前都无） | collector 配置 + 压测 | 3 |
| **W3 后端适配** | | | **24** |
| W3.1 | 指标名 → `metric_id` 映射表（20 instrument → RUN/USG/AGT 子集） | 映射表 + 契约测试 | 5 |
| W3.2 | **累积时序验证**（H1/D1）：`_CUMULATIVE_TEMPORALITY` 与 `metric_fact` 写入路径对齐 | 诊断报告 + 修复 | 5 |
| W3.3 | 会话事件 / 业务事件入口补齐（openJiuwen 不产，需业务侧补埋点，含联调） | 契约 + 联调 | 8 |
| W3.4 | Trace 详情字段对齐（我方 `spanTree`；span 名差异 `jiuwenclaw.agent.invoke`/`gen_ai.chat`/`gen_ai.tool.execute: X`） | 适配 + 契约测试 | 6 |
| **W4 前端** | | | **16** |
| W4.1 | 空态三态回归（大面积 NO_DATA 场景；`LOADING/NO_DATA/EMPTY` 判定须窄） | 回归用例 | 3 |
| W4.2 | Trace 详情新增 **span events 展示区**（10 种事件） | 页面改造 | 8 |
| W4.3 | 会话视图适配（六级 → 单 sessionId 归一） | 页面改造 | 5 |
| **W5 存储裁决（条件性）** | | | **0 或 25~40** |
| W5.1 | **推荐**：维持我方后端为真值源，jiuwen OTLP 直连我方 collector，Tempo/Loki 不进生产 | 架构决策记录 | **0** |
| W5.2 | 备选：引入 Tempo/Loki 承接 trace/log → 查询层改写 + 前端三套查询语言 | 方案 + 实施 | 25~40 |
| **W6 测试与验收** | | | **23** |
| W6.1 | 属性契约测试（`ai.metric.id`/`agent.layer`/`intent` 全量断言） | 测试套件 | 8 |
| W6.2 | E2E 扩展（沿用我方 38 文件 / 8,101 行体系） | 测试套件 | 10 |
| W6.3 | **安全合规验收**（内容逃逸回归，H1/H2 专项） | 验收报告 | 5 |
| | **方向 A 合计** | | **88 pd（≈4.2 人月）** |

### 4.3 方向 B：openJiuwen 审计/治理能力沉淀进我方产品（逆向，「目标 1」）

| WBS | 任务 | 交付物 | pd |
|---|---|---|---|
| B1 | `audit_rules` 真值源（H2 建表 + Spring Data + 版本/迁移），对齐其 10 列schema（`rule_name`/`detector`/`pattern`/`severity`/`action`/`enabled`/`description`/时间戳） | 表 + Repository + 契约测试 | 8 |
| B2 | 三 detector 移植（`tool_risk` / `pii` / `safety`），含 24 条默认规则 | Java 实现 + 单测 | 10 |
| B2' | **银行行业规则扩展**（账号/卡号脱敏、大额转账、理财适当性、客户隐私字段） | 规则集 | 4 |
| B3 | 规则热加载（**改造** jiuwen 的"每次查 `MAX(updated_at)`"为 TTL 缓存 + 版本号，规避 D4） | 实现 + 压测 | 3 |
| B4 | 审计事件通道（独立于 trace 的 log 信号 + `trace_id` 关联；`audit.type` + 扁平 `audit.*` 属性） | 通道 + 存储 + 查询 | 8 |
| B5 | **block 执行链**（我方 Spring AI 侧等价 `request_force_finish` 钩子）—— 最难项，需 Agent 框架配合 | 设计 + 实现 + 联调 | 12 |
| B6 | 前端：审计日志页（LogQL 式过滤 → 我方服务端查询）+ 规则管理页（CRUD + 测试沙箱） | 2 个页面 | 12 |
| B7 | 正则安全（采纳 jiuwen 的 ReDoS 静态 + 性能双校验） | 校验器 + 单测 | 2 |
| B8 | 测试与合规验收 | 测试套件 + 报告 | 10 |
| | **方向 B 合计** | | **69 pd（≈3.3 人月）** |

### 4.4 总计与排期建议

| 方案 | 工作量 | 说明 |
|---|---|---|
| 只做方向 A（换框架） | **88 pd ≈ 4.2 人月** | 达成"jiuwen 数据能进我方平台、合规不出事" |
| 只做方向 B（吸收治理） | **69 pd ≈ 3.3 人月** | 达成"我方具备 AI 内容审计与阻断能力" |
| A + B 并行（2 人） | **~110 pd ≈ 5.2 人月**（有共享项，非简单相加） | 推荐 |

**里程碑建议（A+B 并行，2 人）**

| 里程碑 | 内容 | 出口判据 |
|---|---|---|
| **M1（W1–W2，约 5 周）** | 契约适配 + 采集侧合规 | `ai.metric.id` 全量注入；**H1/H2 专项验收通过**（内容/身份零逃逸）；CONTRIBUTING 前置已对齐 |
| **M2（W3–W4，约 5 周）** | 后端 + 前端适配 | 开箱命中率从 3% 提升到 ≥21%；Trace 详情可见 span events；空态无误报 |
| **M3（B1–B4，约 5 周）** | 审计规则引擎落地 | 24+4 条规则可 CRUD；热加载无 N+1；审计事件可按 trace_id 关联 |
| **M4（B5–B6 + W6，约 5 周）** | block 执行 + 前端 + 全量验收 | 阻断可生效；E2E 全绿；安全合规验收报告签发 |

### 4.5 前置裁决项（未拍板前不建议动工）

| # | 待裁决 | 影响 |
|---|---|---|
| 1 | **是否保留我方后端为唯一真值源？**（不引入 Tempo/Loki） | 决定 W5 = 0 还是 +25~40 pd；决定前端是否需要掌握三套查询语言 |
| 2 | **block 执行的责任边界**：阻断由可观测系统做，还是由 Agent 网关做？ | B5 的 12 pd 归属与接口形态 |
| 3 | openJiuwen 版本锁定：`dev/enterprise_kub` 是**开发分支**（HEAD 日期 2026-08-28，且 `openjiuwen.core` 是外部 pip 包，独立版本） | 契约适配层要跟随上游演进，需定版本策略 |
| 4 | 是否要求 openJiuwen 侧配合注入 `ai.metric.id`（方案 a）还是我方在 collector 反查（方案 b） | 决定是否产生第二份真值源（我方原则反对 b） |
| 5 | 多系统并存形态：多 Agent 系统共用一套观测后端，还是各一套？ | 直接决定 W2.3 与租户模型 |
| 6 | 是否接受在开放正则规则的同时引入 ReDoS 校验（B7） | 安全合规 |
| 7 | 贡献路径：社区**无 CONTRIBUTING / CLA / SECURITY** 文件（仅 Apache-2.0 LICENSE + OPEN_SOURCE_SOFTWARE_NOTICE.md） | 见 §6 前置条件 |

---

## §5 openJiuwen 待补齐 / 增强清单（助力可观测构建与项目复制）

> 定位：这些是 openJiuwen **仍处开发态**、补齐后能显著提升"可观测能力构建"与"项目复制/应用"效率的点。按收益排序，每条附代码证据。

| # | 缺口 | 证据 | 影响 | 建议 |
|---|---|---|---|---|
| **1** | **无指标语义契约** | `ai.metric.id`/`agent.layer` 全仓命中 0 | 所有下游看板只能硬编码指标名；前端已硬编码 14 个符号，指标一改全断 | 引入「指标目录 + 语义契约」，让埋点方声明 `metric_id`；这是**最高价值补齐项** |
| **2** | **无指标目录真值源与漂移检测** | 无 `metric_catalog`；`metrics.py` 的 description 是内联字符串 | 无法回答"这个指标该不该有数据"；与我方 AVAILABLE/WAITING_* 四态无法对齐 | 建立目录 + 健康度（可用/待外部源/待业务源） |
| **3** | **内容写在 span events，导致属性级脱敏全失效** | `telemetry_rail.py` 10 处 `add_event`；我方 collector 只处理 `.attributes` | **合规红线**（内容原样落盘）；且下游无法用统一属性策略治理 | 改为 `gen_ai.input.messages`/`gen_ai.output.messages` 语义属性，或明确要求使用方在采集侧处理 events |
| **4** | **collector 无脱敏 processor** | `otel.template.yaml` processors 仅 memory_limiter/batch/filter×2 | 任何使用方都要自己重写一份脱敏 | 提供官方 `transform/redact` 基线（我方 23 键清单可直接复用） |
| **5** | **`filter/drop-session` 丢弃全部 session 指标** | 正则 `jiuwenclaw\.session\..*` | 20 个 instrument 里 5 个**永不导出**，UI 卡片必然 NO_DATA | 若是临时调试遗留，应移除或改为可配 |
| **6** | **无采样** | 无 `tail_sampling` | 高并发下存储成本不可控；样板项目复制时无参考 | 提供 tail_sampling 基线配置 |
| **7** | **debug exporter 常开且 `verbosity: detailed`** | `otel.template.yaml` exporters 含 `debug` 且进入三条 pipeline | 生产环境日志量爆炸 | 改为 profile 控制，默认关闭 |
| **8** | **`_maybe_reload()` 每次 hook 查 DB** | `audit/detectors/base.py` → `SELECT MAX(updated_at)` | 每个 LLM 调用多次 DB 往返 | 加 TTL 缓存或本地 watcher |
| **9** | **工具错误判定靠字符串匹配** | `"error" in lower or "exception" in lower or "traceback" in lower` | 银行场景误判率高（错误码文本），工具错误率虚高 | 改用结构化判定（异常类型 / 结果码字段） |
| **10** | **控制台零鉴权 + 通用反代** | `server.py` 无 `Depends`/`Authorization`；`_relay()` 透传任意 method+body；8 条路由 | 企业/信创场景不可直接上线 | 加鉴权 + 收紧反代白名单 |
| **11** | **`service.version` 硬编码 `0.1.5`；`OTEL_ENABLED` 默认 `false`** | `provider.py` resource attrs；`config.py` `enabled: bool = False` | 版本无法追溯；默认不采集，复制项目时易误判"没数据" | 从包版本读取；文档强调开启方式 |
| **12** | **文档与代码矛盾 + 协作规范缺失** | `audit_rail.py` docstring 仍写"detectors are placeholder stubs"，实际已完整实现；仓库无 `CONTRIBUTING.md`/`CLA.md`/`SECURITY.md`/`CODE_OF_CONDUCT.md` | 新人误判能力边界；**外部贡献无流程可依** | 修正 docstring；补协作规范（这是合入社区的前置条件） |

---

## §6 我方代码可贡献 / 合入社区的清单

> **前置条件**：社区为 **Apache-2.0**，许可允许贡献；但仓库**没有 `CONTRIBUTING.md`、`CLA.md`、`SECURITY.md`**，且无贡献者协议文件。**合入前必须先与社区确认贡献流程**（华为系开源项目通常需要 CLA 或 DCO），此项列为 §4.5 待裁决第 7 条。此外我方代码含银行行业语义，**须先做脱敏与业务信息剥离**再提交。

| 优先级 | 我方资产 | 为什么适合贡献 | 建议形态 |
|---|---|---|---|
| **P0** | **采集侧脱敏基线**：`otel-collector/config-demo.yaml` 的 `transform/redact`（`span.attributes` 10 键 + `log.attributes` 11 键 + datapoint `attributes` 6 键 + 正则兜底） | 直接补上 §5 第 4 条缺口；是"能跑且经过验证"的清单，不是空设计 | 提 PR 到 `deploy/templates/otel.template.yaml`，作为 `transform/redact` 默认基线 |
| **P0** | **脱敏策略真值源模式**：`redaction-policy-v1.yaml`（`default_attribute_action: DROP` + `allowed_span_attributes` 白名单） | 提供"白名单而非黑名单"的治理范式，比枚举删除更抗新增字段 | 作为设计提案（issue / design doc） |
| **P0** | **上报端脱敏处理器**：`RedactingObservationHandler`（App 侧 OTel SpanProcessor） | openJiuwen **在 OTLP 上报端没有任何脱敏等价物**（只有日志文件脱敏 + 审计扫描）；这是真实空白 | 提供算法与设计；Python 侧可落为 `SpanProcessor` 实现 |
| **P1** | **指标目录 + 字典真值源 + 漂移检测**：`metric-catalog-v1.yaml`（96 条 / 5,196 行，含 workbook + sha256 溯源）+ `MetricCatalogHealthIndicator`（四态） | 补上 §5 第 1、2 条缺口，是**社区完全空白**且最有长期价值的资产 | 抽象为通用 schema 后贡献；业务字段（银行）剥离 |
| **P1** | **会话事件 + 业务事件双入口契约**：`SessionEventIngestController` / `BusinessEventController` 及其 DTO/结果模型 | openJiuwen 只有 session **指标**，缺"事件流"这一层；补上后业务可观测才有落点 | 契约定义 + 参考实现 |
| **P1** | **E2E 测试体系**：38 文件 / 8,101 行 Playwright（含四道防线、串行隔离、baseURL 前缀处理） | 对比 jiuwen 遥测测试 11 文件 / 5,953 行，我方在**端到端**维度更厚 | 抽为通用观测台 E2E 模板 |
| **P2** | **告警规则定义 + 前端规则页**：`AlertRuleDefinition` + `AlertRulesPage.jsx` | 补齐"指标有了之后怎么用"的最后一环 | 通用化后贡献 |
| **P2** | **空态三态判定规范**：`LOADING / NO_DATA / EMPTY` 三态分离 + `data-loading` 挂点协议 | 直接对应 jiuwen 的 D2/§5 第 5 条（session 指标被丢弃后 UI 必然 NO_DATA）——**有规范才不会把"设计上不该有"误报成"坏了"** | 作为前端设计规范提案 |
| **P2** | **多租户经验**：`resource/environment` 改造 + 脱敏键去前缀化踩坑记录 | 双方都缺多租户；我方有真实踩坑 | 文档 / issue |

### 6.1 我方应当**吸收**（而非贡献）的四项

| 来源 | 吸收点 |
|---|---|
| openJiuwen `log_masking/engine.py` | **ReDoS 双校验**（静态拒 `(.*)*` + 性能探测限时）——我方引入规则引擎时必带 |
| openJiuwen `telemetry_rail.py` | **遥测熔断降级**（`_hook_safe` + 失败阈值全停） |
| openJiuwen `telemetry_rail.py` | **HITL resume 的 `_last_agent_span` 兜底**（避免 trace 裂变）——我方若接入 HITL 场景即需 |
| openJiuwen `deploy/templates/*.yaml` | **k8s 部署工程细节**（NFS `soft` 挂载、Loki active WAL 放 emptyDir、DaemonSet `internalTrafficPolicy: Local`） |

---

## §7 风险清单

| # | 风险 | 等级 | 触发条件 | 应对 |
|---|---|---|---|---|
| R1 | **内容逃逸导致合规事故**（H1） | 🔴 P0 | 直接上线，未做 span events 脱敏 | 列为 M1 出口判据；W2.1 + W6.3 强制 |
| R2 | **身份键逃逸**（H2） | 🔴 P0 | 同上 | 键表改按契约声明；纳入回归 |
| R3 | **累积时序误读导致指标全错**（D1） | 🟠 P1 | `metric_fact` 按 delta 处理 CUMULATIVE 数据 | W3.2 专项验证，先出诊断报告再改 |
| R4 | **上游为开发分支，接口随时变** | 🟠 P1 | 跟随 `dev/enterprise_kub` 演进 | 锁定 commit；契约层做版本适配；优先走官方扩展点（`TelemetryProviderExtension`）而非 monkey-patch |
| R5 | **`openjiuwen.core` 是外部 pip 包**（`openjiuwen.core` 529 处 import） | 🟠 P1 | 契约适配层依赖 rail 内部结构 | 只依赖公开钩子（7 个 hook + `ExtensionRegistry`），不触碰私有属性 |
| R6 | **覆盖率预期落空**：业务侧以为"换了框架就有 96 指标" | 🟠 P1 | 对 §3.2 覆盖率模型认知不一致 | 把覆盖率模型写进项目启动材料；明确 ~3/4 指标需业务自建 |
| R7 | **block 执行链难以落地**（B5） | 🟡 P2 | Spring AI 侧无等价 `request_force_finish` | 与网关团队定边界（§4.5 第 2 条）；退路：只做 log/warn，不阻断 |
| R8 | **贡献被拒 / 无流程可依** | 🟡 P2 | 社区无 CONTRIBUTING/CLA | 先开 issue 对齐流程，再提 PR；优先提 P0 两项（脱敏基线）作为试探 |
| R9 | **两侧都无采样** | 🟡 P2 | 生产流量上升 | 一并补 tail_sampling（W2.4） |
| R10 | **D4 类性能坑被复制**（每次 hook 查 DB） | 🟡 P2 | 直接照搬 AuditRail | 移植时即改造为 TTL 缓存（B3） |

---

## §8 待确认问题（请主人拍板）

1. **方向 A 的存储裁决**：维持我方后端为唯一真值源（推荐，W5=0），还是引入 Tempo/Loki（+25~40 pd）？
2. **block（内容阻断）责任边界**：放在可观测系统，还是放在 Agent 网关？
3. **两个方向是否并行推进**（推荐 A+B，2 人约 5.2 人月），还是先做 A 再做 B？
4. `ai.metric.id` 注入由 **openJiuwen 侧**做（推荐）还是我方 collector 反查？
5. 多 Agent 系统是**共用一套观测后端**还是各一套？（决定租户模型）
6. openJiuwen 版本策略：锁 `ea98fec` 还是跟随开发分支？
7. 是否启动社区贡献（需先确认 CONTRIBUTING/CLA 流程）？若启动，是否先提 P0 的脱敏基线做试探？

---

## 附录 A 证据索引

> 下列路径均可在 `D:\GitHub\jiuwenswarm`（openJiuwen）与 `D:\GitHub\mobile-ai-bank-demo`（我方）复核。

**openJiuwen 侧**

| 主题 | 文件:行 |
|---|---|
| 配置项与默认值 | `jiuwenclaw/telemetry/config.py`（`TelemetryConfig`，`enabled=False`，`log_messages=True`） |
| Provider/时序/Resource | `jiuwenclaw/telemetry/provider.py`（`_CUMULATIVE_TEMPORALITY`、`PeriodicExportingMetricReader(30000)`、`service.version="0.1.5"`、`_build_extension_provider_bundle`） |
| 属性字典 | `jiuwenclaw/telemetry/attributes.py`（`gen_ai.*` + `jiuwenclaw.*` 全量） |
| 20 个 instrument | `jiuwenclaw/telemetry/metrics.py`（`create_histogram/counter/observable_gauge` + `_with_resource_labels`） |
| 3 span / 10 span event / 7 hook | `jiuwenclaw/telemetry/instrumentors/telemetry_rail.py`（`start_span`、`add_event`、`async def *_invoke/_*_call`） |
| 熔断器 | 同上 `_hook_safe` + `_failure_threshold`(`OTEL_HOOK_FAILURE_THRESHOLD`) |
| HITL 修复 | 同上 `_last_agent_span` + `set_telemetry_context(is_resume=)` |
| 内容写入 events | 同上 `_record_input_messages` / `_record_output_message` / `_record_tools` / `_record_decision` |
| 工具错误字符串判定 | 同上 `after_tool_call` 的 `is_error` |
| 审计 rail | `jiuwenclaw/telemetry/instrumentors/audit_rail.py`（`priority=20`、`block_if_set`、`ctx.request_force_finish`） |
| 三 detector | `jiuwenclaw/telemetry/audit/detectors/{tool_risk,pii_scanner,safety_filter,base}.py` |
| 审计日志通道 | `jiuwenclaw/telemetry/audit/logger.py`（OTel Logs `emit`、`audit.*` 扁平属性、`_current_trace_id`） |
| 规则热加载 | `jiuwenclaw/telemetry/audit/rule_loader.py` + `detectors/base.py` `_maybe_reload()` |
| `audit_rules` 表 + 24 条默认规则 | `observability/src/jiuwenclaw_observability/schema.py`（`AUDIT_RULES_TABLE`、`DEFAULT_RULES`） |
| 控制台服务 | `observability/src/jiuwenclaw_observability/server.py`（3 反代 + 5 规则 CRUD + 静态挂载，无鉴权） |
| 日志脱敏引擎 + ReDoS 防护 | `jiuwenclaw/infrastructure/log_masking/engine.py`（`validate_pattern_structure`、`validate_pattern_performance`、`_BUILTIN_RULES` 4 条） |
| collector 配置 | `deploy/templates/otel.template.yaml`（processors / exporters / `filter/drop-session` 正则 / debug detailed） |
| 存储配置 | `deploy/templates/prometheus.template.yaml`、`loki.template.yaml`（`retention_period: 168h`）、`tempo.template.yaml`（`backend: local`） |
| 控制台部署 | `deploy/templates/observability.template.yaml` + `deploy/observability_handler.sh` |
| 镜像构建 | `docker/Dockerfile.observability` |
| 遥测测试 | `tests/unit_tests/telemetry/*`（6 文件）+ `tests/system_tests/verify_telemetry_e2e.py` 等 |
| 许可 | `LICENSE`（Apache-2.0）；**无** `CONTRIBUTING.md`/`CLA.md`/`SECURITY.md` |

**我方侧**

| 主题 | 文件:行 |
|---|---|
| 采集侧脱敏（**只覆盖 attributes**） | `observability/otel-collector/config-demo.yaml:18-56`（`trace_statements` L20-34、`log_statements` L35-46、`metric_statements` datapoint L47-56） |
| 资源硬编码 | 同上 L65-72（`deployment.environment.name=demo`、`service.version=1.0.0`） |
| 导出目标 | 同上 L80-100（`otlp_http/json_backend:127.0.0.1:9090`、`prometheus:127.0.0.1:9464` namespace `workbuddy`） |
| 指标目录 | `src/main/resources/observability/metric-catalog-v1.yaml`（96 条 / 5,196 行，workbook + sha256 溯源） |
| 脱敏策略 | `src/main/resources/observability/redaction-policy-v1.yaml`（`default_attribute_action: DROP`） |
| 上报端脱敏 | `src/main/java/com/mobileagent/app/observability/security/RedactingObservationHandler.java` |
| 指标 ID 解析链 | `observability/backend/src/main/java/com/observability/service/OtlpParserService.java`（`resolveMetricId` L838、`normalizeLegacyMetricName` L871） |
| 查询层 | `observability/backend/src/main/java/com/observability/metrics/MetricQueryPort.java`、`service/TraceQueryService.java` |
| 双入口 | `session/SessionEventIngestController.java`、`controller/BusinessEventController.java`、`ingest/PublicBusinessEventController.java` |
| 真值存储 | `model/MetricFact.java`、`model/MetricsAgg.java`、`repository/{MetricFact,MetricsAgg}Repository.java` |
| 目录健康 | `metrics/catalog/MetricCatalogHealthIndicator.java`、`MetricDictionaryWorkbookService.java` |
| 鉴权 | `security/SecurityConfig.java`（security 包 25 文件） |
| 告警 | `alert/AlertRuleDefinition.java`、`model/AlertRule.java`、`frontend/src/pages/AlertRulesPage.jsx` |

## 附录 B 复现脚本（一次性调试，已入 `tmp/debug/`）

| 脚本 | 用途 |
|---|---|
| `tmp/debug/jw_inv1.py` | 全仓体量/扩展名/分组盘点 |
| `tmp/debug/jw_bundle.py` | 抽取 telemetry 核心 + 服务端/部署源码为可读 bundle |
| `tmp/debug/jw_compare.py` | 前端查询层、外部依赖、指标目录探针、我方能力对照 |
| `tmp/debug/jw_gap.py` | jiuwenbox 策略引擎、collector 能力探针、TODO 扫描 |
| `tmp/debug/jw_collab.py` | 许可/协作规范、帧测测试规模、signal 常量汇总 |
| `tmp/debug/my_inv2.py` | 我方可观测系统规模与能力组件盘点 |

---

**文档结束** · 本文为评估与规划，未改动任何生产代码。开工前请先裁决 §4.5 七项与 §8 七个问题。
