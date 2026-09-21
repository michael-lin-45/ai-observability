# 运行栈从 Spring AI 迁移到 openJiuwen：四段链路可行性、效果差异、任务规划与社区共建

日期：2026-09-21  
状态：待评审（本文只出规划，未动任何生产代码）  
🔴 **本文 §1 的核心卡点（"rail 装配硬编码，需一个小上游 PR"）与决策门 G1 已被 `dev-stable` 推翻**；另有 12 处事实变动。请以 `48-openJiuwen移植重估-dev-stable基线-0921.md` 为现行结论，本文为 `dev/enterprise_kub` 快照与分析框架来源（四段链路、三方案对照、效果差异清单仍复用）  
问题设定：**把当前被观测对象从 Spring AI（本仓 `mobile-ai-bank-demo`）换成 openJiuwen / JiuwenClaw**，观测台本身（中台 + Collector + Prometheus）保留。回答四问：四段链路可行性、落地效果差异、工作量与任务规划、面向未来的社区共建清单  
上游：`45-观测台跨行移植整合方案-v1-0921.md`（通用要求）、`46-openJiuwen可观测接入可行性与移植方案-0921.md`（对方侧事实基线，本文不复述其证据）  
本地源：`D:\GitHub\jiuwenswarm`（分支 `dev/enterprise_kub`，HEAD `ea98feca`）  
对 `46` 的两处修订：见 §3.1（F5 的解法改判）与 §5（工作量基线）

## 1. 本文的关键新证据：他们有两个官方扩展点

`46` 的评估把"不能改他们的源码"当默认约束（那是低码形态 C 的纪律）。读源后发现**这条约束对 openJiuwen 过严**：

| 扩展点 | 证据 | 能做什么 |
|---|---|---|
| **TelemetryProviderExtension** | `jiuwenclaw/extensions/registry.py:75` `register_telemetry_provider()`；`telemetry/provider.py:52-62` `init_providers()` **优先取注册扩展，否则回落默认**（`_build_extension_provider_bundle` 返回 None 才用 `build_default_providers`），返回 None 还有告警兜底 | 替换 TracerProvider/MeterProvider/LoggerProvider ⇒ **可插 processor**：事件级脱敏、标识符令牌化、resource 属性注入、时间性策略，全部在他们进程内完成 |
| **DeepAgentRail 钩子体系** | `from openjiuwen.harness.rails.base import DeepAgentRail`（`telemetry_rail.py:26`）；`TelemetryRail.priority=10`、`AuditRail.priority=20`；同仓已有 **7 个子类 rail 先例**：`AvatarPromptRail`、`DisabledToolsRail`、`ExtensionConfigDebugRail`、`ConcurrentSafeFileSystemRail`、`ConcurrentSafeTaskPlanningRail`、`JiuClawContextEngineeringRail`、`PermissionInterruptRail`；并有 `agent.add_rail(...)` 动态挂载（`skilldev/context.py:353`、`team/team_manager.py:418,462,474`） | 挂一个我们自己的 rail（priority=30），在 `before/after_invoke`、`before/after_model_call`、`before/after_tool_call` 上**无损写受治理属性并直推会话/业务事件** |

**唯一卡点**：rail 的装配点是硬编码的——`interface_deep.py:1884-1893` `_build_telemetry_rail()` 直接 `import TelemetryRail`，`registry.py` 里**有 telemetry provider 注册口，但没有 rail 注册口**。⇒ 注入自定义 rail 目前需要一个小改动（也正是 §6 建议上游化的第一条）。

**这一改变推翻了我 `46` 的一个处置判断**（见 §3.1）：F5 的最优解不在 Collector，而在他们进程内的 processor。

## 2. 四问的直接回答

