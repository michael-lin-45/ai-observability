# openJiuwen 七仓 AI 业务可观测整合总体设计

**副题**：契约中枢 + 遥测/可靠事实双平面 · 复用既有五大功能 · 采集侧优先适配

| 项 | 值 |
|---|---|
| 文档类型 | 正式总体方案 Spec |
| 版本 | v1.9 |
| 编制日期 | 2026-09-28 |
| 状态 | **已获施工授权；Python Trace/Replay、Java develop Trace list/detail 与 Java Runtime `.16` 同业务 Trace + SessionEvent Replay 均有本地证据；Runtime `.16` 服务请求返回 200，同一 session 的 Trace（4 spans）和 Replay 各 1 条，树/瀑布可见，SQLite outbox SENT。Runtime handler 通过 opt-in 精确类装饰保持同一 Agent，自定义子类不包裹。source system 尚未登记、身份 unknown；Run View 仍无 graph definition，不代表金融 receipt；可靠事件重试/重启单测及 Studio H2 reader/projector 合同有证据；92 条专项与共享 T0 133 条仍未逐案准出** |
| 事实基线 | `70-openJiuwen可观测取证总集-0927.md` |
| 效果裁决 | `60-四核心功能跨框架落地可行性-总体设计-0922.md` v1.3 |
| 共享底座 | `55`（总体）+ `56`（详设）+ T0 133 条/16 组用例 |
| 配套详设 | `72-openJiuwen七仓AI业务可观测整合-开发详细设计-0927.md` |

> 本文整合并上修 `51`/`52`/`59`。三份旧文档继续保留为 Python 高码路线的历史设计与证据索引；从本文件登记后，**OpenJiuwen 七仓的范围、目标架构、能力归属、分期和验收以本文为准**。具体代码落点以 `72` 为准；共享 T0 契约仍以 `55`/`56` 为准，不在本文复制第二份 schema 真值。

> **施工进度注（2026-09-28，v1.7）**：指标 profile/disposition、Python 可安装适配包、公共 Lifecycle/Terminal SPI 与 durable outbox、Studio Phase-2 H2 reader/projector 合同均有本地测试证据。`agent-core-java@develop` 0.1.17 Workflow 经隔离 Collector 写入当前平台 JAR，按 `session.id` 查询到 1 条 Trace；浏览器列表与详情均显示 129ms，4-span 结构树及 `component.tool` 瀑布可见。Trace 候选与 governed semantic-kind 对齐；缺 HTTP/L0 根时列表耗时回退到通用 parentless root，当前完整 backend 644/644。这个 core Workflow harness 没有发布 lifecycle `SessionEvent`，因此 Java 会话回放列表为 0；没有 graph definition，运行视图显示“无图定义”且不从 span 顺序推断动态图。该 harness 不代表 `agent-runtime-java` 锁定的 0.1.16 业务服务 E2E（后者仅 compile/test-compile），也不是真实银行交易。Finance Rail/SSE 真实终态、Studio 生产 DB/查询接线、五页面同业务往返和 92/T0 逐案验收仍未完成。

> **施工进度注（2026-09-28，v1.9）**：Java Runtime `.1.3` 按其 POM 锁定的 Core `.16` 源码构建并启动 concurrency demo；同一真实业务请求经 HTTP 成功，Collector→当前平台 JAR Trace 查询与 SessionEvent Replay API/UI 均各 1 条。Trace 4 spans 的结构树与瀑布保留；SQLite outbox 事件 SENT，未保存 prompt/response。`agent-solution` 扩展依赖线对齐 Runtime `.1.3`/Core `.16` 后，扩展全量 367 tests（0 failure/error、5 skipped）与 package 通过；本地后端无排除全量 652/652。此前 Java develop Workflow harness 不发 SessionEvent 及无图定义的结论仍仅描述该 harness；当前 Runtime `.16` Run View 同样因没有 graph definition 显示“无图定义”，不从 span 顺序推断动态图。producer 的 system attribution/user/intent 仍 unknown，Agent turn 不等于金融 receipt。未修改 Jiuwen 上游前端；92 条专项、共享 T0 133 条、Finance Rail/SSE receipt 与 Studio 生产 DB/query/UI 仍未逐案或生产验收。

