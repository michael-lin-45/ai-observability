# openJiuwen 七仓 AI 业务可观测整合开发详细设计

| 项 | 值 |
|---|---|
| 版本 | v1.3 |
| 日期 | 2026-09-27 |
| 状态 | **2026-09-27 已获施工授权；Python 安装包/provider loader、profile/SPI/会话回放与合成 trace 合同验证完成，真实业务流/可靠发布器继续施工** |
| 上位设计 | `71-openJiuwen七仓AI业务可观测整合-总体设计-0927.md` |
| 共享契约 | `55`/`56`；本文不复制 T0 DDL/profile schema |
| 测试 | `openJiuwen七仓AI业务可观测整合-测试方案/测试用例-0927.md` |

---

## A. 模块边界与依赖方向

```text
adapters/openjiuwen-*  ──> canonical contracts ──> existing ingest ports
       │                         │                         │
       ├─ Python extension       ├─ identity              ├─ OTLP parser
       ├─ Java bridge            ├─ semantic kind         ├─ SessionEvent ingest
       ├─ lifecycle source       ├─ reliable fact         ├─ topology store
       ├─ terminal outcome       ├─ external sink config  ├─ external exporters
       └─ Studio reader (P2)     └─ disposition           └─ existing query ports
```

依赖纪律：

1. adapter 可以依赖 canonical contract，canonical contract 不依赖具体 OpenJiuwen 包。
2. 前端不识别 `producer_flavor` 决定布局；后端返回归一模型与 capability status。
3. adapter 不直接写页面专用表；经现有 ingest/query port 落库。
4. `55/56` 的系统、profile、拒收、PII、容量、时钟合同为共享底座。

建议新增目录（施工期再创建）：

```text
adapters/
  observability-spi/             # 框架/业务无关合同
  openjiuwen-python/
  openjiuwen-java/
  lifecycle-source-openjiuwen/   # Rail 等 source adapter
  terminal-outcome-sse/          # SSE 等 outcome adapter
  outcome-profiles/              # finance/icbc 等领域判定；不反向依赖公共 SPI
observability/backend/.../openjiuwen/
  OpenJiuwenEnvelopeNormalizer
  OpenJiuwenSessionAliasResolver
  OpenJiuwenMetricDispositionRegistry
  LowCodeTraceIngestService        # Phase 2
```

---

## B. Compatibility BOM 与启动校验

### B1. BOM 模型

```yaml
compatibility:
  producer_flavor: oj-python-highcode
  service_language: python
  source_repo: jiuwenswarm
  source_ref: dev-stable
  source_commit: <full-sha>
  source_version: 0.2.x
  fetch_depth: 1
  source_schema_version: telemetry-v1
  mapping_profile: openjiuwen-python-v1
  required_capabilities: [traces, metrics, logs, reliable_session]
```

启动硬校验：

- `producer_flavor`、语言、schema version、profile 组合必须在 allowlist；
- profile 引用目录 ID 全部存在且状态允许摄入；
- 62 个 `openjiuwen.*` 键全部归档；6 个工具内容同义键整组覆盖；
- 21 个源 metric 全部在 disposition manifest 中且无重复 owner；
- 不支持的版本拒绝启动或进入 `QUARANTINED`，不得默用最近 profile。

### B2. Profile 选择

| flavor | 选择条件 | profile |
|---|---|---|
| `oj-python-highcode` | Python + agent-core/jiuwenswarm schema | `openjiuwen-python-v1` |
| `oj-java-develop` | Java + tracerotel schema | `openjiuwen-java-v1` |
| `oj-java-finance` | finance lifecycle source + icbc terminal outcome envelope | `openjiuwen-finance-v1`；仅 source/outcome Profile，公共 SPI 不含应用类型 |
| `oj-studio-db` | Studio table schema fingerprint | `openjiuwen-studio-v1` |

现有 `openjiuwen-v1.yaml` 在迁移期可作为 Python alias，但最终须显式 flavor 化；禁止一个 profile 同时解析 Python repr 与 Java JSON 而不声明 value format。

---

## C. Canonical contracts

### C1. Envelope