| 问 | 答复 |
|---|---|
| 埋点/采集 → 传输 → 存储 → 呈现 整体可行性 | **传输段零风险**（标准 OTLP，他们默认打 4317，与我们 Collector receiver 同口）；**存储段可行但需先补三项容量/类型/令牌化改造**；**埋点段是本平台最不需要担心的**（4,265 行原生 semconv 埋点，核心指标命名级精确命中）；**呈现段是主要工作量**——缺 `intent`/`agent.layer`/拓扑，且我们的图运行视图对 ReAct 无源可渲。综合：**可行，属"写映射 + 挂扩展"，不属"重写埋点"** |
| 落地效果差异 | 分两条路：纯旁路 ≈ **85-95%**（对形态 A）；**带扩展 rail + processor ≈ 95-100%**，且省掉拉取式会话适配器。真正不可恢复的差异只有三项：受治理 Prompt 载荷库、意图/路由质量族、图拓扑视图（§4） |
| 工作量与规划 | **方案二（推荐）31-52 人日**，低于 `46` 方案一的 35-57，且可复制到任何 JiuwenClaw 部署。含一个**前置小 PR**（rail 注册口）——被拒则退化方案二′（fork 装配点），工作量不变但失去可复制性与上游同步能力（§5） |
| 面向未来 / 社区共建 | 对他们：**rail 注册口**、**事件级内容治理开关**、**图拓扑导出**、**时间性可配**、**会话/轮次显式标识**五项价值最高（§6）。对我们：**Outbox 持久投递、redaction policy 模式、指标目录治理、`WAITING_*` 不显示为 0** 是四件最适合提交/合入的（§7） |

## 3. 四段链路可行性

### 3.1 埋点 / 采集段 —— 判定：✅ 本项目最不需要担心的一段

`46` §3.1 已证：`gen_ai.client.token.usage`（Counter）+ `gen_ai.token.type`、`gen_ai.client.operation.duration`（Histogram）与我们 `resolveMetricId`、目录 `instrument: COUNTER` 三重精确吻合；HITL resume 已由 `_last_agent_span` 处理，不裂变。TTFT 的数据源（`gen_ai.first_token` 事件）**存在但当前取不出**——见 §8 对 `46` §4 的降级修订。

**本文改判一项**：`46` §6.2 主张在 Collector 用 `transform` 做事件级脱敏来解决 F5。这不是最优——数据已经离开应用边界才被处理，且与我们自己"脱敏在上报端"的既有设计原则相悖。

**新处置（推荐）**：用 §1 的 provider 扩展点，在他们进程内挂 **RedactingSpanProcessor**，在 export 前处理 `span.Events`（以及 attributes）。收益：
- F5 与 F6 一次性解决，且**不必把 `OTEL_LOG_MESSAGES` 关掉** ⇒ 保住 Trace 详情的内容可读性（那是我们管理台的卖点之一）；
- 脱敏位置与我们 `RedactingObservationHandler` 的既有语义一致，可用同一份 `redaction-policy-v1.yaml` 思路（DROP 默认 + 白名单）；
- Collector 侧只留轻量映射，不再是唯一脱敏执行点（消除了 `45` §11 里"低码只剩 Collector 单点"的脆弱性）。
- 若上游不接受我们带 processor 扩展，退化方案才是 Collector 侧 OTTL 处理 `span.Events`（能力存在但表达式更受限，且位置更靠后）。

### 3.2 传输段 —— 判定：✅ 标准协议，唯一硬约束保留

OTLP gRPC/HTTP 双 exporter 可用，per-signal endpoint 与 headers 可分设（可带我方 `OBS_INGEST_TOKEN`）。`46`/`45` 的架构约束不变：**外部数据只连 Collector 4317/4318，禁止直连 9090**（`OtlpV1Receiver` 只吃 JSON）。

**新增风险（`46` §5.3 的加重项）**：OTel Python SDK 的 `BatchSpanProcessor` / `PeriodicExportingMetricReader` 是**内存队列 + fire-and-forget**，进程崩溃或 Collector 长时间不可达即**永久丢数**。我们自己的会话链是事务 Outbox（落库 + claim/lock/retry/DEAD），**两条链可靠性不对等** ⇒ 会话事实齐全而 Trace/指标缺段的不对称现象会很难排查。处置见 §6 第 6 项与 §7 第 1 项。