---

## 0. 决策摘要

1. **不重建观测台**：总览大屏、指标全景、会话列表/回放、链路结构树/瀑布图/动态路径图、日志查询和 AI 洞察继续使用现有前后端。
2. **主要适配放在被观测业务侧与 Collector/profile**：OpenJiuwen 负责产出运行语义；我方以扩展包、框架生命周期 source adapter、终态 outcome adapter、DB 读取器和语义 profile 接入。Rail 与 SSE 只是首批适配实现，不是公共合同本身。
3. **后端只做跨框架正确性所必需的共享修正**：系统隔离、语义 span kind、复合会话身份、日志过滤、拓扑读取、状态显式化；不新增第二套查询后端或第二套 UI。
4. **采用“双平面”**：OTLP 承载 traces/metrics/logs；可靠事实通道承载会话回放、业务结果、审计、评估、轨迹与上下文压缩事实。采样 trace 不能充当回放与审计真值。
5. **OpenJiuwen 不是一个 producer**：七仓及分支必须按 `producer_flavor + service_language + source_schema_version` 选适配器，禁止仅凭仓名或 `service.name` 猜。
6. **能力缺失按归属补齐**：框架通用且应标准化的 exporter/语义键/Studio 稳定 API 优先回馈 OpenJiuwen；跨系统治理、目录映射、可靠事实、掩码、查询与 UI 留在我方；银行业务指标由业务应用/Rail 产出。
7. **一期先高码、低码排二期**：Python 高码和 Java `develop` 可先接；公共 `Lifecycle Source + Terminal Outcome` SPI 先由 `finance` Rail 与 `icbc_shanghai` SSE/receipt 两个 Profile 验证；`agent-studio` 路线 A 技术可行但一期显示 `NOT_IMPLEMENTED`，不得显示 0。
8. **第三方仅作可选 Trace Sink**：Collector 可并行镜像到 Langfuse/Tempo；我方仍是指标、回放、业务/审计事实与产品查询的权威面。首期只做镜像、健康状态和深链，不做联邦查询，不让第三方故障阻断本地摄入。

---

## 1. 目标、范围与非目标

### 1.1 目标

- 在一个观测平台内并存手机银行现有系统与 OpenJiuwen 多种运行形态，数据不串租户、不混口径。
- 尽可能保留现有五大功能及链路三视图；缺能力时明确显示原因与责任方。
- 让新 OpenJiuwen 版本主要通过兼容清单、profile 和采集适配升级，而不是反复改页面与查询 API。
- 为下一期 LangChain/LangGraph 预留相同的 adapter、拓扑、可靠事实和状态模型。

### 1.2 本期范围

| 范围 | 内容 |
|---|---|
| 七仓 | `agent-core`、`agent-runtime`、`jiuwenswarm`、`agent-core-java`、`agent-runtime-java`、`agent-solution`、`agent-studio` |
| 运行形态 | Python 高码、Java `develop`、Java `finance` + `icbc_shanghai`、低码 Studio |
| 平台能力 | 总览、指标全景、会话回放、链路三视图、日志查询、AI 洞察证据输入 |
| 治理 | 系统隔离、语义映射、目录准入、PII 掩码、容量与失败台账、版本兼容清单 |

### 1.3 非目标

- 不把 `dev/enterprise_kub` 的旧代观测台直接并入当前产品；仅借鉴 detector、规则中心与部署模式。
- 不在本期重写前端信息架构，不更换本地权威存储；允许按开关把 Langfuse/Tempo 接成可选 Trace Sink，但不把它们作为平台真值，也不在首期建设联邦查询。
- 不把采样 trace 推导成可靠的业务成功、审计、评估或完整会话事实。
- 不在本文授权生产代码施工；代码阶段须主人另行确认。