```text
CanonicalObservationEnvelope
  systemKey, producer, producerFlavor, serviceLanguage
  sourceRepo, sourceSchema, sourceSchemaVersion
  traceId?, spanId?, parentSpanId?
  sessionId?, turnId?, graphRunId?
  observedAt, sourceEventAt?
  mappingProfile, samplingState, maskingPolicyVersion
  payloadType, payloadRef
```

不要求所有入口物理保存完整 envelope，但必须能从持久化字段或 provenance 重建上述关键维度。

### C2. 会话别名解析

优先级是“已注册 schema 的确定规则”，不是通用猜测：

| flavor | 接受的原始键 | canonical |
|---|---|---|
| Python | `openjiuwen.session.id`、已登记的 session attribute | `session_id` |
| Java develop | `openjiuwen.session_id`、`session.id` | `session_id` |
| Java HTTP 边界 | `conversation_id` | `session_id`，保留 `source_key=conversation_id` |
| Studio | `trace_summary.session_id`/经核定字段 | `session_id` |

冲突规则：同一 envelope 同时出现两个非空且值不同的会话键，进入拒收台账 `CONFLICTING_SESSION_ALIAS`，不得任选一个。

全局身份：`SessionIdentity(system_key, producer, session_id)`。`SessionMaterializer`、repository 查询和前端 deep link 均以此为边界；对旧 URL 只在唯一命中时兼容。

### C3. ReliableFact

```text
ReliableFact
  event_id              # 全局幂等
  fact_type              # SESSION/TURN/BUSINESS/AUDIT/EVALUATION/TRAJECTORY/CONTEXT
  system_key, producer, producer_flavor
  session_id?, turn_id?, trace_id?, graph_run_id?
  sequence?, epoch?
  occurred_at, recorded_at
  schema_version
  payload                # 入库前已掩码/加密，受类型 schema 校验
```

trajectory/context 事实必须保留 `event_id/sequence/epoch/recorded_at` 与 compaction 因果引用；乱序可重排展示，但原时间与顺序字段不改写。

### C4. Lifecycle 与 Terminal Outcome 合同

```text
LifecycleEvent
  event_id, operation_id, attempt_id
  event_type            # RUN/MODEL/TOOL/AGENT_HANDOFF/RETRY
  phase                 # STARTED/COMPLETED/FAILED/RECOVERED/EXHAUSTED
  trace_id?, span_id?, session_id?, turn_id?
  occurred_at, source_schema_version
  attributes            # 已按白名单与掩码策略治理

TerminalOutcome
  event_id, operation_id, attempt_id
  state                 # ACCEPTED/SUCCEEDED/FAILED/CANCELLED/TIMEOUT/UNKNOWN_TERMINAL
  terminal_source       # SSE/WEBSOCKET/MQ/RECEIPT/POLLING
  business_code?, error_class?, duration_ms?
  receipt_ref?, occurred_at, schema_version
```

接口职责：

- `LifecycleSourceAdapter`：把 Rail、callback、interceptor 等框架事件转为 `LifecycleEvent`，不得判断某个银行的最终业务成功。
- `TerminalOutcomeAdapter`：只解析传输载体并保留原始终态 provenance，不以 HTTP 200、流关闭或 UI 卡片状态推断成功。
- `OutcomeProfile`：按 `business_domain + source_schema_version` 把 terminal payload/receipt 解释为 canonical state；应用专用 DTO 只允许存在于此层。
- `ContextCarrierPort`：传播 `trace/session/turn/operation/attempt/event`；`ReliableFactPublisher` 负责幂等、对账和持久化。
- 公共 SPI 的编译依赖检查必须证明不存在 `finance`、`icbc_shanghai` 包；用第二组 callback+MQ/receipt fixture 验证无须修改公共合同。

---

## D. 四条 adapter 设计

### D1. OJ-PY

沿用 `51/52/59` 的免 fork 路线：

- `bank_obs` 扩展包由 `RailManager.import_extension` 装载；
- 官方 `TelemetryProviderExtension` 指向客户侧 Collector；
- `OTEL_ENABLED=true`、采样 1.0、三信号 endpoint 通过 G-OTEL-1；
- `OTEL_REDACT_PROMPTS/COMPLETIONS=false`，内容进入我方档④掩码；
- Session/业务终态进入 ReliableFact/SessionEvent，不从 trace 猜；
- trajectory/context 通过可靠事件 sink 输出，不塞入高基数 metric label。