### 3.3 存储段 —— 判定：🟡 三项必改，不阻塞开工

| # | 问题 | 证据 | 处置 |
|---|---|---|---|
| S1 | `spans.attributes VARCHAR(4096)` 要同时装 attributes 与 `otel.events`；他们单条 `tool.arguments` 就截到 4096 | `OtlpParserService.java:503`、`:623-637`；`schema.sql:67-81` | events 拆独立列/表或外置 PayloadStore，并做真实溢出回归 |
| S2 | 聚合时间性：他们 CUMULATIVE，我们刻意 delta（注释说明是防"未变化的累积快照刷新新鲜度"） | `provider.py:31-33` ↔ `application.yml:31-36` | **按来源分流**优先（`service.name` 判定），比全局归一稳；同时把 `FRESH/STALE` 判定改"值变化 + 时间戳"双条件 |
| S3 | 他们导出裸 `jiuwenclaw.{user,group,bot}.id`、`session.id`，我们契约是 `.token` | `attributes.py` ↔ `redaction-policy-v1.yaml`、`RedactionService.stableToken()` | 在 §3.1 的 processor 内令牌化（比我们自研 `stableToken` 同族算法），**不要留到 Collector**，否则与 `45` §11 的上报端原则再次背离 |

### 3.4 呈现段 —— 判定：🔴 主要工作量与真实天花板都在这里

| 视图 | 判定 | 说明 |
|---|---|---|
| Trace 列表 / 瀑布 / Span 树 / 类型徽标 | ✅ | 配别名即可（`gen_ai.span.type`→`ai.span.kind` 等，`46` §3.2） |
| 会话回放 | ✅ **方案二下升级为实时** | 由我们的 rail 直推 `SessionEvent`，不再走拉取；`session.state(.reason)`/`stuck`/`iteration` 语义可映射到我们的轮次与 `WAITING_*` |
| **图运行视图**（GraphRunView / 节点拓扑） | 🔴 **结构性不可得** | 他们是 ReAct 循环，无 `graph.definition`/`graph.node.id`。不硬造假拓扑，降级为 waterfall + iteration 序列，并在字典登记为 `NOT_IMPLEMENTED` |
| Token 成本 / 模型耗时 / 调用次数 | ✅ | 命名级命中（`46` §3.1） |
| 满意度 / 回答呈现 / 转化漏斗 | 🔴 需外部源 | 他们无反馈事实、无前端事件；JiuwenClaw 的 evolution 是**业务机制**（据反馈自动调技能），不是可观测事实，不可等同。走渠道/网关或应用侧自埋，否则 `WAITING_SOURCE` |
| 告警 / SLO | 🟡 阈值需重建 | 他们无任何告警概念；我们用目录阈值重配，并把他们的 `session.stuck`、`queue.depth` 纳入新告警项（§7.4 反向输入） |
| AI 洞察 | 🟡 随指标覆盖 | 洞察规则引用的 ID 命中即可用 |
| 指标字典 | ✅ 但要新增平台维度 | 见 §4 末段 |

## 4. 落地效果差异

### 4.1 两个方案

| | 方案一：纯旁路 | **方案二：带扩展（推荐）** | 方案二′：扩展 fork |
|---|---|---|---|
| 做法 | 只配 Collector + 拉取适配 | 进程内 RedactingProcessor + `GovernedAttributesRail` + 字典目录 | 同方案二，但 rail 装配点靠 fork 他们的 `interface_deep.py` |
| 需不需要碰他们代码 | 不需要 | provider 走官方注册口；rail 需**一个小上游 PR（加注册口）** | fork 一处装配逻辑 |
| `ai.metric.id` | 无（注入命中率待测） | **有，无损** | 同方案二 |
| 会话链 | 拉取适配器（分钟级） | **实时推 `SessionEvent`** | 同方案二 |
| 脱敏 | 只能 Collector 事后 | **上报前** | 上报前 |
| 保真度（对形态 A） | 82-93%（含 TTFT 需另建 events 读取路径 +2-4 人日） | **95-100%**（rail 直接落属性，无需 events 解析） | 95-100% |
| 多环境复制成本 | 每环境重调映射 | 目录 + 扩展包版本化部署 | 每次升级要 rebase fork |
| 人日 | 35-57（`46` §6.8）+ 2-4 | **31-52** | 31-52 + 每升级 2-4 |