---

## 2. 事实基线与兼容性门

### 2.1 证据四元组

任何“OpenJiuwen 支持某能力”的结论必须记录：

`repository @ branch/ref @ commit/version @ fetch/depth status`

浅克隆下 `merge-base` 为空不证明分支无共同祖先。每次开工前生成 Compatibility BOM；BOM 与 `70 §1` 不一致时先刷新取证，禁止直接施工。

### 2.2 七仓职责矩阵

| 仓/形态 | 当前可复用供给 | 关键缺口 | 本方案角色 |
|---|---|---|---|
| Python `agent-core` | 丰富 OTel trace、agent/llm/tool/team 语义、轨迹 v2 | 不产 metrics | trace 源；轨迹可靠事实源 |
| `jiuwenswarm` | 21 个 metrics、logs、provider/rail 扩展 | 指标仅部分可映射；默认遥测关闭 | Python 高码装配与 metrics/logs 源 |
| `agent-runtime` | OTel 审计日志、字段字典、evaluation 范式 | 不是通用业务指标源 | 审计与 AI 洞察参考实现 |
| `agent-core-java@develop` | 完整 trace OTel 扩展、工作流语义 | 不产业务 metrics；会话键/内容键与 Python 分叉 | Java trace 源 |
| `agent-solution` | Spring 装配、治理、Micrometer 运维指标 | 运维指标不等于 AI 业务指标 | Java `develop` 装配层 |
| `agent-core-java@finance` + `agent-runtime-java@icbc_shanghai` | Rail 钩子、北向 SSE 含结果/错误/耗时、传播 | `finance` 无 OTel 层；runtime-java 不产遥测 | 公共 Lifecycle/Terminal SPI 的首批 source/outcome Profile，不形成应用专用公共合同 |
| `agent-studio` | DB 内节点 span、父子关系、source/loop、token、session | 零 OTel；正文仅截断未脱敏；无日志 | 二期 DB 转换路线 A |

### 2.3 不可沿用的旧数字

- “21 条全部可亮”不成立。
- 现有 profile 对 21 条供给仅 10 条有映射，其中 8 条语义正确、2 条错误、11 条未映射；实施前以生成的 disposition manifest 实测为准。
- `gen_ai.skill.token.usage → RUN-015` 与 `gen_ai.skill.error.count → AGT-018` 禁止使用。

---

## 3. 目标架构

```text
OpenJiuwen 业务应用/框架
  ├─ Python extension/provider/rail ─┐
  ├─ Java OTel extension            ├─ Plane A: OTLP traces/metrics/logs
  ├─ Lifecycle source adapter       ┤
  ├─ Terminal outcome adapter       ┤
  └─ Studio DB reader (Phase 2) ────┘
                     │
                     ├─ Collector + semantic profile + masking
                     │    ├─ local authority ingest
                     │    ├─ optional Tempo trace mirror
                     │    └─ optional Langfuse LLM trace mirror
                     │
                     ├─ Plane B: Reliable Facts
                     │    session / turn / business outcome / audit
                     │    evaluation / trajectory / context compaction
                     │
                     ▼
              Observability Contract Hub
       identity · mapping · catalog · admission · topology
                     │
        existing storage/query APIs (minimal corrections)
                     │
      existing Dashboard / Metrics / Replay / Trace / Logs / Insights
```

### 3.1 Plane A：遥测平面

- 传输标准为 OTLP；Collector 负责协议接入与无业务语义的通用处理。
- trace 允许按策略采样，但采样状态必须可见。
- metrics 只有在目录 ID、单位、instrument、temporality 和标签合同全部合法时才入治理口径。
- logs 必须携带系统身份与可关联键，并通过同一 PII 策略。