### D2. OJ-JAVA

- `agent-core-java@develop` trace 经其 OTel 扩展输出；`agent-solution` 只负责装配。
- 装配时显式关闭源端不可逆 SHA-256/截断，PII 在我方统一策略处理；若客户要求源端脱敏，则 capability 声明 `content_replay=DEGRADED_SOURCE_REDACTION`。
- usage 多键双写先规范化再去重；去重键至少含 trace/span/metric semantic/period。
- Micrometer 运维指标进 `oj.runtime.*` 目录域，不与 AI token/agent 指标混算。
- Spring Boot 4/OTel BOM 与我方 Boot 3 后端解耦：只经 OTLP/HTTP 契约，不把对方依赖引入我方 backend pom。

### D3. OJ-LIFE（公共能力；finance/icbc 为首批 Profile）

- `agent-core-java@finance` 不假设存在 tracerotel；其 `AgentRail` 仅实现 `LifecycleSourceAdapter`，把 10 个生命周期钩子转换为 canonical event/span/metric candidate。
- 北向 SSE 只实现 `TerminalOutcomeAdapter`；`success/error/execution_time` 与 receipt 由 `icbc_shanghai` Outcome Profile 解释后写 ReliableFact，并用 `event_id/operation_id/attempt_id/trace_id` 与 lifecycle 对账。
- 具体工具空壳不作为埋点 owner；公共 SPI 不引用 `finance` 或 `icbc_shanghai` DTO、Service、状态枚举和 endpoint 常量。
- `agent-runtime-java@icbc_shanghai` 的 headers/query/path/body 进入任何日志或属性前先治理；该要求属于通用 terminal adapter 安全合同，不是工行特例。
- 交易成功以最终业务 receipt/terminal result 为准；HTTP 200、SSE 关闭、表单提交或卡片出现均不是成功证据。
- 新增 WebSocket/MQ/轮询或其他框架 Rail 时，只增加 source/outcome adapter 与 Profile，不修改 `ReliableFact`、查询 API 或页面模型。

### D4. OJ-STUDIO（Phase 2）

`LowCodeTraceIngestService`：

1. 按 `(source_instance, trace_summary.id)` 游标读取，保留高水位与失败重试；
2. 读取 summary 后批取 detail，原子投影一个 trace；缺 detail 时进入 quarantine，不提交游标；
3. `mode==1` 才进入生产指标；0/2 的被挡数量可见；
4. `status=interrupted/start/running` 不进成功/失败分母与终态时长；
5. `input/output/attributes` 在转换器出口经过同一 `IngestMaskingPolicy`；
6. 微秒/毫秒按字段合同转换一次；负耗时按 I-8 记账不修数；
7. `component_type → semantic_span_kind`；source/loop 字段投影 `graph_topology`；
8. schema fingerprint 改变时自动停采并告警，禁止错位读取。

一期不创建此服务；UI 返回 `NOT_IMPLEMENTED/CHANNEL_NOT_BUILT`。Studio 无 OTel logs 返回 `WAITING_SOURCE/UPSTREAM_SIGNAL_ABSENT`。

---

## E. Metric disposition 与 recorder

### E1. Manifest schema

```yaml
source_instruments:
  gen_ai.skill.token.usage:
    disposition: CATALOG_EXTENSION_REQUIRED
    reason: token_counter_not_context_truncation_ratio
    owner: metric-governance
  gen_ai.skill.error.count:
    disposition: REJECTED_SEMANTIC_MISMATCH
    replacement_semantics: AGT-016{result=error}
  jiuwenclaw.request.duration:
    disposition: CATALOG_EXTENSION_REQUIRED
    source_unit: s
    target_unit: ms
    transform: multiply_1000_once
```

manifest 由工具生成，不手工声称“15 条已映射”。生成输入是 upstream spec + governed catalog；输出包含 hash，写入启动日志和测试证据。

### E2. 去重与 temporality