### 4.2 能力项差异表（迁移的真实损失，两方案均适用除标记者）

| 能力（Spring AI 栈下我们有） | 迁移后 | 差异性质 / 处置 |
|---|---|---|
| 请求入口 traceId、端到端首字耗时 | ✅ 等价 | 仅改采集来源 |
| Token 输入/输出总量 | ✅ **更准** | 他们用真实 `usage_metadata` + cache/reasoning 明细；`gen_ai.usage.estimated` 让"估算 vs 实测"首次成为显式可标 |
| 模型调用耗时分布 / P95 | ✅ 等价（HISTOGRAM 同型） | — |
| TTFT | 🟡 **需先建读取路径** | 数据源是他们埋的 `gen_ai.first_token` 事件，但 `otel.events` 全仓只写不读（§8）。方案二由 rail 把时间戳落成 `llm.first_token_time` 属性即通；方案一则需新增 events 解析（+2-4 人日，未计入 `46` §6.8） |
| Prompt/Completion 内容（受治理载荷） | 🟡 **形态变化**：从 `EncryptedPayloadStore` 密文 + 授权 + 访问审计，退化为**明文 span 事件** | 🔴 **最大合规损失项**。三条路：①processor 丢弃；②改写进我们 PayloadStore 并只留引用（**推荐**，复用 `payload/` 239 行，恢复"载荷与观测分离"）；③接受明文入库。①②需方案二的扩展点 |
| L0/L1/L2 三层分层视图 | 🟡 重定义 | 新 `layer` = 入口 / LLM / 工具；`45` §8.1 的配置化在此兑现。`46` §3.3 的名称映射是错的（与他们的 `gen_ai.span.type` 冲突），已作废 |
| 意图路由质量族（QLT 命中/兜底/LLM 兜底率） | 🔴 **不可得** | ReAct 无枚举 intent；只能拿 `gen_ai.decision.*`（工具 vs 回答二元）做弱代理，且**必须在字典里另立口径 ID**，不与 QLT 族混用 |
| 图拓扑 / 节点视图 | 🔴 **不可得** | 无图定义；`NOT_IMPLEMENTED` |
| 满意度、回答呈现、转人工率 | 🔴 需外部源 | 无原生事实；渠道/网关/自埋 |
| 转化漏斗（BUS 族） | 🟡 可保 | 需业务终态回传，JiuwenClaw 不产，靠网关或应用自埋 |
| 多轮挂起 WAITING_* | ✅ **更好** | 映射 `session.state` + `stuck_age_ms`，首次把"卡了多久"量化 |
| RAG 检索质量族 | 🟡 取决于是否用他们的 RAG | `rag.*` 非他们遥测的一部分；未用即 `WAITING_SOURCE` |
| 会话回放 | ✅ **方案二等价、方案一延迟** | 见 §4.1 |
| 告警 / 洞察 / 字典 / RBAC / 目录治理 | ✅ **不受损** | 中台侧能力，与采集源无关 |

### 4.3 净效应一句话

**迁移会拿到更好的模型与 Token 观测、更好的会话状态量化、以及一套我们原本没有的安全审计能力；会付出意图质量、图拓扑、以及（若不处理）载荷治理三样。** 观测台本身不动是成立的，前提是 §3.3 的三项改造先落。

## 5. 移植任务规划（方案二）