### 3.2 Plane B：可靠事实平面

- 通过 Outbox/Inbox 或等价可重放机制接收；至少一次投递、幂等消费、可隔离坏消息。
- 承载 SessionEvent、业务终态、审计、evaluation、trajectory v2、context window commit/compaction。
- 不受 trace sampling 影响；失败可补偿、可对账。
- 会话回放、业务指标分子分母、AI 洞察证据优先引用本平面。

### 3.3 Contract Hub

共享的 canonical envelope 至少包含：

| 类别 | 必填字段 |
|---|---|
| 身份 | `system_key`、`producer`、`producer_flavor`、`service_language` |
| 关联 | `trace_id`、`span_id`、`session_id`、`turn_id`、`graph_run_id`（按事实可空） |
| 来源 | `source_repo`、`source_schema`、`source_schema_version`、`observed_at` |
| 治理 | `mapping_profile`、`data_status`、`sampling_state`、`masking_policy_version` |

物理表字段以 `55/56/72` 为准；上表是跨入口逻辑合同，不要求一次性给所有旧表加列。

### 3.4 可选外部 Trace Sink

- 默认拓扑是 Collector fan-out：同一份已完成身份归一与 PII 治理的 trace 分别进入本地权威摄入、Tempo、Langfuse；可靠事实默认不外发。
- Tempo 只承担可选 trace 查询、TraceQL、服务图及基础设施关联；其 metrics-generator 产物属于 trace 派生运维信号，不自动进入我方 governed metric catalog。
- Langfuse 只承担可选 LLM observation/session/score/prompt 分析；使用版本化 OTLP projection，不能把本地 Langfuse v3 配置或某一版属性名硬编码成长期合同。
- 每个 sink 独立队列、重试、熔断、积压与 drop 指标；外部 sink 故障只令镜像状态 `DEGRADED`，不得回压或回滚本地权威摄入。
- 首期 UI 只展示 Provider、最后成功时间、采样/保留提示及外部深链；需要在本平台直接查 Tempo/Langfuse 时，另立 `TraceStoreQueryPort` 联邦查询专项。

---

## 4. 四条接入路线

| 路线 | 适用形态 | 采集手段 | 后端变化 |
|---|---|---|---|
| OJ-PY | Python 高码 | 本仓 `bank_obs` 扩展包 + `RailManager.import_extension` + 官方 provider | profile/identity/semantic kind 共享修正 |
| OJ-JAVA | Java `develop` | `agent-core-java` OTel 扩展 + `agent-solution` 装配；候选 `agent-solution` 扩展另提供默认关闭的 query/stream 终态 SessionEvent 源端 bridge | 会话/turn/token 去重与属性归一；SQLite outbox→HTTP 的本地 Replay 切片已验证；Agent turn 终态不等于业务交易 receipt，精确 Runtime .16 服务级仍待验证 |
| OJ-LIFE | 无原生 OTel 或业务终态不在 trace 中的运行形态；首批为 `finance` + `icbc_shanghai` | `LifecycleSourceAdapter` + `TerminalOutcomeAdapter`；首批实现为 AgentRail 与 SSE/receipt Profile | 公共合同复用；应用只注册 source/outcome Profile，不把业务 DTO 引入公共模块 |
| OJ-STUDIO | `agent-studio` | 二期 `LowCodeTraceIngestService` 按游标读两表 | 第二条 ingest；出口掩码、mode 闸门、拓扑投影 |

适配器选择键为 `(producer_flavor, service_language, source_schema_version)`；`service.name` 只参与系统识别的后级兜底，不可决定 schema 解析器。

### 4.1 Lifecycle Source + Terminal Outcome 公共合同