- 同逻辑 usage 多键出现时先按 alias group 合并；counter/gauge/histogram 不互换。
- cumulative/delta 显式声明；缺声明进入 `SOURCE_ONLY` 或拒收，不推测。
- source unit、target unit 与 transform 构成三元组，transform idempotency 必测。
- 目录扩项须经字典发布流程；未发布前保持 `WAITING_SOURCE`/`CATALOG_EXTENSION_REQUIRED`。

### E3. AI 洞察取数

AI 洞察只能通过 `MetricQueryPort` 和 read-only evidence snapshot 读指标；trajectory/context/audit 通过可靠事实只读端口。禁止直接查 adapter 私表，也禁止 legacy dual-write 只为点亮页面。

---

## F. Trace、拓扑与日志最小后端修正

### F1. 语义 kind

在 `TraceQueryService` 前形成唯一的 `semantic_span_kind`：

| 来源键 | 示例 | 归一结果 |
|---|---|---|
| `gen_ai.span.type` | agent/llm/tool | `AGENT/LLM/TOOL` |
| `gen_ai.operation.name` | chat/invoke/execute_tool | 按注册规则归一 |
| `openjiuwen.workflow.*` | workflow/node | `WORKFLOW/NODE` |
| Studio `component_type` | agent/tool/loop | `AGENT/TOOL/LOOP` |

列表查询按归一 kind/显式 source contract，而不是仅匹配本地 operation name。结构树保存未知 kind；瀑布只过滤真正不适合的内部 span，并显示排除原因计数。

### F2. 拓扑合流

`GraphTopologyPort` 读取优先级：

1. 版本化静态图定义；
2. Studio `source_ids/component_*/loop_*` 的确定关系；
3. trace 实际节点/边；
4. 仅作 UI 虚线的推断关系。

合流键：`system_key + graph_definition_id + graph_version + graph_run_id`。Trace 详情查询须读取 `GraphTopologyStore`，不能只从 span 的 `graph.definition` 属性取图。

### F3. 日志查询

`LogQueryController → LogQueryService → LogRepository` 的查询对象必须携带 `systemKey/userId/sessionId/traceId/timeRange`。每个非空过滤条件必须进入 repository predicate；未知 `systemKey` 不回退全集。返回 `applied_filters` 供 E2E 断言，避免 UI 有控件但后端无过滤。

### F4. API 兼容

- 既有响应字段不删除；新增 `capabilityStatus/reasonCode/evidenceRef/producerFlavor` 为可选字段。
- 旧客户端未传 `systemKey` 时按授权默认系统处理，不得返回所有系统。
- deep link 带复合身份；旧 `sessionId` 唯一命中才 302 到新地址，多命中返回冲突选择而非任选。

### F5. 可选 Langfuse/Tempo Trace Sink

首期采用 Collector fan-out，不让本平台反向依赖第三方查询 API：

```text
masked canonical OTLP trace
  ├─ local-authority exporter          # 必选
  ├─ tempo exporter                    # 可选
  └─ langfuse OTLP/HTTP projection     # 可选
```

建议模块：

```text
ExternalTraceSinkRegistry   # type/endpoint/tenant/secretRef/enabled/profileVersion
TraceSinkProjection         # canonical OTLP → sink-specific attributes
ExportDeliveryLedger       # success/failure/backlog/drop/lastSuccess，禁止存 secret
TraceDeepLinkResolver       # trace/session → 外部只读 URL
TraceStoreQueryPort         # 仅为未来联邦查询预留，本期无实现要求
```

配置与行为约束：

- endpoint、Basic/API key、Tempo tenant header 只引用 Secret/KMS，不写入仓库、日志或证据文件。
- PII 掩码与系统授权在 fan-out 之前完成；每个 sink 可再缩小允许字段，但不能恢复已掩码内容。
- Tempo 使用 canonical OTLP/resource attributes；其 TraceQL、service graph、metrics-generator 不替代我方 trace 查询和 governed metrics。
- Langfuse 使用版本化 projection；本地 v3 部署只作取证。`session.id` 与当前 `langfuse.session.id` 等属性漂移必须以 sink profile + 兼容测试处理，不得在业务 adapter 硬编码。
- sink 各自拥有 bounded queue、retry/backoff、circuit breaker 与 drop/backlog 指标；本地 exporter 优先且独立，外部失败只返回 `EXTERNAL_SINK_DEGRADED`。
- UI 仅消费 `provider/status/lastSuccess/sampling/retention/deepLink`；不同 Provider 数量不得静默合并。联邦查询若立项，须实现 `TraceStoreQueryPort`、租户/RBAC、缓存、分页和 capability matrix 后再开放。