| # | 任务 | 产出 / 落点 | 人日 |
|---|---|---|---|
| T0 | PoC 校准（`45` §12 P1/P2/P4/P5/P6）+ `46` §4 百分比转确证值 | 结论回写 `46`/`47` | 2-3 |
| T1 | **上游 PR-A：rail 注册口**（`_build_*_rail` 硬编码 → registry/config 驱动），带回归用例；沿用其 `ConcurrentSafe*Rail` 子类化先例 | `extensions/registry.py` + `interface_deep.py` | 2-4（+评审等待） |
| T2 | `GovernedAttributesRail(priority=30)`：无损写 `ai.metric.id`/`ai.span.kind`/`agent.layer`/`intent` 弱代理 + 实时推 `SessionEvent` | 新 `agent-observability-jiuwen` Python 包（**非埋点重写**，估 400-700 行 vs 他们埋点 4,265 行） | 8-12 |
| T3 | `RedactingSpanProcessor` via provider extension：F5/F6 事件级脱敏 + 载荷→PayloadStore + `.token` 令牌化（S3） | 同包，复用 `payload/` 与 policy 文件（620 行基线） | 6-9 |
| T4 | Collector `config-jiuwenclaw.yaml` 薄化：别名 + `service.name` 真值（撤 `upsert demo`，F4）+ **白名单补 `gen_ai.*` 非内容键** | `observability/otel-collector/` | 3-5 |
| T5 | 存储段 S1/S2：events 拆列 + 按来源时间性 + 新鲜度双条件；溢出与 STALE 负向用例 | `OtlpParserService` / `SchemaInitializer` / 查询层 | 6-9 |
| T6 | 视图适配：layer 配置化落地、图视图降级标注、`session.state`↔`WAITING_*` 映射 | 中台 + 前端 | 4-6 |
| T7 | 字典与告警：登记可派生/不可得（含作废 `46` §3.3 错误映射）、`agent.platform` 维度、新告警项（`session.stuck`/`queue.depth`/token 增速） | 目录 + 告警规则 | 5-8 |
| T8 | 双台对账验收：他们 Tempo/Loki vs 我们中台的 trace 数与 Token 总量一致性 + 全链路脱敏取证 | `docs/tests/` 报告 | 4-6 |
| | **合计** | | **约 40-62** |
| | **其中 T2+T3 并行压缩后（T1 被纳管）** | | **约 31-52** |
| | 方案二′ fork 兜底 | 总量不变，每升级 +2-4 rebase | — |

关键路径：**T0 → T1 → T2/T3 → T5 → T8**。T4 与 T6 可并行。

**建议插一个决策门 G1（T1 之后）**：若上游接受 rail 注册口，继续方案二；若明确不接受，改走方案二′（fork）并同步把 `45` §13 的形态 A 基线重算——因为届时"可复制性"这一核心卖点要打折，需与你重新确认范围。

**迁移顺序建议**（避免双栈期串味）：
1. 先 T4（撤 `upsert demo`）与 T5-S2（按来源时间性），否则 Spring AI 与 JiuwenClaw 同时上报即 R18/F4 立刻发生；
2. 再灰度一个 JiuwenClaw 实例双写对账，用他们的 Tempo/Loki 与我们中台互相核验（现成两套系统，是最省力的正确性证据来源）；
3. 稳定后再下 Spring AI 侧对应 agent。

## 6. 建议他们补齐 / 增强的能力（按价值排序，每条都指到源码位置）