- `LifecycleEventPort` 接收框架生命周期事件：run/model/tool/agent handoff/retry 的 started、completed、failed、recovered、exhausted。
- `TerminalOutcomeResolver` 接收 SSE、WebSocket、MQ、轮询或 receipt 等终态载体，输出 `BUSINESS_ACCEPTED/SUCCEEDED/FAILED/CANCELLED/TIMEOUT/UNKNOWN_TERMINAL`。
- `ContextCarrierPort` 统一传播 `trace_id/session_id/turn_id/operation_id/attempt_id/event_id`；公共幂等与关联逻辑不由业务 Profile 各写一套。
- HTTP 200、SSE 正常关闭或卡片出现均不自动等于业务成功；由领域 Outcome Profile 基于最终业务 receipt/terminal payload 判定。
- 公共模块不得依赖 `finance`、`icbc_shanghai` DTO/Service/状态枚举；新增第二种 source 或 terminal 载体时，不修改 canonical contract 和本地查询 API。

---

## 5. 既有功能复用与差异

| 功能 | 可直接复用 | OpenJiuwen 差异/缺口 | 目标状态 |
|---|---|---|---|
| 总览大屏 | 13 主卡、19 目录 ID 的展示与查询 | 只有有证据的目录项可亮；当前确定项少 | 页面不改；manifest 驱动 `FRESH/WAITING_*/NOT_IMPLEMENTED` |
| 指标全景 | 目录、状态、Prom/SQL 查询、字典 | 21 个源指标需逐条 disposition；token/错误映射有错 | profile + 目录扩项流程，禁止语义强绑 |
| 会话列表/回放 | SessionEvent/Outbox/Inbox/回放 UI | 四套会话键；现实现有全局 `session_id` 冲突风险 | canonical alias + `(system_key, producer, session_id)` 复合身份 |
| 结构树 | 父子 span 树 | OpenJiuwen operation/kind 多样；Studio 来自 DB | 全部 span 保留，未知类型显式标识 |
| 瀑布图 | 既有布局和筛选 | 当前 kind 过滤会漏 agent/llm/tool/team | 归一 `semantic_span_kind` 后复用；不识别者只留结构树 |
| 动态路径图 | `graph_topology` + 运行路径呈现 | 高码未必给图定义；Studio 有 source/loop 可投影 | 真拓扑才显示；无定义显示 `WAITING_SOURCE`，禁用步骤链冒充 |
| 日志查询 | 列表/详情/关联跳转 | runtime 审计可接；Studio 无 OTel logs；现 user/session 过滤可能无效 | 修复过滤合同；Studio 日志保持 `WAITING_SOURCE` |
| AI 洞察 | 规则、证据快照、七 Tab 进行中 | 需跨系统/版本/采样质量；不能让 LLM 直接读原始秘密 | 规则先行、证据白名单、LLM 仅解释、失败退化为规则结果 |

### 5.1 链路三视图保留原则

- **结构树**：有父子关系即保留，不因 kind 未识别丢 span。
- **瀑布图**：必须有可信时间与语义 kind；负耗时/乱序原值保留并警示，不做假修正。
- **动态路径图**：必须同时区分“图定义”“本次实际经过节点/边”“推断边”。推断内容不得伪装为事实。
- 任何降级都返回 `capability_status + reason_code + evidence_ref`，前端沿用页面但显示解释性状态。

---

## 6. 指标治理与状态模型

### 6.1 Disposition manifest

每个上游 instrument 必须且只能落入一类：

1. `MAPPED_EXISTING`：语义、类型、单位与既有目录 ID 等价；
2. `CATALOG_EXTENSION_REQUIRED`：有价值但无合法目录落点；
3. `SOURCE_ONLY`：保留源信号，不进入产品指标；
4. `REJECTED_SEMANTIC_MISMATCH`：旧映射错误或语义不完整；
5. `WAITING_SOURCE`：上游未供给；
6. `NOT_IMPLEMENTED`：上游已有，接入通道未建。