---

## G. 内容治理与配置单源

### G1. 规则源

定义单一 `masking-policy.yaml`（施工时具体路径由 `56` 合并决定），生成：

- Java `IngestMaskingPolicy` 测试夹具/规则数据；
- Collector `config.yaml`、`config-jiuwenclaw.yaml` 等 processors 片段；
- Studio 第二 ingest 通道的同源版本号；
- canary 期望结果。

生成器需区分 Java regex 与 RE2，不把 lookaround 写入 Collector。

### G2. 覆盖面

- 4 类 PII：手机号、身份证、银行卡、密钥；
- 6 个 tool 同义键；
- `openjiuwen.*` 62 键三档归类；
- runtime-java 的 headers/query/path/body 嵌套值；
- Studio input/output/attributes；
- logs message/attributes/Redis 摘要。

反向断言同等重要：普通业务正文、订单号、时间戳等不应被整段替换。

---

## H. AI 洞察详细合同

### H1. EvidenceSnapshot

```text
InsightEvidenceSnapshot
  snapshot_id, generated_at, system_key
  catalog_version, mapping_manifest_hash
  window, sample_count, sampling_state
  metric_evidence[]       # metric_id/value/status/source
  fact_evidence_refs[]    # trajectory/context/audit/business
  quality_flags[]         # clock skew/rejection/missing/low sample
```

### H2. 执行流

1. 规则读取 snapshot，输出结构化 finding；
2. policy gate 判断 evidence coverage、样本、时间窗、状态；
3. 仅合格 finding 的白名单字段进入 LLM；
4. LLM 输出严格 JSON：结论、证据引用、影响、建议动作、置信度；
5. 校验失败或 LLM 不可用，返回规则 finding；
6. `InsightAuditService` 记录规则、证据、模型与输出 hash，不记录秘密原文。

OpenJiuwen `agent-runtime/evaluation` 只作为模式参考；实现仍复用本仓 `InsightEvidenceService`、`InsightSnapshotService`、`MetricQueryPort`，不引入第二个洞察引擎。

---

## I. 施工任务与文件触点

| 任务 | 主要触点 | 产物 |
|---|---|---|
| I-0 BOM/manifest | 新增生成器与只读清单 | compatibility BOM、metric disposition |
| I-1 共享 T0 | `schema.sql`、semantic mapping、ingest/masking（以 `56` 为准） | 系统隔离与治理底座 |
| I-2 query correctness | `TraceQueryService`、`SessionMaterializer`/repositories、`LogQueryService`/repository、`GraphTopologyStore` | 五页面可正确复用 |
| I-3 OJ-PY | `adapters/openjiuwen-python`、SessionEvent/ReliableFact client | Python 高码全链 |
| I-4 OJ-JAVA | Java adapter/config/profile | develop trace + facts |
| I-5A OJ-LIFE | `observability-spi`、lifecycle source、terminal outcome、Outcome Profile | 公共生命周期/终态能力；finance/icbc 为首批验证 |
| I-5B external trace sink（可选） | Collector exporters、sink registry/projection/ledger/deep-link | Tempo/Langfuse 镜像，不改变本地权威查询 |
| I-6 OJ-STUDIO | `LowCodeTraceIngestService`（二期） | 低码 trace/metric/topology |
| I-7 AI insight | 既有 insight services + evidence ports | OpenJiuwen 证据切片 |
| I-8 UI | 现有 pages/components 的状态与过滤最小补充 | 不改信息架构 |

前端重点触点：`DashboardPage.jsx`、`MetricsMonitorPage.jsx`、`SessionViewerPage.jsx`、`SessionReplay.jsx`、`TraceDetailDrawer.jsx`/`tvdModel.js`、`LogViewerPage.jsx`、`AIInsightsPage.jsx`。原则是消费归一合同，不解析 OpenJiuwen 原始键。