1. **rail 装配注册口**（最高）：`interface_deep.py:1884-1907` 的 `_build_telemetry_rail()` / `_build_audit_rail()` 是硬编码 import，而同仓已有 7 个 rail 子类与 `add_rail()` 用法 ⇒ 缺的只是注册表。补上后第三方治理埋点无需 fork，**直接决定我们能否复制部署**。也是 §7 第 1 项的载体。
2. **内容采集分级 + 事件/属性统一治理**：`config.py:40` `log_messages: bool = True` 是全局二值开关，且内容写进 `span.add_event(...)`（`telemetry_rail.py:655,704,772-779`）。建议改 `none / masked / hashed / full` 分级，并与上游 GenAI 语义"内容放 attributes"的取向一致；**若内容统一落 attributes，我们的 attributes 级脱敏链可直接复用，F5 就不再需要他们侧任何改动**（这是"他们改一行、我们省一个 processor"的典型）。
3. **图拓扑导出**：他们多 agent/team 有真实结构（`agent/team/team_manager.py` 的 `add_rail`、`tools/subagent_executor/executor.py:901` 的 `rails=`、`jiuwenclaw.agent.parent`）。导出稳定拓扑即可解锁我们的图运行视图、节点视图与场景码对照——**这是打开我们最强呈现能力的钥匙，对他们社区的 Agent 调试也刚需**。
4. **聚合时间性可配 + 与 Prometheus 的命名/类型约定写进文档**：`provider.py:31-33` 硬编 CUMULATIVE，前端 `TokenUsageTab` 又硬编 `gen_ai_client_token_usage_total` 查询（`observability_design.md` §3.1.2）。建议可配并在文档明确 Counter/Histogram 归属，便于第三方接入方避免"同名不同型丢桶"（`45` §10.2）。
5. **会话/轮次显式标识与终态枚举**：`gen_ai.conversation.id` + `session.state(.reason)` 已有，但缺稳定的 turn id。补上可与 `WAITING_*` 精确对齐，省掉推导（我们靠 `iteration`+时间窗反推）。
6. **OTLP 本地持久化队列 / 失败可观测**：`BatchSpanProcessor` + `PeriodicExportingMetricReader` 是内存队列，进程崩溃或 Collector 长时不可达即永久丢数。**这是他们最该抄我们的一处**，见 §7 第 1 项。
7. **`intent`/路由语义一等公民**：若 supervisor/team 路由能输出稳定枚举 intent，我们 QLT 族从"不可得"变"可派生"（LangGraph 的 `Command(goto=)` 已是先例）。
8. **反馈事实 API**：他们有 evolution（据不满调整技能），但没有结构化的 like/dislike 事实接口。暴露后满意度族可直接点亮。
9. **业务事件钩子位**：`after_invoke` 旁加一个可配置的"业务事件出站"（等价 Dify 画布 HTTP 节点），漏斗类指标就不必靠网关补采。
10. **审计规则来源版本化**：现在规则在 `audit_rules` 表 + Web CRUD 热加载（`§2.5`，设计很好）。银行需走 Git/审批 ⇒ 建议同时支持从版本化文件或配置中心加载，CRUD 仍可保留。

## 7. 我们适合提交 / 合入社区的清单

判据：**他们的真实缺口 + 我们已验证过（付过学费）+ 能剥离本行业务口径**。

| # | 我们的资产 | 为什么他们缺 | 形式 | 体量参考 |
|---|---|---|---|---|
| 1 | **事务 Outbox + 可靠投递**（`app/observability/session/`）：落库、sequence、claim/lock、retry、**DEAD + quarantine**、按 fingerprint 幂等 | 他们是内存 Batch 导出，崩溃即丢；审计链也无重放。**这是最高价值贡献** | 新 PR：`PersistentSpanExporter` / 可插 exporter，或先做 `TelemetryProviderExtension` 参考实现 | 967 行 Java 参考；Python 重写约 400-600 行 |
| 2 | **上报端脱敏 policy 模式**（`security/` + `payload/` 620 行）：DROP 默认 + 白名单、`.*account\|card\|phone\|id_card.*` deny、掩码（LAST_FOUR / FIRST_THREE_LAST_FOUR）、**`stableToken()` 伪名化**、载荷与观测分离（密文 + 授权 + 访问审计） | 他们 `pii_scanner` 只检测告警，遥测导出路径本身无 redaction；用户 ID 裸导 | 以 rail/processor 形式提交（正好落 §6 第 1 项的注册口） | 620 行 |
| 3 | **指标目录治理链**（`metrics/catalog/`：Validator / ReleaseGate / DiffService / HealthIndicator / `MetricCompatibilityGuard` + xlsx→YAML 生成） | 他们 20 个 instrument 名散在 `metrics.py`、PromQL 硬编在前端；无口径登记、无版本、无发布闸门 | 提"目录规范 + 参考实现"，**不必是我们的 Java** | 7,606 行（可只提 schema 与校验器） |
| 4 | **`MetricDataStatus` 语义 + 保真度徽标范式**（FRESH / STALE / **WAITING_SOURCE / WAITING_EXTERNAL / WAITING_EVALUATION** / NOT_IMPLEMENTED，"缺数不得看起来像真实零值"） | 他们看板缺数时呈现什么未见于设计文档 | PR + 规范条目，成本低、社区普适 | 枚举 + 前端范式 |
| 5 | **`ai.metric.id` / `ai.span.kind` 显式声明出口** | 跨平台指标归属的通用痛点：靠名字推断必然脆弱。这是 `45` §10 第 2 条的 upstream 化 | 规范提案（可先提给 OTel GenAI，或作为他们的 rail 约定） | 约定 + 参考实现 |
| 6 | **双 owner 单一制 + 时间性重启纪律**（SUMMARY 挤掉 HISTOGRAM 丢桶事故、改定义须同重启 otelcol） | 属于"踩过才知道"的运维知识 | issue / 文档 PR | 极小 |
| 7 | **多系统 `service.name` 隔离与目录两级模型**（公共指标 + 专用指标） | 他们已支持 claw_id/service.name，但无租户级目录模型 | 规范建议 | 小 |
| 8 | **会话挂起/恢复终态量化**（我们 `WAITING_*` + `TurnLifecycleMetrics` 传输感知的首字可见耗时） | 他们有 `session.stuck` 计数与 `stuck_age_ms`，但无"端到端首次可见"口径 | 口径 + 实现建议 | 140 行参考 |