manifest 由源清单与目录生成，profile 只能引用已登记目录 ID；未知 ID 启动失败。禁止以 0、空值或 `TBD__*` 绕过。

### 6.2 记录方纪律

- 同一逻辑量只允许一个 authoritative recorder；Java usage 双写须去重。
- token、cost、duration 不因字段名相似而互相映射。
- 秒到毫秒只转换一次；依据 instrument unit 与 source family，不依据展示名猜。
- 运维 Micrometer 指标与 AI 业务指标分命名空间、分目录、分面板。

---

## 7. 会话、业务事实与 AI 洞察

### 7.1 会话身份

OpenJiuwen 已出现 `openjiuwen.session.id`、`openjiuwen.session_id`、`session.id`、HTTP `conversation_id`。入口先映射为 canonical `session_id`，但持久化与查询身份必须包含 `system_key + producer`。Studio `studio-trace-v1` 只从 `trace_summary.inputs` JSON 对象的 `conversation_id` 解析；上游无独立 `trace_summary.session_id` 列，缺失/非文本值不建立会话关联。原始键名保留为 provenance，不作为全局唯一键；禁止从 `trace_id`、`business_id` 等值推断。

### 7.2 轨迹与上下文

`agent-core` trajectory v2 的 `sequence/epoch/event_id/recorded_at` 以及 context window commit/compaction 因果链进入可靠事实平面，可用于：

- 回放中解释“为什么本轮上下文不同”；
- AI 洞察分析压缩频率、上下文丢弃与错误/重试相关性；
- 审计某次回答实际可见的上下文版本。

### 7.3 AI 洞察合同

1. 规则引擎先产生 finding、趋势和证据引用；
2. LLM 只收到白名单字段、聚合值和脱敏证据；
3. 输出严格 schema，记录输入证据版本与规则版本；
4. LLM 不可用时返回纯规则结果，不影响观测主链；
5. 洞察只读，不回写业务配置或执行动作；
6. 低样本、采样、缺目录、时钟异常和待接入状态必须作为置信度门。

---

## 8. 能力应补在谁侧

| 缺口 | 首选归属 | 理由 |
|---|---|---|
| 标准 OTLP exporter、统一 semconv、明确 schema/version | OpenJiuwen 上游 | 框架级通用能力，所有接入方受益 |
| Python/Java 会话键与 token 键收敛 | OpenJiuwen 上游渐进双写；我方长期兼容 | 源头收敛降低生态成本，但不能等待上游才上线 |
| Studio 稳定导出 API/CDC、日志信号 | OpenJiuwen 上游 | 我方直读表是可行兜底，不应成为永久私有耦合 |
| 银行业务成功/失败、交易终态、业务维度 | 业务应用/AgentRail | 框架无法替业务定义真值 |
| 多系统隔离、目录准入、mapping profile、拒收台账 | 我方平台 | 属跨框架治理核心竞争力 |
| 可靠事实、回放、审计/evaluation 证据持久化 | 我方平台 | 需要统一耐久性、权限、留存与查询 |
| PII 策略、查询 RBAC、UI 状态 | 我方平台 | 客户策略与平台责任，不能委托框架默认值 |
| `dev/enterprise_kub` detector/规则中心 | 借鉴后本地产品化；可择机共建 | 旧分支非当前主线，不能直接作为依赖 |
| Lifecycle/Terminal canonical contract、幂等与关联 | 我方中立契约层 | 同时服务 OpenJiuwen、后续 LangChain/LangGraph 与其他业务，不归某个应用所有 |
| Rail、SSE、WebSocket、MQ 等框架/传输适配 | 对应框架或应用侧 adapter；通用实现可回馈上游 | source/outcome 适配可替换，不能反向污染 canonical contract |
| Tempo/Langfuse sink 配置、脱敏、投递健康与深链 | 我方平台/Collector | 属客户侧外发治理与产品体验；第三方不承接本地可靠事实真值 |