---

## J. 错误、状态与可观测性

| reason code | 含义 | 状态 |
|---|---|---|
| `UNSUPPORTED_SOURCE_VERSION` | BOM 不支持 | `QUARANTINED` |
| `CONFLICTING_SESSION_ALIAS` | 多会话键冲突 | `REJECTED` |
| `UNMAPPED_INSTRUMENT` | 无目录处置 | `WAITING_SOURCE`/台账 |
| `SEMANTIC_MISMATCH` | 类型/单位/语义错误 | `REJECTED` |
| `CHANNEL_NOT_BUILT` | 上游有能力但我方通道未建 | `NOT_IMPLEMENTED` |
| `UPSTREAM_SIGNAL_ABSENT` | 上游确无信号 | `WAITING_SOURCE` |
| `SOURCE_SCHEMA_DRIFT` | Studio/事件 schema 变化 | `QUARANTINED` |
| `CLOCK_SKEW_*` | 时间异常 | 原值保留、聚合剔除并可见 |
| `EXTERNAL_SINK_DEGRADED` | 第三方 sink 超时/熔断/积压 | 本地继续；外部 Provider 显示降级 |
| `EXTERNAL_SINK_SCHEMA_MISMATCH` | sink projection/version 不兼容 | 停该 sink、保留投递台账；不得回退猜字段 |

adapter 自身指标至少包含摄入/拒收/重试/游标延迟/manifest hash/schema drift，但不得占用 96 条业务目录 ID。

---

## K. 迁移、回滚与兼容

1. 先部署只读 BOM/manifest 校验，不改变数据流；
2. 影子接入，比较 upstream e2e 清单与我方入库/查询；
3. query correctness 修正以 feature flag 灰度；
4. 可靠事实双写仅限迁移窗口，对账后单写，禁止长期双真值；
5. adapter/profile 可独立回滚；表结构变化遵循 `56` 的前置检查；
6. external sink 先关闭再回滚 projection/config；关闭后 Collector 不再外发，本地权威摄入和已入库数据不受影响；
7. 回滚不删除已入库数据，能力状态转为 `DEGRADED` 并保留 evidence。

---

## L. RED → GREEN 验证顺序

1. 先写 BOM/profile/manifest 失败测试；
2. 再写系统与复合会话串数反例；
3. 再写 trace kind/list/topology 与日志过滤失败测试；
4. 每条 adapter 先用固定 fixture 验 canonical 输出；
5. 再跑后端集成、前端契约和真实浏览器 E2E；
6. 再跑公共 lifecycle/terminal 的第二实现 fixture，证明公共模块未绑定 finance/icbc；
7. 若启用 external sink，跑关闭、fan-out、脱敏、故障隔离、projection 漂移与深链测试；
8. 最后跑双系统并存、采样与故障恢复；
9. Studio 用例只在二期执行，一期逐条标 `未执行/范围外`，不得计通过。

完成口径：专项 92 条/15 组用例中当期纳入范围的 P0 全绿、共享 T0 P0 全绿、真实页面证据和对账产物齐全；未选 external sink 时 OJ-SINK 逐条记 `未执行-可选能力未启用`，不得计通过。合成 OTLP/fixture E2E 只证明本地摄入与既有页面呈现，不替代 Jiuwen Python/Java 运行时、业务终态可靠事实、133 条共享 T0 或完整专项验收。命令无输出不算通过，必须记录 exit code 与报告路径。

---

## M. 问题处理及跟踪记录