**不建议提交**：React 控制台整体（我们 25,635 行绑 antd/ECharts 与我们的查询契约，技术选型不对齐）、`ObservabilityMetrics.java` 里 59 个 meter 名与两套并存命名（历史包袱，不该让社区继承）、L0/L1/L2 与 `HandoffKeyword`（本仓路由专有）、银行/中文业务口径、`mbank_*` 事件字典、demo seed 与 `scripts/seed/*.py`、`InvocationRecordService`（D-1 全 seed）、`observability/backend/pom.xml` 那类跨树依赖做法、vendored `prometheus-3.14.0.windows-386`。

**合入前置纪律**：剥离 `workbuddy` / 行名 / `bankDefaults()` 命名与样例数据；许可证与 NOTICE（Apache-2.0 in，我们的版权声明与归属需明确）；**银行治理规则本身是否可外发需合规签字**（脱敏模式与目录方法论属治理资产，不能默认当普通代码外发）；不接受"只提交不接住他们回馈"的单向姿态——§6 与 §7 应作为同一份提案成对提出。

## 8. 对 `46` 的修订

| `46` 位置 | 修订 |
|---|---|
| §5.1 / §6.2 第 3 项（F5 处置） | 由"Collector 事件级脱敏"改判为"进程内 `RedactingSpanProcessor`（走 `register_telemetry_provider` 官方扩展点）"；Collector 侧降为退化兜底 |
| §6.8（35-57 人日） | 作为**方案一基线**保留；推荐基线改本文 §5（40-62，并行压缩后 **31-52**） |
| §3.2 `gen_ai.span.type`→`ai.span.kind` 一行 | **作废**。既有别名点是 `TraceQueryService.java:1235` 的 `copyAttributeAlias(raw, "span.kind", "ai.span.kind")`（**我在初稿里误引为 `SpanAttributesHelper.java:36`，该不存在，已按实测更正**）；把 `gen_ai.span.type=agent` 写进同一属性会盖掉真实 OTel SpanKind。正确做法：只推 `agent.layer`，不动 `ai.span.kind` |
| §3.3 intent 行 | **我初稿在此写的"已被映射为 `outcome`"有误，按实测重写**：`outcome` 读的是 `graph.node.outcome`/`graph.outcome`（`TraceQueryService.java:1126-1128`），与 `gen_ai.decision.*` 无关，**不构成冲突**。intent 仍只能由 rail 从工具名/技能名派生枚举，或登记 `NOT_IMPLEMENTED` |
| §4 ⑧ TTFT 行、§5.2 | **降级为"需先建读取路径"**（本轮实测新发现）：`otel.events` 仅在 `OtlpParserService.java:637` **被写入，全仓后端与前端无任何读取点**；我们 TTFT 读属性 `llm.first_token_time`（`TraceQueryService.java:350,785,845`）。⇒ `gen_ai.first_token` 事件虽入库，**当前无代码可取出**。需新建 events 解析或由 rail 把时间戳落成属性（T2） |
| §5.1 F5 风险等级 | 精确化：明文内容**确实入库**（`spans.attributes` 列），但因无读取路径**当前不会显示在 UI**。风险等级仍为高（存储与合规、日志导出、库备份外泄面），但"接进来就能看到对话内容"的预期要下调 |
| §6.2 前提（"不改他们源码"） | 放宽：存在两个官方扩展点；仅 rail 注册口需上游小改 |
| §7（反向吸收） | 与本文 §7 合并，补"Outbox 可靠投递"为第一优先 |