原则：**上游补“可移植信号”，本地补“跨系统治理与产品能力”，业务侧补“业务真值”。**

---

## 9. 必要的本地最小改动

以下不是可选“优化”，而是正确复用现有页面的 P0 前提：

| # | 最小改动 | 不改的后果 |
|---|---|---|
| L-1 | Trace 列表候选枚举、详情语义 kind 与瀑布按同一 governed canonical classifier；候选 SQL 只预筛、不依赖旧 operation 前缀或私有 invoke ID | OpenJiuwen Trace 入库但列表看不见，或列表/详情对业务跨度与时长给出不同结果 |
| L-2 | 会话物化/查询使用复合身份 | 不同系统同 session ID 串会话 |
| L-3 | 日志 `userId/sessionId` 过滤真正落查询 | 页面看似可筛，实际越界或误查 |
| L-4 | Trace 查询读取 `graph_topology` | 已采拓扑无法进入动态路径图 |
| L-5 | trace/session/log API 补齐 `systemKey` 一致行为 | 指标隔离、其他功能仍串数 |
| L-6 | Collector 多文件掩码策略单源生成 | 配置漂移造成某入口泄露或过度脱敏 |
| L-7 | 可选 external trace sink registry、投递健康与深链解析 | Langfuse/Tempo 地址、凭据、版本和故障处理散落，外部故障可能污染本地主链 |

这些改动放在共享 contract hub/query 层，一次服务 OpenJiuwen 与下一期 LangChain/LangGraph，不写 `if (openjiuwen)` 页面分支。

---

## 10. 分期与出口门

| 阶段 | 内容 | 出口门 |
|---|---|---|
| G0 证据冻结 | 七仓 BOM、源 schema、21 指标 disposition | 四元组齐全；无浅克隆误证；manifest 可生成 |
| G1 共享 T0 | `55/56` 与 T0 用例 | P0 全绿；系统隔离、映射、掩码、拒收、时钟门通过 |
| G2 Python 高码 | OJ-PY、可靠会话/业务事实、审计日志 | 双端对账；五功能按状态矩阵可解释 |
| G3 Java develop | OJ-JAVA、键归一、usage 去重 | Python/Java 同语义查询结果一致 |
| G4 公共生命周期/终态能力 | OJ-LIFE；finance Rail 与 icbc SSE/receipt 为首批 Profile | 公共模块零业务 DTO 依赖；生命周期、终态与 receipt 对账一致；第二种 source/outcome fixture 无需修改公共合同 |
| G4b 可选 Trace Sink | Tempo/Langfuse 镜像、健康与深链 | 本地权威摄入不受外部故障影响；外发先脱敏；来源/采样/保留差异可见 |
| G5 低码二期 | OJ-STUDIO 路线 A | mode 闸门、第二通道脱敏、拓扑投影、游标幂等全绿 |
| G6 AI 洞察 | 规则/证据/LLM 解释层 | 无证据不下结论；LLM 失败可降级；全程只读 |

G0~G4 为一期建议范围；G5 维持已裁决的二期；G6 可在可靠事实与指标覆盖达到门槛后并行推进。

---

## 11. 验收词