| ID | 问题 | 处理 | 状态 |
|---|---|---|---|
| OJD-1 | `56 §A2` 查询列写成不存在的 `obs_system.system_code` | 订正为 `obs_system.upstream_system_code` | 本批修文档 |
| OJD-2 | `56 §B7` 列 6 键却残留“5 路/含全部 5 路” | 全部按 6 路，测试一键一例 | 本批修文档 |
| OJD-3 | `56 §H` 表头与分隔行错位 | 调整 Markdown 表 | 本批修文档 |
| OJD-4 | `00` 标题写七条，实际 I-1~I-8 | 改为八条 | 本批修文档 |
| OJD-5 | 旧 openJiuwen 99 条用例只覆盖早期 Python 迁移 | 新 92 条/15 组七仓专项套件取代其现行验收地位；旧件留档 | 本批更新索引 |
| OJD-6 | 当前生产代码存在大量在途改动 | 本批仅改文档；施工时按独立任务与基线处理 | 挂账 |
| OJD-7 | 原 OJ-FIN 把公共能力写成 finance Rail + icbc SSE 专用组合 | 拆为 LifecycleSourceAdapter、TerminalOutcomeAdapter、OutcomeProfile；两应用降为首批 Profile | 2026-09-27 主人确认 |
| OJD-8 | 原方案只写 Langfuse/Tempo 不作真值，未定义并行接入 | 增可选 fan-out sink、版本化 projection、独立故障域、健康/深链；联邦查询另立专项 | 2026-09-27 主人确认 |
| OJD-9 | `BankObsContract` 的未知生命周期事件默认映射为 `TURN_COMPLETED`，可能伪造成功 | 未知/空事件改为显式 `ValueError`；Rail 边界仍隔离该异常；新增合同测试 | RED 1 failed；修复后 Python 4/4 通过 |
| OJD-10 | `70 §2.5 B2` 文案统计与 21 行表格矛盾，且 profile 的 R-15/R-16 状态已施工 | 订正取证初态为 9 映射/7 正确/2 错配/12 未映射；实施后 8 正确/0 错配/13 未映射；新增逐项 JSON disposition 与测试 | 后端对账 2/2 通过；目录待裁决项仍未伪装成可用 |
| OJD-11 | 公共 Lifecycle/Terminal 类型只停留在架构图，无法被第二种 source/profile 编译验证 | 新增 framework-neutral SPI、精确 domain/schema profile registry、第二组 callback+MQ/receipt fixture | 定向后端 5/5 通过；真实 finance/icbc adapters 与持久化 publisher 仍待施工 |
| OJD-12 | 首次 Maven 全量编译遇到 `SecuritySessionService` 把 `AuthUser` 传给 `CurrentUserPrincipal` 审计 API；测试空值调用另有重载歧义 | 调用处统一投影 principal，删除无生产调用且造成歧义的旧 overload，补 actor-id 审计断言 | 定向集成 1/1 通过；之后全量后端 574/574 通过 |
| OJD-13 | 既有 E2E 的指标聚合文案与侧栏 landmark 断言已落后于当前 UI | 按真实页面语义改为接受治理后的窗口聚合标签，并定位实际 `<aside>` landmark | Chromium 核心集成 34 条中通过 29、跳过 5、失败 0 |
| OJD-14 | 计划原 OJ-E2E 用例未覆盖“合成 OTLP→三种 Trace 视图”与“生命周期事件→会话回放”首批垂直切片 | 新增 OJ-E2E-07/08，保留不宣称真实 Jiuwen runtime 的边界；总量更新为 92/15（P0 62/P1 30） | 两条浏览器用例通过；报告见 `docs/tests/observability/openJiuwen七仓AI业务可观测整合-测试报告-0927.md` |
| OJD-15 | 测试状态需区分本地自动化通过与上游运行时/样本门未完成 | 汇总 backend 579/579、frontend 663/663、safe Python 28/28、Chromium 29 pass/5 skip；root pytest 中断及 REL-001/018 `NO_DATA` 不计通过 | 首批切片报告已出；全计划仍进行中 |
| OJD-16 | `bank_obs` 仅在测试目录，不能构建 wheel；provider adapter 未实现 SDK 抽象 `initialize`，也未被 `ExtensionLoader` 注册 | 提升为 `adapters/openjiuwen-python` 安装包，提供 `extension.yaml` / `extension.py`，provider 委托标准 OTLP providers；启用时校验三信号/全采样/内容策略，并额外检查原始 `OTEL_SAMPLE_RATE`，防止上游把非法值静默回退为默认值；不修改 JiuwenSwarm 仓 | 本地 `uv` 28/28；JiuwenSwarm `.venv` 中 ExtensionLoader/provider 2/2、RailManager 文件合同 4/4、实际 `import_extension`+动态加载 1/1（临时目录）；真实业务流待接 |