## 9. 待确认 / 风险登记

| # | 待确认 | 影响 |
|---|---|---|
| OJW2-1 | **目标分支**：`dev/enterprise_kub` 是开发态；行内实际部署是哪一版？本文全部行号引用绑定 HEAD `ea98feca`，升级需重比对 | §1 扩展点与 §3.1 命中结论 |
| OJW2-2 | 上游是否接受 rail 注册口 PR（决定方案二 vs 二′） | §5 T1、决策门 G1 |
| OJW2-3 | 载荷三条路选哪条（丢弃 / PayloadStore 化 / 明文入库）——合规决议 | §4.2 最大损失项 |
| OJW2-4 | 是否仍保留 Spring AI agent（双栈期时间性与串味治理优先级） | §5 迁移顺序 |
| OJW2-5 | `intent` 不可得与图视图降级是否被业务方接受 | §4.2 |
| OJW2-6 | 满意度/漏斗的替代数据源（渠道？网关？应用自埋？） | §4.2 |
| OJW2-7 | 许可证与外发合规：Apache-2.0 in/out 的归属声明，以及治理资产可否外发 | §7 |
| OJW2-8 | `jiuwenclaw/**` 与 `observability/**` 的 LOC 分布未逐目录统计（仅确认 842 文件 / 254,941 行总量） | 不影响结论，仅影响他们自身体量画像 |
| R-OJW-1 | 开发态仓库 API 不稳定，升级即改属性名 ⇒ rail/映射失效静默 | 锁分支 + T0/T8 对账 + `45` §9 覆盖率监控 |
| R-OJW-2 | `service.version` 在 `provider.py:69` 硬编 `"0.1.5"`，与真实版本可能不符 | 版本维度不可信，接入以 `service.name` 为准 |
| R-OJW-3 | 方案二′ fork 装配点 ⇒ 每次他们升级 rebase | 可复制性打折，需重估范围 |

## 10. 审批点

需要你拍四件事：

1. **选方案一 / 方案二 / 方案二′**（决定要不要走上游 PR，以及是否接受 fork 兜底）。我的建议是方案二——它是唯一同时满足"高保真 + 可复制到多个 JiuwenClaw 部署 + 与上游同步"的路径。
2. **载荷策略**：`gen_ai.*.message` 事件走"丢弃 / 改写进我们 PayloadStore / 明文入库"哪条（§4.2、`45` §11.2、`46` §10 第 2 条同一议题，现在是三选一而非二选一）。
3. **是否接受意图质量族与图运行视图在本平台不可得**（`NOT_IMPLEMENTED` 登记而非硬造）。
4. **§6 + §7 是否作为一份双向提案对外推进**，以及 §7 的合规外发谁签字。

确认后我按 `45`/`46` 的收口方式，把 §5 的 T0-T8 展开成 `docs/plans/` 实施计划与 `docs/tests/` 双台对账验证方案（含 F5/F6/S1/S2/S3 的负向用例），并把 §8 的修订回写进 `46`——不动生产代码。