| ID | 判据 |
|---|---|
| OJ-V1 | 七仓/分支能力结论均带四元组，Compatibility BOM 可复现 |
| OJ-V2 | 同一平台并存至少 Python 高码与 Java 路线，系统/会话/日志/指标零串数 |
| OJ-V3 | 五大既有页面无功能性重写，旧手机银行单系统回归无退化 |
| OJ-V4 | OpenJiuwen agent/llm/tool/team span 可在列表、结构树与瀑布按合同显示 |
| OJ-V5 | 动态路径图只展示真拓扑；无图定义或通道未建时状态与原因准确 |
| OJ-V6 | 21 指标逐条有 disposition，错误映射为 0，未知目录 ID 为 0 |
| OJ-V7 | 会话回放与业务终态来自可靠事实，不受 trace sampling 影响 |
| OJ-V8 | 日志查询的系统、用户、会话过滤有效且受 RBAC 约束 |
| OJ-V9 | PII 四类在所有入口与同义键无明文，普通正文不过度脱敏 |
| OJ-V10 | Studio 一期全部为 `NOT_IMPLEMENTED`；二期施工后 mode、掩码、游标、拓扑四门全过 |
| OJ-V11 | AI 洞察每条结论含目录 ID/窗口/样本/来源/规则版本/证据引用，缺证据则不生成业务结论 |
| OJ-V12 | 上游、本地、业务侧缺口均有唯一 owner、期次和验收证据，不以“框架支持 OTel”替代逐信号验收 |
| OJ-V13 | Lifecycle/Terminal 公共模块不依赖 `finance/icbc_shanghai` 类型；Rail+SSE 与第二套 source/outcome fixture 通过同一合同 |
| OJ-V14 | Langfuse/Tempo 只作可选 sink：关闭时零外部调用，故障时本地数据完整；外发前脱敏，UI 标来源/采样/保留并可深链 |

---

## 12. 风险与问题跟踪

| ID | 风险/问题 | 处理 |
|---|---|---|
| OJ-R1 | 六仓浅克隆导致版本/分支结论漂移 | G0 fetch/depth 记录 + BOM 门 |
| OJ-R2 | Java/Python schema 与会话键持续分叉 | flavor/version 选 profile；兼容矩阵回归 |
| OJ-R3 | 直读 Studio 表受 schema 演进影响 | 二期前 schema diff；优先推动稳定 API/CDC |
| OJ-R4 | trace 采样导致回放/业务统计不完整 | 双平面；可靠事实独立对账 |
| OJ-R5 | “页面能打开”被误判为能力完成 | OJ-V* + 专项用例按信号与语义验收 |
| OJ-R6 | 上游贡献周期不可控 | 本地兼容适配先交付，上游 PR 不作为一期阻塞 |
| OJ-R7 | `dev/enterprise_kub` 能力被误当当前主线 | 仅作参考；当前能力只按 BOM 中目标分支声明 |
| OJ-R8 | Langfuse OTel 属性与 API 随版本变化 | sink projection 带版本；兼容测试覆盖会话键等已知漂移，禁止复制 v3 配置作长期合同 |
| OJ-R9 | 外部 sink 的采样、延迟和保留与本地不同 | UI 显式来源/最后成功/采样/保留，不静默合并数量或把外部缺失判成本地缺失 |

---

## 13. 决策记录

| 决策 | 结论 | 状态 |
|---|---|---|
| OJ-DD-1 | 采用契约中枢 + 遥测/可靠事实双平面 | 已定案 |
| OJ-DD-2 | 保留现有五大页面与链路三视图，适配优先放采集侧 | 已定案 |
| OJ-DD-3 | 新建 `71/72` 统一七仓施工口径，`51/52/59` 降为历史专项 | 已定案 |
| OJ-DD-4 | 一期高码、二期 Studio 路线 A | 沿用既有裁决 |
| OJ-DD-5 | OpenJiuwen 能力按 producer flavor/version 选择，不按仓名猜 | 已定案 |
| OJ-DD-6 | 上游补可移植信号、本地补治理、业务侧补业务真值 | 已定案 |
| OJ-DD-7 | AI 洞察规则先行、证据白名单、LLM 只解释且只读 | 已定案 |
| OJ-DD-8 | Rail 与 SSE 拆为 Lifecycle Source / Terminal Outcome 两个公共 SPI；finance/icbc 仅为首批 Profile | 2026-09-27 主人确认 |
| OJ-DD-9 | Langfuse/Tempo 采用可选 fan-out sink；首期镜像+健康+深链，本地保持权威，联邦查询另立专项 | 2026-09-27 主人确认 |
