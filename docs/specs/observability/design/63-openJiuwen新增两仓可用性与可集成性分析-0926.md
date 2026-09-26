# 63 · openJiuwen 新增两仓（`agent-core-java` / `agent-solution`）可用性与可集成性分析

| 项 | 值 |
|---|---|
| 用途 | 回答「两仓拉下来后，**能用什么、怎么接进我方平台、银行前端业务还缺什么**」；是 `62` 的续篇，编号续 `62`（见 `00 §5`） |
| 编制日期 | 2026-09-26 |
| 上游依据 | `62`（三仓能力清单与 P1~P6 结合路径）、`00`（现行口径 / R-1~R-12 / I-1~I-6）、`55`+`56`（T0 语义映射配置化 + 准入台账 + PII 脱敏） |
| 合并状态 | 本轮新增两仓取证：`agent-core-java`（`develop`/`2347d38`）、`agent-solution`（`main`/`940ed7f`） |
| **冲突优先** | 本文 `§2.1`/`§2.2`/`§3.2` 为**新的文件级事实**，与 `62 §2` 对 Java 侧的推测冲突时**以本文为准**；`62 §3.3`/`§3.5`（Python 侧 P0 逃逸、映射错配）仍有效 |
| 施工边界 | 本文**只出分析**。`AGENTS.md` §1：未获明示不动生产代码 |

---

## 0. 证据边界

| # | 边界 | 说明 |
|---|---|---|
| B-1 | 两仓已完整落地 | `agent-core-java` 检出成功（`develop`/`2347d38`，6,238 文件）；`agent-solution` 首检失败（Windows 长路径 + NTFS 保留名），经 `core.longpaths=true` + `core.protectNTFS=false` + `git reset --mixed HEAD` 修复，索引重建为 **3,503 文件** |
| B-2 | 本文所有引用均为**读到源码行** | 属性键来自全仓字符串字面量抽取（`tmp/debug/extract_keys.py`），行数来自逐文件统计，不采信 README 的自述数字；README 只用于**定位仓间关系** |
| B-3 | 未取证的仓 | **`agent-runtime-java` 未下载**（`agent-solution` README 明示它是 HTTP 接入/A2A/card 发现/会话编排的提供方、且是其编译期依赖 `com.openjiuwen:agent-runtime-java:0.1.2`）。故本文对「运行时接入面」的判断**以 `agent-solution` 的扩展层为边界**，不越界推断 runtime 本体 |
| B-4 | `agent-solution` 的 Python 部分 | `common/agent-runtime-ext-python`、`common/agents/edp-agent-python`、`common/agent-evolve` 是**独立 Python 工程**，与 Java 部分无 Maven 关系（README 明示「彼此之间不存在 Maven parent 或 reactor 聚合关系」） |
| B-5 | 未跑构建 | 未执行 `mvn install`（需 JDK17+ / 内网依赖）。所有「可复用性」判断基于源码结构与 Spring/OTel API 契约，**不等于编译通过** |
| B-6 | 行数口径 | 「可观测/治理相关行数」按**目录主题首次命中**归集，**含测试代码**；仅用于判断投入规模，不作为交付量承诺 |

---

## 1. 结论速览

### 1.1 ★ 首要是分层被纠正：不是「四仓」，是**六仓**，且第五仓尚未下载

`62` 建立的是三仓（L-a/b/c）。本轮追加两仓后，加上 README 明示的依赖坐标，实际分层是：

| 层 | 仓 | 分支 / HEAD | 语言 | 规模 | 可观测角色 |
|---|---|---|---|---|---|
| L-a | `openjiuwen/agent-core` | `dev-stable` / `c7e844b5` | Python | 11,396 行 / 32 文件 | **span 生产者，仅 traces**（`62 §1.1`） |
| L-b | `openJiuwen/agent-runtime` | `develop` / `c115498` | Python | `foundation/` 审计内核 2,592 行 | **审计内核，走 OTel LogRecord** |
| L-c | `openJiuwen/jiuwenswarm` | `dev-stable` / `f38d72ba` | Python | `telemetry/` 7,673 行 | metrics（21 条 `METRIC_SPECS`）+ logs + 富化 |
| **L-d** | **`openJiuwen/agent-core-java`** | **`develop` / `2347d38`** | **Java** | 可观测 **10,645 行** | **Java 执行内核 + `extensions/tracerotel` 全套 OTel + `agentteams/observability` + 工作流遥测** |
| **L-e** | **`openJiuwen/agent-runtime-java`** | **✅ 已下载并取证（见 `64 §2`）** | **Java** | 主源 284 个 `.java` | **HTTP 接入 / A2A 协议 / 远端 card 发现与通信 / 会话编排**（README 明示）。⚠️ **实测不产任何业务遥测**（主源零 `io.opentelemetry` import、`pom.xml`+yaml 零 micrometer/actuator/prometheus），只把守 A2A 头传播与入站 metadata ⇒ 角色是"把关口"不是"生产者" |
| **L-f** | **`openJiuwen/agent-solution`** | **`main` / `940ed7f`** | **Java + Python** | 可观测/治理 **218 文件 / 42,000 行** | **行业无关装配层**：总线（网关/事件总线/注册发现）+ 客户端 SDK + runtime 扩展（OTel 中间件/轨迹审计/治理）+ core 扩展 + agents + 自进化 + 银行示例 |

**真值出处（`agent-solution/README.zh.md` 逐字）**：

> 本仓不重复实现 HTTP 接入、A2A 协议、远端 card 发现与通信、会话编排等运行时能力；这些能力由 `agent-runtime-java` 提供，Agent 执行内核由 `agent-core-java` 提供。

**依赖坐标（同 README 逐字）**：
- 运行时依赖：`com.openjiuwen:agent-runtime-java:0.1.2`
- 执行内核依赖：`com.openjiuwen:agent-core-java:0.1.15`
- 本仓版本：`0.1.1`（ReleaseNote v0.1.1 / 2026-08-30）

> **⇒ 对 `62` 附录 C.5 的修正**：那里建议「只再下 2 个时选 `agent-solution` + `agent-core-java`」。**该建议对本轮目标是成立的**（可观测与治理能力全在这两仓），但**若要完整判断「银行前端业务的接入面」，还需第三个：`agent-runtime-java`** —— 它是唯一的运行时入口层，`agent-solution` 里的 OTel 中间件只是**挂在它上面的扩展**。

### 1.2 可用性三档总表

| 能力 | 归属 | 档 | 一句话理由 |
|---|---|---|---|
| OTel OTLP 导出（grpc/http 双协议、headers、超时、采样率） | L-d `OtelTracerConfig` + L-f `OtelEnvProperties` | **A 直接复用** | 标准 OTel Java SDK，配置项对齐 `OTEL_*` 规范，行为可预测 |
| Spring Boot 自动装配（`@AutoConfiguration` + 开关） | L-f `OtelAutoConfiguration` | **A 直接复用** | 加依赖 + 一行 `enabled=true` 即生效；对 Spring AI 生态**零摩擦** |
| 跨进程 trace 传播（W3C traceparent + A2A 头注册） | L-f `TraceparentResolver` / `OtelRemoteClientDecoratorFactory` / `W3cTraceContextParser` | **A 直接复用** | 标准 W3C；A2A 头注册点已抽象成 SPI |
| `service.instance.id` 注入 | L-f `OtelSdkFactory` | **A 直接复用** | 解决多实例同名服务无法区分 |
| 多 Agent 轨迹语义配置化（`trace_profiles.yaml` 15 项/profile） | L-f `evoagent-adapter` | **A 直接复用（思想）/ B 需改造（落地）** | 模型与我方 `55`/`56` 同构，但其面向「LLM 轨迹展示」维度，缺我方「准入台账 + 系统身份」维度 |
| 网关治理四闸门（G1 鉴权/G2 租户/G3 校验/G4 幂等）+ 审计 | L-f `agent-bus/agent-gateway` | **A 直接复用** | 设计干净（`AuditSink` 可插拔、明确不含凭证与正文），但**覆盖面是服务间调用面，不是用户会话面** |
| 注册发现中心可观测 | L-f `registry-discovery-center` | **B 需改造** | 有独立运维面，与我方会话/指标模型不同构 |
| 轨迹审计事件采集（`AuditEventCollector`） | L-f `middleware/trajectory/audit` | **B 需改造** | 有轮次/tool/委派/决策四类事件 + 200 字符截断，但落 **Redis**、字段面向其自进化引擎，非我方 `metric_fact` |
| 工作流节点级遥测（`openjiuwen.workflow.*`） | **L-d `SemConv`（Java 独有）** | **A 直接复用** | **填补 `62 §2.4 G-4`「低码 SwarmFlow 无节点级遥测」空白**（限 Java 工作流） |
| AgentRail 插件式埋点 | L-d `AgentRail` + L-f `BankToolAuditRail` 范例 | **A 直接复用** | 优先级可编排（`PRIORITY=120`），可在业务改写 tool 调用前拿到原始决策 |
| 应用层自建 span 工具 | L-f `otel_span_helper.py` | **A 直接复用** | `contextmanager` 保证 start/end 配对，注入 SDK tracer 保证 parent-child 自动建立 |
| 日志四标识统一注入（task/context/trace/agent） | L-f `log_correlation.py` / `log_call_identity.py` | **A 直接复用（方案）** | 「调用点一个字都不改」；实证 26 处漏 context —— **与我方埋点分散问题同病同解** |
| 轨迹 Skill 归属算法（`Attribution{skill,source,confidence,candidates,misuse}`） | L-f `trace_attribution.py`（491 行） | **B 需改造** | 算法可直接借鉴做 QLT 族，但 `path_field` 须 per-agent 配 |
| 自进化闭环（数据回流→轨迹评估→优化引擎，GEPA） | L-f `agent-evolve` | **C 不可用（本期）** | 面向 Prompt/Skill 自动优化，与「银行 AI 可观测」目标不同；且会**回写目标智能体**，不在我方治理边界内 |
| 质量门禁规范 `touchstone` | L-f `.touchstone/standards.yaml`（337 行，15 条规则） | **A 直接复用（方法）** | 与 `.workflow/touchstone-gate.yml` 组成「规则→确定性闸」桥，含 **6 条 Java/Spring 专项** |
| ★ 分级脱敏（PII 值级） | — | **C 不可用** | 框架只有**全有或全无**粒度，见 §2.2.1 的 F-3 |
| ★ 客户端指标（真机/端侧） | — | **C 不可用** | 全仓无端侧 SDK；与我方 `RUN-001` 结论一致（细则 §33.5） |

### 1.3 可集成性四层结论（详见 §3）

| 层 | 结论 | 关键判据 |
|---|---|---|
| **协议层** | ✅ **完全对齐** | 产出标准 OTLP（grpc `:4317` / http `:4318`），支持 `headers`；我方三入口 `POST /v1/{traces,metrics,logs}` 可直接承接，**无需协议适配代码** |
| **扩展点层** | ⚠️ **对齐但需小改** | Java 侧有 5 个可用扩展点（`SpanProcessor` / `AgentRail` / `AuditSink` / `OtelCompatSpanExporter` / `AgentHandler`），但 `OtelSdkFactory` 是 `final` + 私有构造 + 静态方法、且无 `@ConditionalOnMissingBean` 保护 ⇒ **注入本地处理器需改它一处（加 `ObjectProvider<SpanProcessor>`）** |
| **部署层** | ⚠️ **需验证** | 纯 OTel Java SDK（`core/pom.xml` **零 micrometer**），无 gRPC 之外的私有依赖；但 Release Note 实证「**Jar 包体积须优化至企业流水线 200MB 限额以内**」⇒ **信创交付有体积硬约束** |
| **治理层** | ❌ **必须我方补** | ① 框架默认脱敏被装配层显式关闭（`isRedactionEnabled(false)` / `maxAttrLength(-1)`）；② 其脱敏语义 = **SHA-256 全哈希**（不可人工审阅），**不是**我方 I-5 要求的「仅敏感个人信息值级脱敏（档④）」；③ 无「准入台账 / 系统身份识别」概念 ⇒ **`56` 的 `semantic-mapping` + 台账 + `IngestMaskingPolicy` 仍是我方独有且必需** |

### 1.4 对 `62` 与 `00` 的增量（新报）

| 编号 | 类型 | 内容 | 影响 |
|---|---|---|---|
| **F-3** | 脱敏矛盾 | `OtelTracerConfig` Builder **默认** `isRedactionEnabled=true`（prompt/completion 做 SHA-256）+ `maxAttrLength=4096`；`OtelEnvProperties.toTracerConfig()` **显式覆盖为** `false` / `-1`，注释原文 `redaction is off and truncation disabled per product decision` | **加固 `00` R-2**（`OTEL_REDACT_*` 必须保持 `False`）：现在有了**第二条独立证据**——上游 Java 侧也主动关掉了脱敏，说明「全哈希」在真实产品里被判定为不可用。同时**反证「换任何框架都不会自带分级脱敏」** |
| **F-4** | ★ 会话键三套命名 | 同一组织内 **三个仓三套会话键**：Python `agent-core` = `openjiuwen.session.id`（点号）；Java `agent-core-java` `SemConv` = `openjiuwen.session_id`（下划线）；`agent-solution` 中间件 `SessionIdSpanProcessor` = **`session.id`（裸名）** | **会话聚合的致命风险**：我方会话列表/详情/Session Replay 全靠这一个键。三套命名并存 ⇒ 必须**在 profile 里做键归一**，不能靠单键匹配。**🔻 0926 追加第 4 套（`64 §2.2`）**：L-e `agent-runtime-java` 在 **HTTP/A2A 入站边界**用裸名 **`conversation_id`**（`QueryIngressSupport.java:35,52,159-167`）⇒ 它不是 span 属性，**归一时点必须前移到 ingest 入口**，只在属性映射里做键归一漏这一条 |
| **F-5** | 轮次键不一致 | Java `TurnIndexSpanProcessor` **写** `cascade.turn_index`；Python `edp-agent-python/rail/log_rail.py` **读/写** `openjiuwen.cascade.turn_index` | 与 F-4 同源；多轮序号跨语言对不上 ⇒ 需归一 |
| **F-6** | ★ 命名欺诈 | `openjiuwen.cost.total` 存的**不是成本**，是 `duration_ms`（`log_rail.py` 第 166、317 行） | **若按名字映射到成本类指标会直接错**；须列入 profile 的**显式改名表**，禁止按名自动解析 |
| **F-7** | ★ 三层 usage 键并存 | `OtelCompatSpanExporter` 做双写：保留 `gen_ai.usage.prompt_tokens`/`completion_tokens` **同时**新增 `gen_ai.usage.input_tokens`/`output_tokens` | 我方 token 类指标（USG 族）**必须只认一套**，否则**同一次调用被计两次**（撞 I-6 精神） |
| **F-8** | 审计双轨 | 网关审计 = **最小字段、明确无正文**（`AuditEvent` 的 T-G5-3）；轨迹审计 = **含 `userQuery`/`agentAnswer`、截断 200 字符**（`AuditEventCollector.SUMMARY_LIMIT`） | 两者**不能混成一个「审计」**；我方需按「是否含正文」分流到不同留存策略 |
| **C-8** | 新 P0 逃逸键 | `openjiuwen.agent.inputs` / `openjiuwen.agent.outputs` / `openjiuwen.http.request_body` / `openjiuwen.http.response_summary` / **`openjiuwen.subagent.query`** / **`openjiuwen.va.query_description`** / **`openjiuwen.va.query_intent`** / **`openjiuwen.va.response_summary`** / `openjiuwen.subagent.content_summary` / `openjiuwen.llm.reasoning_content` | 全部**疑似含正文**，`62 §3.3` 的 P0 逃逸清单**需扩充**（原清单只覆盖工具内容键 5 路 + `openjiuwen.*` 泛称） |
| **C-9** | 内部拓扑泄露 | `openjiuwen.subagent.sub_agent_url`（实测 6 处引用）直记**子 Agent 的内网 URL** | 银行内网拓扑属敏感运维信息；须列入脱敏/丢弃范围，**这条 `62` 完全没有** |
| **E-6** | 能力上修 | L-d Java 侧**有完整工作流节点级遥测**（`openjiuwen.workflow.*` 全套 12 键）；L-f 有**完整的四闸门治理 + 可插拔审计 sink** | `00 §4` openJiuwen 行记录的「低码 SwarmFlow **无节点级遥测**」需加限定：**Python 侧低码无，Java 工作流有**。**🔻 本限定已被 `64 §3` 再次上修**：Python 低码（`agent-studio`）**也有**节点级 span，只是**不走 OTel 而走它自己的 `trace_detail`/`trace_summary` 表** ⇒ 以 `00 §2` R-13 为准 |
| **E-7** | 前台结论保持 | `62` 附录 C 判「前台 = 只查 Loki 的审计日志台、无后端、无指标无瀑布」**本轮无推翻证据**；且新增证据指向**能力在后台组件（总线/网关/注册中心），不在前台** | `00 §4` 无需再改 |

---

## 2. 可用性分析

### 2.1 L-d `agent-core-java`：Java 执行内核 + 全套 OTel

**仓结构**：`core/` `memory/` `retrieval/` `documents/` `examples/` + 聚合 `pom.xml`。

**可观测三组目录共 10,645 行**：

| 包 | 关键类（行数） |
|---|---|
| `agentteams/observability/` | `ObservabilityRail.java` 1,262、`OtelTeamMonitorHandler.java` 662、`OtelSpanContext.java` 445、`ObservabilitySetup.java` 399、`TraceFileExporter.java` 277、`ObservabilitySemConv.java` 241、`LlmSpanState.java` 162 |
| `extensions/tracerotel/` | `OtelAgentHandler.java` 1,215、`OtelWorkflowHandler.java` 584、`OtelRail.java` 463、`OtelTracerConfig.java` 391、`SemConv.java` 215、`OtelTracerSetup.java` 146、`OtelWorkflowSpanManager.java` 151 |
| `core/session/tracer/` | `Tracer.java` 689、`TracerDecorator.java` 425、`TraceWorkflowSpan.java` 351、`Span.java` 339、`TracerWorkflowUtils.java` 317、`TraceExtAgentHandler.java` 279、`TraceAgentHandler.java` 270、`SpanManager.java` 133 |

**依赖**：`core/pom.xml` 含 `opentelemetry-bom` / `-api` / `-sdk` / `-exporter-otlp` / `-exporter-logging` / `-sdk-testing`；**零 micrometer**。⇒ 纯 OTel Java SDK，**不引入 Spring 与私有遥测栈**。

**★ 与 Python 侧的语义键差异（`SemConv.java`）**：

| 维度 | Python（L-a） | Java（L-d） |
|---|---|---|
| 输入/输出正文 | `gen_ai.input.messages` / `output.messages` | **`gen_ai.prompt` / `gen_ai.completion`**（同 LangChain 旧命名） |
| token | `gen_ai.usage.*` | `gen_ai.usage.prompt_tokens` / `completion_tokens` |
| 会话 | `openjiuwen.session.id` | **`openjiuwen.session_id`**（下划线） |
| trace | — | `openjiuwen.trace.id` |
| system 值 | — | `GEN_AI_SYSTEM_VALUE = "openjiuwen"` |

**★ Java 独有的工作流族 `openjiuwen.workflow.*`（12 键）**：
`workflow.id` / `.name` / `.version` / `.component.id` / `.component.type` / `.component.name` / `.execution_id` / `.loop.node_id` / `.loop.index` / `.inputs` / `.outputs` / `.error_message` / `.invoke_data`

另有一组通用 invoke 族：`openjiuwen.invoke_id` / `.parent_invoke_id` / `.child_invoke_ids` / `.source_ids` / `.stream_inputs` / `.stream_outputs` / `.interactive_inputs` / `.elapsed_time` / `.status` / `.meta_data`。

**★ `agentteams` 侧族（`ObservabilitySemConv.java`）**：`agentteam.team.id/name/display_name/leader`、`agentteam.event_type`、`agentteam.agent.id/name/role/input/output`、`agentteam.session.id` / `conversation.id` / `turn.id` / `member.id`。

> **战略含义**：`agentteam.*` + `openjiuwen.workflow.*` 说明 openJiuwen **Java 侧已把「多智能体协作 + 工作流节点」当作一等遥测对象**，粒度比 Python 侧更细。这是我方「Agent 拓扑 / 编排可视化」的现成燃料，也是 `62 §2.4 G-4` 缺口的**部分闭合**（限 Java 工作流；Python 低码仍无）。

**★ 脱敏能力的真相（F-3 详细取证）**：

`OtelTracerConfig.java` 原文（第 59、74、187、190 行）：

```java
/** Master redaction switch. When {@code true}, prompts/completions are SHA-256 hashed. */
private final boolean isRedactionEnabled;
/** Truncation cap for string attribute values. Default 4096. */
private final int maxAttrLength;
// —— Builder 默认值 ——
private boolean isRedactionEnabled = true;
private int maxAttrLength = 4096;
```

细粒度开关（第 62-72 行）：`shouldRedactPrompts` / `shouldRedactCompletions`（`Boolean`，`null` 回退主开关）。

而 `agent-solution/OtelEnvProperties.toTracerConfig()` 第 224-240 行：

```java
/** Builds the tracer config; redaction is off and truncation disabled per product decision. */
return OtelTracerConfig.builder()
        ...
        .isRedactionEnabled(false)
        .maxAttrLength(-1)
        .build();
```

> **三条结论**：
> ① 上游框架**默认是安全的**（开脱敏 + 4096 截断），是**装配层主动关掉**的，且注释自陈「per product decision」。
> ② 其脱敏语义是**全哈希**⇒ 一旦开启，正文变 SHA-256 摘要，**人工审阅与问题定位同时失效**。这从工程上解释了为什么真实产品要关它——**与我方 `00` R-2「必须保持 `False`」的结论互为印证**。
> ③ 粒度只有「prompt」/「completion」两档，**没有「PII 值级」这一档** ⇒ **我方 I-5 的档④（仅身份证/手机号/银行卡/密钥值级脱敏、其余正文保留）在框架层面无对应实现，必须留在消费侧**。

### 2.2 L-f `agent-solution`：行业无关装配层

**顶层极简**：只有一个 `common/` 目录（外加 `.touchstone` / `.workflow` / `ReleaseNote`）。README 明示「common 下各工程相互平行、分别构建、**不存在 Maven parent 或 reactor 聚合关系**」——根 `pom.xml` 只是「构建包装」，聚合出 **11 个受管 jar**：

- **机制 9 个**（`mvn install -Pmechanism`）：`agent-service-adapters-agentcore-ext`、`-agentscope`、`-versatile`、`-versatile-controller-handoff`、`agent-service-app-custom-rest`、`agent-service-spec-ext`、`agent-core-ext-react-rails`、`agent-core-ext-intent-suite`、`agent-core-ext-studio-dsl`
- **业务 2 个**（`mvn install -Pbusiness`）：`edp-agent-engine`、`adapter-versatile-agent-java`

**可观测/治理代码规模（含测试）**：

| 主题 | 文件 / 行数 |
|---|---|
| OTel 中间件（Java） | 40 / **5,050** |
| 轨迹审计（Java） | 28 / 4,794 |
| 网关治理与审计（Java） | 28 / 2,631 |
| 注册中心可观测（Java） | 10 / 836 |
| 治理配置（Java） | 28 / 9,133 |
| LogRail（Java，`edp/rail`） | 16 / 9,460 |
| LogRail / 关联（Python） | 6 / 1,291 |
| 轨迹处理（Python `evoagent-adapter`） | 9 / 3,049 |
| ReactRails 可观测（Java） | 14 / 1,786 |
| loop-forest / pev 可观测（Java） | 11 / 1,672 |
| 客户端 SDK 治理 | 1 / 124 |
| **银行演示**（`bank-intent-routing-a2a-demo`） | 27 / **2,174** |
| **合计** | **218 / ≈42,000** |

**属性键命名空间分布**（全仓字面量抽取）：`openjiuwen.*` **68**、`tool*` 15、`gen_ai.*` 13、`ai.*` 10（OpenCode/TS profile）、`http.*` 8、`llm.*` 6、`service.*` 5、`session.*` 2、`cascade.*` 2。

#### 2.2.1 OTel 中间件：Spring Boot 自动装配（★ 最高价值资产）

**包路径**：`common/agent-runtime-ext-java/agent-service-adapters/agent-service-adapters-agentcore-ext/src/main/java/com/openjiuwen/service/adapters/agentcore/ext/middleware/otel/`

**装配入口 `OtelAutoConfiguration`**（196 行）：

```java
@AutoConfiguration
@ConditionalOnProperty(prefix = "openjiuwen.service.otel", name = "enabled", havingValue = "true")
@ConditionalOnClass(name = "com.openjiuwen.extensions.tracerotel.OtelTracerSetup")
@AutoConfigureBefore(AgentCoreAdaptersAutoConfiguration.class)
@EnableConfigurationProperties(OtelTrajectoryProperties.class)
public class OtelAutoConfiguration { ... }
```

> **这就是「Spring AI 生态零摩擦接入」的证据**：标准 `@AutoConfiguration` + `@ConditionalOnProperty` 开关，**加依赖 + 一行配置即生效**；类路径上无 `OtelTracerSetup` 时自动降级（宿主行为完全不变）。对银行「大多是 Spring AI / Spring AI Alibaba 的高码 Agent 系统」这一现实，**这是最短路径**。

**★ SpanProcessor 链（我方注入治理的第一落点）** —— `OtelSdkFactory.createProvider()`（83 行）：

```
SdkTracerProvider
  ├── Resource: service.name / service.version / service.instance.id（instanceId 缺省补随机 UUID）
  ├── Sampler: parentBased(traceIdRatioBased(sampleRate))     ← 标准采样，sampleRate 默认 1.0
  ├── SpanProcessor #1  SessionIdSpanProcessor    → 写 `session.id`（裸名）
  ├── SpanProcessor #2  TurnIndexSpanProcessor    → 写 `cascade.turn_index`（仅 `chain.*` span）
  ├── SpanProcessor #3  BatchSpanProcessor        → OtelCompatSpanExporter → OTLP exporter
  └── close(): forceFlush().join(10s) 后 close()  ← 关停排水，不丢尾批
```

**自建 provider 的原因（类注释逐字）**：
> The provider is self-built (instead of reusing `OtelTracerSetup`) so the Resource can carry `service.instance.id`, which the extension's setup does not support.

**⚠️ 可集成性障碍**：`OtelSdkFactory` 是 `public final class` + **private 构造** + **静态方法**，由 `OtelAutoConfiguration.otelProviderHolder()` 直接调用，**没有 `@ConditionalOnMissingBean` 保护**。⇒ 我方**无法**用「注册一个 `SpanProcessor` bean」的方式注入本地处理器。**须小改**（推荐：给 `createProvider` 增加 `ObjectProvider<SpanProcessor>` / `List<SpanProcessor>` 参数并按序 add；或把处理器列表抽成 `@Bean`）。

**`SessionIdSpanProcessor`**（49 行，全文已读）：

```java
private static final AttributeKey<String> SESSION_ID = AttributeKey.stringKey("session.id");
// onStart: 从 SessionContextHolder.getCurrentSession() 取 sessionId 写入
// 类注释：session 由 SessionContextHolder 在同一线程绑定，早于 agent 回调触发（ReAct/DeepAgent 路径）
```

⇒ **机制可信**（start 时写、一次写全、end 不做），但**键名 `session.id` 与 Python 侧 `openjiuwen.session.id`、Java 内核 `openjiuwen.session_id` 三者皆不同**（F-4）。

**`TurnIndexSpanProcessor`**（88 行）：只对 `chain.` 前缀 span 生效，序号取自 `TraceContextCarrier` 的 `currentRunId`（形如 `{taskId}#{roundSeq}`，取 `#` 后段解析为 long）。类注释强调 **carrier 用 Supplier 惰性解析 ⇒ trajectory 未启用时退化为 no-op，两批可独立启停**。

**`OtelCompatSpanExporter`**（124 行，`final`，`implements SpanExporter`，继承 `DelegatingSpanData` 做**零拷贝改写**）：

| 旧键（保留） | 新键（同时写） | 备注 |
|---|---|---|
| `gen_ai.usage.prompt_tokens` | `gen_ai.usage.input_tokens` | **双写** ⇒ F-7 重复计数风险 |
| `gen_ai.usage.completion_tokens` | `gen_ai.usage.output_tokens` | 同上 |
| `gen_ai.response.finish_reason` | `openjiuwen.llm.finish_reason` | 业务侧再存一份 |
| — | `openjiuwen.start_time` / `openjiuwen.end_time` | 补时间字段（字符串） |

**配置面（完整清单）**：

| 来源 | 项 |
|---|---|
| Spring `openjiuwen.service.otel.*`（9 项，**优先级最高**） | `enabled` / `endpoint` / `protocol` / `headers` / `timeout` / `service-name` / `service-version` / `service-instance-id` / `sample-rate` |
| 标准环境变量（7 项） | `OTEL_EXPORTER_OTLP_ENDPOINT` / `_PROTOCOL` / `_HEADERS` / `_TIMEOUT` / `OTEL_SERVICE_NAME` / `OTEL_SERVICE_VERSION` / `OTEL_TRACES_SAMPLER_ARG` |
| **声明不支持（6 项，启动时 WARN）** | `OTEL_TRACES_SAMPLER` / `OTEL_SDK_DISABLED` / `OTEL_EXPORTER_OTLP_TRACES_{ENDPOINT,HEADERS,PROTOCOL,TIMEOUT}` |
| 缺省 | `protocol=grpc`；endpoint 按协议 = `http://localhost:4317`(grpc) / `http://localhost:4318`(http)；timeout=10s；`service.name=edp-agent`；sampleRate=1.0 |
| 优先级 | **Spring 配置 > `OTEL_*` 环境变量 > 缺省** |

**其它装配点**：

| Bean / 注册 | 作用 | 我方可用性 |
|---|---|---|
| `HttpRequestSpanFilter`（147 行）注册 `/a2a`、`/a2a/*`、`/v1/*`，`order=0` | 入口 server span 生成 + `http.route`/`http.request.method`/`http.response.status_code` | **A**（URL 模式需按我方入口调整） |
| `A2APropagationHeaderRegistry.registerProvider(TraceparentResolver::provideHeaders)` | A2A 头传播 SPI | **A**（SPI 干净） |
| `OtelRemoteClientDecoratorFactory` / `OtelRemoteAgentCallerPostProcessor`（`@ConditionalOnMissingBean(AgentCoreRemoteClientDecoratorFactory.class)`） | 出站子 Agent 调用装饰 → `openjiuwen.subagent.*` | **A** |
| `@ConditionalOnMissingBean(AgentHandler.class)` + `@ConditionalOnExpression("...handler=='agentcore'")` | Agent 处理器可被覆盖 | **A**（我方接管的现成口子） |
| `otelUnsupportedVariableWarning`（`InitializingBean`） | 启动期告警「设了但不支持的 OTEL_*」 | **A**（运维友好，值得我方抄） |

**★ 关键缺失（相对我方 `55`/`56` 的要求）**：

| 缺失 | 对照我方 |
|---|---|
| 无 PII 值级脱敏 | `56 §D0.1` `IngestMaskingPolicy`（档④） |
| 无属性白/黑名单准入 | `55 §3` + `56 §C` 准入台账 |
| 无系统身份识别（`system_key`） | `55 §3`、不变式 **I-1**（不猜系统，识别不出落 `UNKNOWN`） |
| 无 `ai.metric.id` 语义 | `45` 第一优先级字段 |
| 无 metrics / logs 导出（**只有 traces**） | 我方三入口 `POST /v1/{traces,metrics,logs}` |

⇒ **结论**：L-f 的 OTel 中间件是**优秀的「traces 生产端」**，但在**治理面几乎是空白**，且其设计哲学明确是「上报端最大化、消费端治理」。**这与我方定位不冲突、恰好互补**——但它同时也意味着**我方不能指望「接了 openJiuwen 就有治理」**。

#### 2.2.2 轨迹审计：`middleware/trajectory/audit`（4,794 行）

**`AuditEventCollector`**（346 行）—— 公开方法即事件模型：

| 方法 | 语义 |
|---|---|
| `openRound(RoundOpen)` → `long seq` | 开轮，返回序号 |
| `recordToolCall(conversationId, toolName, status, elapsedMs)` | 工具调用 |
| `recordToolDecision(conversationId, toolName, status, ...)` | 工具决策 |
| `recordExchange(conversationId, userQuery, agentAnswer)` | **一问一答（含正文）** |
| `recordDelegation(Delegation)` | 委派给子 Agent |
| `recordDecision(tenantId, conversationId, type, ...)` | 决策（含轮外决策独立计数） |
| `closeRound(conversationId, taskId, finalState)` | 关轮 |

**关键常量（原文）**：

```java
private static final long BUFFER_TIMEOUT_MS = 600_000L;   // 轮缓冲超时 10 分钟
private static final int SUMMARY_LIMIT = 200;             // 摘要截断长度
```

`recordExchange` 内部对 `userQuery` / `agentAnswer` 均调 `truncate(...)`（第 134、135 行）⇒ **保留正文但截断到 200 字符**。

**落库路径**：`RedisTrajectoryStore`（Redis）+ `AuditSnapshotStore` + `AsyncTrajectoryWriter`（异步写）。有 `tenantId` 贯穿（缺省 `"unknown"`，轮外决策按 `tenant|conv|seq` 独立计数以防共享槽位互相覆盖）。

**`TrajectoryLinkAutoConfiguration`** 开关：`openjiuwen.service.trajectory.link`。

**`identity/` 子包（`TraceContextCarrier` 325 行 + `TraceIdentityFilter` 198 + `W3cTraceIdGenerator` 35）**：

- **主索引 = `conversationId`**（非 traceId）；`Entry{traceId, degraded, ingressChannel, tenantId, receivedAt}`
- **生命周期不同于请求级 `HttpContextBridge`**：条目**按会话保留**、不随请求结束销毁（支持服务多轮续接复用 `trace_id`），仅**惰性 TTL 清理（默认 24h**，配置 `openjiuwen.service.trajectory.link.carrier-ttl-seconds`）+ 会话重置显式清除
- `contextId` 反解三级策略：⓪ 完整 key 直查 → ① **从右锚定**第一个 36 位 UUID 形态段为 `batchId`，其前缀即 `conversationId` → ② 按已注册 `conversationId` 集合做最长前缀匹配
  - 注释给的理由很实用：**`conversationId` 常也是 UUID，从左锚会错锚；`toolCallId` 是 `call_xxx` 形态非 UUID**

> **对我方的启示**：「**会话存活 > 请求存活**，用惰性 TTL 而非请求作用域」这一条，直接对应我方 Session Replay 与多轮会话聚合的粘性需求，**值得抄**。而「从右锚定 + 最长前缀双向兜底」是**多成员批复合键反解**的现成算法。

#### 2.2.3 网关治理审计：`agent-bus/agent-gateway`（2,631 行）

**四道闸门（G1~G4）与阶段码推定**——`GovernanceAuditor`（76 行）注释逐字：

> Called by the facade: PASSED after G1–G4 all pass, REJECTED at the failure point. The reject stage is inferred from the stable error-code prefix (**AUTH_*→G1, TENANT_*→G2, VALIDATION_*→G3, IDEMPOTENCY_*→G4**) so existing G throws need not carry a stage field.

| 闸 | 职责 | 阶段码前缀 |
|---|---|---|
| G1 | 鉴权 | `AUTH_*` |
| G2 | 租户 | `TENANT_*` |
| G3 | 校验 | `VALIDATION_*` |
| G4 | 幂等 | `IDEMPOTENCY_*` |

**`AuditEvent`（record，44 行）**——字段与**脱敏承诺**逐字：

```java
/**
 * <p>By construction this carries NO credential (no Bearer token) and NO prompt
 * or body text (T-G5-3). Fields that are unknown at the failure point (e.g. an
 * early G1 reject has no tenant/method yet) are {@code null}.
 */
public record AuditEvent(String traceId, String principalId, String tenantId,
        String method, Outcome outcome, String rejectStage, String code, Instant timestamp) {
    public enum Outcome { PASSED, REJECTED }
}
```

**`AuditSink`（接口，21 行）**——我方可直接实现的扩展点，注释逐字：

```java
/**
 * Sink for AuditEvent (FEAT-011 L2 §3.7 — "结构化日志或等价审计存储").
 * 730 default impl is structured logging; tests capture events with a fake.
 */
public interface AuditSink {
    /** Record one governance audit event. Must not throw on the main path
     *  (L2 §3.7 P4 — audit failure does not block an already-passed request). */
    void record(AuditEvent event);
}
```

`LoggingAuditSink` 是默认实现（SLF4J 单行结构化日志，只记 6 个字段，**注释再次强调 never the Bearer token or the prompt/body text**）。

> **★ 三条对我方直接有价值的判据**：
> ① **「审计失败不阻塞已通过请求」**（`Must not throw`）——与我方「不因单点毁整批」（不变式 **I-3**）同源，可直接引用为设计依据。
> ② **「无正文、无凭证」是硬约束**（T-G5-3）——与我方 **I-5** 方向一致，可作为**网关层审计**的样例；但**它不是会话级审计**（缺 `sessionId`、缺用途/意图、覆盖面是服务间调用面）。
> ③ `AuditSink` 是接口但实现类是 `@Component` 且**无 `@ConditionalOnMissingBean`** ⇒ 覆盖需排除自动装配或用 `@Primary`。
>
> **⚠️ 覆盖面提醒**：这是 **Agent 网关（A2A 入口）的调用治理**，不是「银行柜员/客户在手机银行里做了什么」。二者**不可互相替代**。

**`registry-discovery-center`**：`RegistryObservabilityConfig`（250 行）+ `RegistryOpAudit` + 治理 SQL 迁移（`V7__feat015_registry_entry_governance.sql` 等）。⇒ 注册中心**自带可观测与治理台账**，但面向**实例/卡片注册**，与我方会话/指标模型不同构（**B 档**）。

#### 2.2.4 治理配置：`agents/edp-agent-java`（9,133 行）

**`GovernanceConfig`**（572 行）——类注释逐字：

> Governance 配置聚合模型。**定位**：聚合三个治理域配置（**planrule、actrule、scriptconfig**）。**作用**：统一管理三个治理域配置；提供**配置继承覆盖机制**。

关键方法：`mergeScenarioConfig(GovernanceConfig scenarioConfig)`（第 122 行）⇒ **场景级配置继承覆盖**。

> **对我方的价值**：`mergeScenarioConfig` 与我方「多系统并存 + 按 `system_key` 分档配置」的思路同构。配合 Release Note 自述的「**规则业务管控**：通过框架默认配置和场景配置两种模式，**分层分级**管控业务范围、工具白名单、调用次数、子任务数量、执行步数和合规」⇒ **这是银行最关心的「Agent 行为边界」的现成配置模型**，可作为我方「治理策略沉淀」的输入（对应 `62 §4.2` P2 属性面分治的扩展）。
>
> **⚠️ 但注意**：它管的是**Agent 自身的执行边界**（拦不拦、放不放行），**不是我方的「遥测准入」**。两者是同名不同物，不可混用。

**`edp/rail/LogRail.java`（Java 349 行）+ `edp-agent-python/rail/log_rail.py`（Python 407 行）**：Java/Python 各一份**行为对齐的日志 Rail**（`PRECISION` 同源），含 `logback-edp.xml`。

#### 2.2.5 ★ 多 Agent 轨迹语义配置化：`trace_profiles.yaml`（185 行）

**这是本轮与 `55`/`56` 最直接的对照物。** 三份 profile：

| profile | 目标系统 | 语言 | 关键差异 |
|---|---|---|---|
| `edp_agent` | EDPAgent Python | python | `prompt/completion` 值为 **Python repr**；`completion` 取 `outputs` 键 |
| `opencode` | OpenCode（TS） | —（无 `service_language`） | 属性族为 `ai.*`（`ai.streamText` / `ai.toolCall` / `ai.prompt` / `ai.response.*`）；**排除前缀多达 60+ 条**（`sql.`/`Session`/`http.server`/`Plugin.*`/`LSP.` 等） |
| `edp_agent_java` | EDPAgent Java | java | `prompt/completion` 值为 **JSON**；`completion` **无 `outputs` 键**（结构 `{role,content,tool_calls,usage_metadata,finish_reason}`，文本在 `content`）；工具参数/结果在 **`gen_ai.tool.input` / `gen_ai.tool.output`**；`http.request` body 是 **A2A/jsonrpc**（`params.message.parts[].text`）而非 V3 `input.query` |

**15 项配置维度（每 profile）**：
`service_name`、`service_language`（用 `telemetry.sdk.language` **消歧同名服务**）、`ingest_filter{include_prefixes, exclude_prefixes, exclude_names}`、`query_filter`、`llm_span_prefix`、`tool_span_prefix`、`root_span_name`、`prompt_extraction{attr, sub_key, format}`、`response_extraction{fields[{attr,sub_key,format}], combine_as}`、`tool_args_extraction`、`tool_result_extraction`、`request_summary_attr`、`response_summary_span_prefix`、`response_summary_attr`。

**★ `edp_agent_java` 的注释是跨栈双格式的第一手证据**（文件第 144-154 行逐字）：

```
# ── EDPAgent Java 服务版本 ──
# 与 edp_agent (Python) 的差异：
#   - prompt/completion 上报为 JSON（非 Python repr）→ format: json
#   - gen_ai.completion 无 "outputs" 键，结构为 {role,content,tool_calls,usage_metadata,finish_reason}；
#     模型回复文本在 "content" → response_extraction 取 content
#     （tool_call 迭代 content 为空，工具调用另由 tool.* span 的 args/result 记录）
#   - 工具参数/结果在 tool.* span 的 gen_ai.tool.input / gen_ai.tool.output
#   - http.request body 为 A2A/jsonrpc（params.message.parts[].text），非 V3 input.query
# 前置条件：Java per-span 导出格式（int kind / start_time_unix_nano / 嵌套 resource）
# 须经转换器先扁平化为 adapter 统一 span 形状
```

> **对照我方**：`55`/`56` 的 `semantic-mapping/jiuwen-*.yaml` 也是 profile 制，但**维度不同**——
> | 维度 | 对方 | 我方 |
> |---|---|---|
> | 面向 | **LLM 轨迹展示**（prompt/completion/args/result 怎么取出来给人看） | **遥测准入与指标归集**（这条数据属于哪个系统、映射到哪个目录 ID、是否准予入库） |
> | 系统身份 | `service_name` + `service_language` 双键消歧 | `system_key` + **准入台账** + 识别不出落 `UNKNOWN`（I-1） |
> | 过滤 | `ingest_filter` 前缀包含/排除 | 同样的前缀过滤 + **`UNMAPPED` 台账**（I-2，不静默丢弃） |
> | 字段提取 | `attr + sub_key + format` 三件套（**含 repr/JSON 解析**） | 我方有类型/单位换算，**但无「同一 attr 值格式双形态解析」概念** |
> | 输出 | 统一的 record 形状 | 目录 ID + 标签 |
>
> ⇒ **★ 可直接吸收三点**：① `service_language` 作为**消歧副键**（解决「同名服务 Python/Java 两版并存」）；② `format: python_repr | json` 的**值格式声明**（我方 profile 当前缺这一维，撞上 Java 侧 JSON 就解析失败）；③ `exclude_names`（**按 span 名精确排除**，比前缀更省），用于压掉框架噪声 span。

#### 2.2.6 扩展点：AgentRail（银行场景已有现成范例）

**`BankToolAuditRail`（55 行）** —— 实测存在的银行场景 Rail：

```java
public final class BankToolAuditRail extends AgentRail {
    /** Runs before the intent routing Rail rewrites the model-selected ToolCall. */
    public static final int PRIORITY = 120;
    @Override public int getPriority() { return PRIORITY; }
    @Override public void beforeToolCall(AgentCallbackContext context) { ... }
    @Override public void afterToolCall(AgentCallbackContext context) { ... }
}
```

正文（第 45、53 行）：

```java
log.info("BANK_DEMO_TOOL_CALL tool={} arguments={}", toolName, arguments);
log.info("BANK_DEMO_TOOL_RESULT tool={} result={}", inputs.getToolName(), inputs.getToolResult());
```

> **★ 一正一反两条结论**：
> **正**：`AgentRail` 是**插件式埋点的标准口子**，`PRIORITY` 可编排（注释明说 120 是为了**在意图路由改写 tool 调用之前**拿到模型原始决策）⇒ 我方写一个 `ObsAuditRail` 即可在**不侵入业务代码**的前提下采集「模型原始意图 vs 改写后实际调用」的差异，这正是银行最需要的「意图/执行一致性」证据。
> **反**：这个官方示例**直接把工具参数与结果全文打进日志**（`arguments={}` / `result={}`）——**未脱敏、未截断**。⇒ 又一次印证 `62 §3.3` 的 P0 属性逃逸不是偶发，而是**该生态的默认习惯**。

**`otel_span_helper.py`（143 行，Python）** —— 应用层自建 span 的标准工具：

```
模块级：_tracer = None（由 _register_otel_tracer() 经 _set_tracer() 注入）
        _OTEL_AVAILABLE = False
类注释逐字：tracer 来源由 _register_otel_tracer() 调用 _set_tracer() 注入 SDK 创建的
tracer 引用，保证与 SDK 的 OtelRail 创建的 span 在【同一个 TracerProvider】下，
parent-child 关系自动建立。
```

写入的键：`session.id`、`openjiuwen.trace.id`、`openjiuwen.agent.name`，以及两组业务族：
- `openjiuwen.va.*`：`dispatch_mode` / `query_intent` / `query_description` / `workflow_id` / `target_agent` / `sub_task_path`
- `openjiuwen.subagent.*`：`entity_id` / `entity_name` / **`query`** / **`sub_agent_url`** / `sub_task_path` / `context_id`

> **★ 这是我方「银行交易 / 风控决策 / 人工转接」等业务 span 的现成范式**：用 `contextmanager` 保证 start/end 配对，靠「注入 SDK 的 tracer」自动继承父子关系——**避免自己造 trace 上下文传播**。

#### 2.2.7 信号完整度对照（L-f 相对 `62` 的结论修正）

| 信号 | `62` 的结论（L-a/L-c） | 本轮 L-d/L-f 补充 |
|---|---|---|
| traces | L-a 生产（仅此） | L-d 生产 **更多**（含工作流节点 + agentteams）；L-f 中间件负责导出与传播 |
| metrics | L-c 21 条 `METRIC_SPECS` | **L-f 中间件不产 metrics**（只有 traces 导出链）；但 L-f 有 `LogRail` 在「**补充 OTel span 属性**」时提交 `_emit_metric(data, session_id)`（模块级函数）⇒ **metrics 的真实入口仍在 Python 侧** |
| logs | L-c + L-b 审计（OTel LogRecord） | L-f 有 `log_call_identity` / `log_correlation`（**四标识统一注入**）+ `log_matrix.py`（事后聚合排查） |
| **审计** | L-b 内核（字段字典/`RSPCD` 码表/NTP 纪律） | ★ **L-f 有第二套完全不同的审计**：网关四闸门审计（无正文）+ 轨迹审计（含正文、截断 200） |

#### 2.2.8 质量门禁 `touchstone`（方法层可用性）

**`.touchstone/standards.yaml`（337 行）+ `.workflow/touchstone-gate.yml`** —— 一份文件喂两端的**单一事实源规范**：

- **三类判定**：`correctness`（有客观真值 ⇒ 只怀疑+路由，不下结论）/ `boundary`（有红线 ⇒ 尽量进确定性门禁）/ `quality`（无客观真值 ⇒ 评审委员会建议，非准入）
- **15 条规则**：`DUP-001`（重复造轮子，AI 头号高发）、`CONV-001/002`、`OE-001`（过度工程 YAGNI）、`ERR-001`、`TEST-001/002`（恒真测试 / mock 被测对象）、`COR-001/002`（幻觉 API / 共享状态并发）、`SEC-001/002`、`DANGER-001`（`eval`/`exec`/`pickle.load` 正则兜底）、`CTR-001`（破坏性契约变更）、`SCOPE-001`（越界），以及 **6 条 Java/Spring 专项**：`SPR-DI-001`（字段注入）、`SPR-TX-001`（`@Transactional` 标在非 public / `this.` 自调用 ⇒ 事务静默失效）、`SPR-VAL-001`、`JAVA-EQ-001`（`==` 比 String）、`JAVA-EXC-001`（吞异常）、`JAVA-LOG-001`（`printStackTrace` / `System.out`）
- **「建议→拦截桥」**：`machine_checkable == true AND recurring AND confirmed_harmful` ⇒ **固化进确定性门禁，从「建议」升级为可拦截**
- **生命周期四操作**：`add` / `modify` / `delete` / `keep`（自陈对齐 TF-GRPO 经验库）

> **★ 与我方「工作簿链 / 闸门」同构**（记忆 §18.2）：他们做的是「**AI 代码质量**规则 → 确定性门禁」，我方的「工作簿 → 内嵌 YAML → CI 门」是「**指标定义** → 确定性门禁」。**同一套治理哲学，两个不同对象。**
>
> **可直接拿去用的**：① 6 条 Java/Spring 专项规则 —— 银行「大多是 Spring AI / Spring AI Alibaba」，**今天就适用**；② 「promote_to_gate」的**三条件门限**表述（可勾选、可归因、可复发）比我方「什么该固化成闸」的口径更可操作；③ 「正确性类只怀疑+路由到验证、绝不自行判过」这条分工原则。

---

## 3. 可集成性分析

总述：**协议层零成本、扩展点层一处小改、部署层一个硬约束、治理层全部自建**。

### 3.1 协议层：OTLP 三入口 —— ✅ 完全对齐，无需适配代码

| 我方契约（`45`） | L-d/L-f 产出 | 对齐判定 |
|---|---|---|
| `POST /v1/traces`（OTLP/HTTP protobuf） | `protocol=http` → 默认 `http://localhost:4318` | ✅ **默认端点即含 `/v1/traces` 路径语义**；配 `endpoint` 指向我方 collector 即可 |
| `POST /v1/metrics` / `POST /v1/logs` | L-f 中间件**不产**（仅 traces） | ⚠️ 由 L-c（Python metrics）与 L-b（审计 LogRecord）供应；**Java 侧无 metrics** |
| OTLP/gRPC | `protocol=grpc` → 默认 `http://localhost:4317` | ✅ 双协议可选 |
| 认证 / 租户头 | `headers`（Spring map **整体替代** `OTEL_EXPORTER_OTLP_HEADERS`） | ✅ 支持；`headers` 值经 `URLDecoder.decode` 解码 ⇒ **中文/特殊字符安全** |
| 采样 | `OTEL_TRACES_SAMPLER_ARG` 或 `sample-rate`；**默认 1.0** | ✅ 与 Dify 的 `0.1` 隐患（`00 §4`）**不同**，openJiuwen 默认不丢数 |
| 超时 | `timeout`，兼容毫秒整数与 ISO-8601（`5S` / `PT30S`） | ✅ 兼容性好 |
| 按信号分端点 | **声明不支持**（`OTEL_EXPORTER_OTLP_TRACES_*` 6 项在 WARN 名单） | ⚠️ 须用**同一端点**承载三信号 ⇒ 我方 collector 的路径分流设计**必须支持**（当前已是） |

**⇒ 协议层结论**：**可直接接、零适配代码**。唯一需要动的是「把 endpoint 指到我方入口」+ 确认我方 collector 接受同一 host 下的三路径。

### 3.2 扩展点层：五个口子，一处需改

| # | 扩展点 | 类型 | 用途 | 判定 |
|---|---|---|---|---|
| **X-1** | `SpanProcessor` 链（`OtelSdkFactory`） | Java OTel SDK | 逐 span 改写：PII 值级脱敏 / 属性准入 / 正文截断 / 补 `ai.metric.id` | ⚠️ **需小改**（见下） |
| **X-2** | `SpanExporter`（`OtelCompatSpanExporter` 已是此形态） | Java OTel SDK | 批量层改写/改名（如把 `openjiuwen.cost.total` 改回 `duration_ms`） | ✅ 可直接加一层（但同类改造须避免链路过长） |
| **X-3** | `AgentRail`（`PRIORITY` 可编排） | L-d 内核 | 采集「模型原始意图 vs 改写后调用」差异；银行交易/风控业务 span | ✅ **A 档**，官方已有 `BankToolAuditRail` 范例 |
| **X-4** | `AuditSink`（接口） | L-f 网关 | 把 G1~G4 治理审计转投我方 `/v1/logs` | ✅ 接口干净；⚠️ 实现类无 `@ConditionalOnMissingBean` ⇒ 需 `@Primary` 或排除自动装配 |
| **X-5** | `AgentHandler`（`@ConditionalOnMissingBean`） | L-f 装配 | 接管 Agent 处理器 | ✅ 现成覆盖口子 |
| **X-6** | `A2APropagationHeaderRegistry`（SPI） | L-f 出站 | 跨进程 trace 头注入 | ✅ SPI 已抽象 |
| **X-7** | `@ConfigurationProperties` `openjiuwen.service.otel.*` | Spring | 配置注入 | ✅ 但**只覆盖 exporter 面**，无治理面配置 |

**⚠️ X-1 的具体障碍与最小改法**：

```java
public final class OtelSdkFactory {                 // final
    private OtelSdkFactory() {}                     // private 构造
    public static SdkTracerProvider createProvider(OtelTracerConfig config, SpanExporter exporter,
                                                   String instanceId, Supplier<TraceContextCarrier> carrierSupplier) {
        ...
        return SdkTracerProvider.builder()
                .setResource(resource)
                .setSampler(Sampler.parentBased(Sampler.traceIdRatioBased(config.getSampleRate())))
                .addSpanProcessor(new SessionIdSpanProcessor())      // ← 硬编码
                .addSpanProcessor(new TurnIndexSpanProcessor(carrierSupplier))  // ← 硬编码
                .addSpanProcessor(batchProcessor)
                .build();
    }
}
```

调用方 `OtelAutoConfiguration.otelProviderHolder()` 直接 `new`，**无 `@ConditionalOnMissingBean`**。三条可选改法（按侵入度递增）：

| 方案 | 做法 | 侵入度 | 备注 |
|---|---|---|---|
| **M-1** | 在 `createProvider` 增参 `ObjectProvider<SpanProcessor>`（或 `List<SpanProcessor>`），按序 `addSpanProcessor` | **最小**（改 1 个文件 ~5 行 + 1 处调用点） | **推荐**。语义上就是「把硬编码的两个处理器变成可追加列表」 |
| **M-2** | 把处理器列表抽成 `@Bean List<SpanProcessor>`，工厂只消费 | 中（改 2 文件，动装配结构） | 更 Spring 化，但改动面大 |
| **M-3** | **不改对方代码**，改用 OTel 官方 `OTEL_...` 外的「自定义 exporter 前置」或在 collector 侧治理 | **零**，但**放弃上报端治理** | 与本文结论一致（治理本来就在消费侧）——**若不做上报端治理，M-3 其实可行** |

> **★ 建议**：**先走 M-3（零侵入，治理全在 collector）**，把 M-1 作为**可选增强**（当需要「正文在离开进程前就截断」这类硬合规要求时再落）。理由：我方 `56` 已经把治理放在消费侧（`IngestMaskingPolicy` + 准入台账），**上报端再插一层会产生两处治理、口径分裂风险**（撞 I-5 的双向测试要求）。

### 3.3 部署层：⚠️ 一个硬约束（Jar 体积）

**依赖面（`core/pom.xml`）**：`opentelemetry-bom` / `-api` / `-sdk` / `-exporter-otlp` / `-exporter-logging` / `-sdk-testing`；**零 micrometer、零私有遥测 agent**。⇒ **无「必须换成他们整套栈」的绑架**，可只要 `agent-core-java` 的 OTel 部分。

**★ 硬约束（Release Note v0.1.1 逐字）**：

> **交付物体积优化**：EDPAgent 的交付物 Jar 包体积优化至企业流水线 **200MB 限额以内**，部署不再受阻。

⇒ **信创交付确实有 Jar 体积上限**，这与 `54`（仓库战略与信创适配路线）记录的 S1~S8 环境约束互为印证。**对可观测的直接后果**：
- 上报端能加的依赖与能力**必须极轻**（这从工程上再次支持「治理放消费侧」：collector 不受 200MB 约束）
- 若我方要在上报端植入治理 SDK，**必须按 KB 级评估**

**SDK 形态约束（`lifespan.py` 类注释逐字）**：

> `agent-runtime` 是**嵌入宿主进程的 SDK**，不得擅自起后台线程或事件循环任务——那会绕过宿主的生命周期治理（关停顺序、排水、信号处理都在宿主手里）。所以本钩子是 **opt-in**：宿主不挂载，runtime 一个任务都不起。

⇒ 与 `OtelAutoConfiguration` 的 `enabled=false` 默认、`OtelProviderHolder.close()` 显式 `forceFlush().join(10s)` 一致：**该生态对「嵌入宿主」的生命周期纪律很严**。我方若做 SDK 化接入，**必须提供对应的 opt-in 钩子 + 关停排水**。

**关停排水（`OtelProviderHolder`）**：

```java
@Override public void close() {
    try { provider.forceFlush().join(10, TimeUnit.SECONDS); }
    catch (...) { LOGGER.warn("otel provider flush on shutdown failed: {}", ...); }
    finally { provider.close(); OtelRuntimeSupport.deactivate(); }
}
```

⇒ **可直接抄的关停范式**（含「flush 失败只 WARN 不阻断 close」的容错）。

### 3.4 治理层：❌ 全部必须我方补（逐项对照）

| # | 我方要求（权威位置） | L-d/L-f 现状 | 缺口处理 |
|---|---|---|---|
| G-1 | **不猜系统**：识别不出 `system_key` 落 `UNKNOWN` 并计数（**I-1**） | 无 `system_key` 概念；只有 `service.name` | **我方自建**。可吸收：用 `service.name` + **`telemetry.sdk.language`** 双键做初判（见 3.4.1） |
| G-2 | **不静默丢弃**：未映射点留可查记录（**I-2**） | `exclude_prefixes` 是**静默丢弃**（无台账、无计数） | **我方自建**；其 `exclude_names` 可作输入，但**必须转成「有台账的排除」** |
| G-3 | **档④ PII 值级脱敏**（`56 §D0.1`、**I-5**） | 只有「**全哈希**（`isRedactionEnabled`）」/「**全明文**」二选一，且装配层选了后者 | **我方自建**（`IngestMaskingPolicy`）；**不可指望框架** |
| G-4 | **正文保留原文**（R-1/R-3/R-9） | 装配层 `maxAttrLength(-1)` = 不截断 ⇒ **天然符合**，但**是「关掉安全阀」而非「有策略」** | 直接受益；但需**我方在消费侧做真正的分级截断**（防超长属性撞 400） |
| G-5 | `ai.metric.id` 第一优先级（`45`） | 无此字段 | **我方 collector 补**（`semantic-mapping` profile 映射） |
| G-6 | 96 条目录 / `metric_fact` 真值 / `MetricQueryPort` 唯一查询口 | 无指标目录概念（L-c 的 21 条 `METRIC_SPECS` 是**框架自定义指标清单**，非目录） | **我方自建**（不变） |
| G-7 | 准入台账 + `UNMAPPED` 名单（R-5/R-6） | 无 | **我方自建**（不变） |
| G-8 | 内部拓扑不落库 | ❌ **`openjiuwen.subagent.sub_agent_url` 直记内网 URL**（C-9） | **我方新增丢弃/脱敏项** |

#### 3.4.1 可吸收进 profile 的三项（具体落法）

| 吸收项 | 来源 | 落到我方哪里 |
|---|---|---|
| **`service_language` 消歧副键** | `trace_profiles.yaml` 每个 profile 的 `service_language`（配 `telemetry.sdk.language`） | `55`/`56` 的 `system_key` 判定规则：`service.name` 命中 + `telemetry.sdk.language` 一致 ⇒ 才算该系统。**直接解决 F-4「同名服务 Python/Java 两版并存」** |
| **`format: python_repr \| json` 值格式声明** | 同上（`prompt_extraction.format`） | 我方 profile 新增字段。**当前我方 profile 无此维度** ⇒ 遇 Java 侧 JSON 的 `gen_ai.prompt` 会解析失败 |
| **`exclude_names`（按 span 名精确排除）** | 同上 | 我方 `ingest_filter` 增第三维；比前缀更省（OpenCode profile 用 60+ 条前缀堆出来的效果，精确名一两条即可） |

### 3.5 Java ↔ Python 桥接：★ 本轮新增的第三个必须解决的问题

`62 §4.5` 处理的是「我方 ↔ openJiuwen」。本轮新增一个**更深的裂口：openJiuwen 内部 Java/Python 两栈之间不一致**，会经由 OTLP 原样流进我方。

| # | 不一致 | Python 侧 | Java 侧 | 后果 | 归一处 |
|---|---|---|---|---|---|
| **F-4** | **会话键** | `openjiuwen.session.id` | `openjiuwen.session_id`（内核）/ **`session.id`**（中间件）/ **`conversation_id`（★第 4 套，L-e HTTP/A2A 入站边界，非 span 属性）** | 会话列表/详情/Session Replay **全断** | profile 做**键归一**（**四键** → 我方统一键）；**禁靠单键匹配**；第 4 套**只能在 ingest 入口归一**（属性映射够不到）。〔本行 0926 由 §1.4 F-4 同步而来，修本表旧写"三键"的自相矛盾〕 |
| **F-5** | **轮次键** | `openjiuwen.cascade.turn_index` | `cascade.turn_index` | 多轮序号对不上 ⇒ 轮次统计错 | 同上 |
| **F-7** | **usage 双写** | `gen_ai.usage.prompt_tokens` | 同时写 `input_tokens` + `prompt_tokens` | **同一次调用计两次** token | profile **只认一套**（建议认新命名 `input_tokens`/`output_tokens`，因为 Java 侧是「新增」而旧键是「保留」） |
| **F-6** | **`cost.total` 实为 `duration_ms`** | `openjiuwen.cost.total` = `duration_ms` | 同（对齐实现） | **若按名映射到成本类指标 ⇒ 直接错** | **显式改名表**，禁止按名自动解析 |
| 新 | **正文键命名** | `gen_ai.input.messages` / `output.messages` | **`gen_ai.prompt` / `gen_ai.completion`** | 正文提取规则不同（同 `trace_profiles.yaml` 已承认） | profile 按 `service_language` 分支 |
| 新 | **工具键** | `gen_ai.tool.result` | **`gen_ai.tool.input` / `gen_ai.tool.output`** | 工具参数/结果取不到 | 同 `62 §3.3` 的 5 路双写清单**需再补 2 路** |

> **★ 结论**：**「多系统并存」不是 2 个系统，是至少 3 个语言/框架面（Python openJiuwen / Java openJiuwen / Spring AI 系）**。我方 `55`/`56` 的 profile 机制**足够承载**，但 profile **必须补上 `service_language` 维度与「键归一表」**，否则 F-4/F-5 会以「会话凭空消失」的形式暴露（且**症状与 `62 §20.2` 的投影字段截断故障高度相似，极易误诊**）。

### 3.6 现行 profile 的承载能力核对（已读 `openjiuwen-v1.yaml`，56 行）

**好消息**：现行 profile 已有 4 个机制，恰好承载本轮新增问题，**无需新建设计**：

| 现行机制 | 现有用法 | 本轮新增用途 |
|---|---|---|
| `alias_groups`（`{provider: [...], model: [...]}`） | 属性别名归组 | ★ **扩为「会话键别名组」** ⇒ 直接吃下 **F-4**（`openjiuwen.session.id` / `openjiuwen.session_id` / `session.id` 三键同组）+ **F-5**（两套 turn_index） |
| `write_as: {metric_id, tags}` | `jiuwenclaw.request.error.count` → `RUN-002{result=error}` | ★ **吃下 F-7**（usage 双写只认一套）+ R-10 类改写 |
| `rename_canonical_to` | `first_token` 系列 → `gen_ai.client.operation.time_to_first_chunk` | ★ **吃下 F-6**：把 `openjiuwen.cost.total` **显式改名并映射到时长类**，而非按名当成本 |
| `redaction.governed_io_keys`（现 4 个：`ai.io.prompt` / `ai.io.response` / `graph.node.input` / `graph.node.output`） | 正文受治键清单 | ★ **必须扩入 C-8 新增逃逸键**（见 §4.3） |

**⚠️ 一个具体缺口**：文件第 53 行 **`value_formats: {}` 是空的** —— 这正是 §3.4.1 建议补的「值格式声明」维度。**Java 侧的 `gen_ai.prompt` 是 JSON、Python 侧是 Python repr**（`trace_profiles.yaml` 注释实证），**空着这一维就会解析失败**。

**⚠️ 两处错配在现行文件里定位到行**（`62` F-1/F-2 的行级确认）：

| 行 | 现行写法 | 问题 |
|---|---|---|
| 30-32 | `gen_ai.skill.error.count` → `AGT-018` | `AGT-018` 是 **Skill 执行成功率**（比率），拿错误**计数**去填 = **方向相反** ⇒ 应改 `write_as: {metric_id: AGT-016, tags: {result: error}}` |
| 33-35 | `gen_ai.skill.token.usage` → `RUN-015` | `RUN-015` 是 **上下文截断率**（RATIO 且当前 `WAITING_SOURCE`），语义完全不搭 ⇒ 应新登记或改挂 Token 类（`RUN-011`/`RUN-012` 按 `gen_ai.token.type`） |

---

## 4. 银行前端业务需求逐族映射

**锚**：我方 96 条指标目录（7 族），实测族分布为 **USG 13 / RUN 18 / AGT 7 / REL 10 / QLT 20 / BUS 12 / GOV 16**（`tmp/debug/catalog_dump.txt`，TOTAL=96 已核）。

### 4.1 供给-需求总表

| 族 | 条数 | openJiuwen 供给方 | 覆盖度 | 判定 |
|---|---|---|---|---|
| **USG** 访问/留存/会话 | 13 | L-c metrics（21 条 `METRIC_SPECS`）+ 三套 session 键 | **中** | 会话类（USG-014/015）**直接受 F-4 威胁** |
| **RUN** 端到端/模型/Token/检索 | 18 | L-d/L-f 最全（TTFT / token / duration / 双写 usage） | **高** | **F-6/F-7 必须先归一**，否则错值入库 |
| **AGT** Agent/Skill | 7 | L-f `LogRail` + L-d `OtelAgentHandler` | **高** | **F-1/F-2 两处错配必须改** |
| **REL** 请求/错误/可用性 | 10 | L-f 网关（四闸门）+ `HttpRequestSpanFilter` | **高（限网关面）** | 用户面 TPS/错误率需我方入口 span 补 |
| **QLT** 质量/意图/检索/拒答 | 20 | L-f `trace_attribution`（Skill 归属算法） | **低** | 质量类**主要靠我方评测链路**，非遥测可得 |
| **BUS** 转人工/业务办理/转化 | 12 | L-f `bank-intent-routing-a2a-demo` + 治理配置 | **低-中** | 业务埋点**必须在银行侧**；框架只管 Agent 内部 |
| **GOV** 安全策略/PII/合规 | **16** | L-f 网关审计 + 治理配置 | **低** | ★ **最大的结构性错配，见 §4.2** |

### 4.2 ★ 最重要的结构性发现：两边对「治理」的定义不同

| 维度 | openJiuwen 的「治理」 | 我方的「治理」（GOV 族 16 条） |
|---|---|---|
| 对象 | **Agent 的执行边界** + **服务间调用的准入** | **用户输入/模型输出的安全合规** |
| 机制 | 四闸门（鉴权/租户/校验/幂等）、工具白名单、调用次数、子任务数、执行步数、合规话术、隔离执行环境 | 安全策略触发/正确拦截/误拦截/漏放、PII 泄漏率、脱敏成功率、越狱与提示词注入拦截、有害内容拦截、合规偏离、工具调用违规 |
| 证据 | `GovernanceConfig`（`planrule`/`actrule`/`scriptconfig` 三域）、`GovernanceAuditor`（G1~G4） | `GOV-001`~`GOV-016`（安全策略 8 条 + 数据安全 2 + 安全运营 1 + 模型安全 2 + 合规管理 1 + 工具安全 1） |
| **交集** | 仅 **`GOV-016` 工具调用安全违规率** 沾边 | — |

> **⇒ 结论**：**GOV 族占目录 16.7%，openJiuwen 基本不供给**。它的审计是「**调用准入审计**」，不是「**内容安全审计**」。银行最关心的 `GOV-005`（PII 泄漏率）、`GOV-006`（脱敏成功率）、`GOV-013`（越狱拦截率）、`GOV-014`（有害内容拦截率）**在 openJiuwen 里没有对应生产者**。
>
> **并且有一个直接冲突**：`GOV-016`（工具调用安全违规率）要求工具调用**可审计、可判定违规**；而官方示例 `BankToolAuditRail` 的行为是 **`log.info("...arguments={}", ...)` 全文明文落日志**（§2.2.6）。⇒ **同一个能力，一边是「违规率」要算，一边是「正文全打」，方向相反。** 这条必须在方案里显式处置。

### 4.3 缺口清单（按处置方式分三档）

#### G-A 可补：**改 profile 即可**（零代码 / 只动配置）

| # | 缺口 | 落点（具体到文件与行） |
|---|---|---|
| A-1 | F-4 会话键**四套**命名 | `openjiuwen-v1.yaml` `source_namespace.alias_groups` 增 `session: [openjiuwen.session.id, openjiuwen.session_id, session.id]`；★**`conversation_id` 不放进 alias_groups**（它是入站请求字段、不是 span 属性，属性级归一够不到）⇒ 落在 ingest 入口的键补齐步骤：入站若有 `conversation_id` 且 span 内三键皆空 ⇒ 以它回填统一会话键（`64 §2.2`、`00 §4` ④） |
| A-2 | F-5 轮次键两套 | 同上，增 `turn_index: [openjiuwen.cascade.turn_index, cascade.turn_index]` |
| A-3 | F-7 usage 双写重复计数 | `match_rules` 增 `write_as` 只保留一套（建议 `gen_ai.usage.input_tokens`→`RUN-011`、`output_tokens`→`RUN-012`，**忽略旧键**） |
| A-4 | F-6 `cost.total` 名称欺诈 | `rename_canonical_to` 显式改名，并按**值语义**挂时长类（`RUN-002` 序列），**禁止按名自动解析** |
| A-5 | 值格式双形态（JSON vs repr） | **`value_formats: {}` 补上**（现为空），按 `telemetry.sdk.language` 分支 |
| A-6 | F-1 错配（skill.error.count→AGT-018） | 第 30-32 行改 `write_as: {metric_id: AGT-016, tags: {result: error}}` |
| A-7 | F-2 错配（skill.token.usage→RUN-015） | 第 33-35 行删除，改挂 Token 类或新登记 |
| A-8 | C-8 正文逃逸键 | `redaction.governed_io_keys` 从 4 个扩至覆盖：`openjiuwen.agent.inputs` / `.outputs` / `openjiuwen.http.request_body` / `.response_summary` / `openjiuwen.subagent.query` / `.content_summary` / `openjiuwen.va.query_description` / `.query_intent` / `.response_summary` / `openjiuwen.llm.reasoning_content` |
| A-9 | C-9 内网拓扑泄露 | 新增**丢弃**（非脱敏）规则：`openjiuwen.subagent.sub_agent_url` |
| A-10 | F-8 审计双轨 | 按「是否含正文」分流：网关审计（无正文）与轨迹审计（截断 200）走不同留存策略 |

#### G-B 需我方自建（消费侧，与 `56` 施工面重合）

| # | 缺口 | 归属 |
|---|---|---|
| B-1 | 96 条目录的 `ai.metric.id` 反向映射（Java 侧不产此字段 ⇒ 全靠 profile 命中） | `56 §B` |
| B-2 | 准入台账 + `UNMAPPED` 名单（I-2；对方 `exclude_prefixes` 是**无台账的静默丢弃**） | `55 §4.3` / `56 §C` |
| B-3 | 档④ PII 值级脱敏（框架只有全哈希，见 F-3） | `56 §D0.1` / I-5 |
| B-4 | 系统身份 `system_key` 判定（吸收 `service_language` 作副键，见 §3.4.1） | `55 §3` / I-1 |
| B-5 | 会话粘性：吸收 `TraceContextCarrier` 的「**会话存活 > 请求存活 + 惰性 TTL 24h**」模型 | 我方 Session Replay |
| B-6 | 分级截断（对方 `maxAttrLength(-1)` 是「关阀门」不是策略；我方面临 32768 上限与 4096 列共享约束） | `00 §4` / T0-5 |
| B-7 | trace 形状适配（Java per-span 导出形状须扁平化，`trace_profiles.yaml` 注释已自陈） | 采集侧 |

#### G-C 结构性无解（必须在银行侧或引入第三方能力）

| # | 缺口 | 为什么无解 |
|---|---|---|
| C-1 | **QLT 族 20 条**（忠实度 / Groundedness / 幻觉率 / 拒答正确性 / 意图准确率 / 检索 nDCG 等） | 质量类**天然需要评测链路**（人工标注或 LLM-as-Judge），不是遥测能产出的。`trace_attribution` 只能给「Skill 归属」，给不出「答案对不对」 |
| C-2 | **BUS 族 12 条**中的业务转化（`BUS-009` 业务办理启动 / `BUS-012` 跳转转化 / `BUS-018` 引导办理 / `BUS-020` 业务办结） | 业务动作发生在**银行交易系统**，不在 Agent 框架内 |
| C-3 | **GOV 族 16 条**（安全围栏/注入拦截/PII 泄漏） | openJiuwen 无内容安全能力；须由银行侧安全网关/围栏产出 |
| C-4 | `RUN-001` 客户端端到端响应耗时 | 全生态**无端侧 SDK**（与 `62` §33.5 `RUN-001` 结论一致） |
| C-5 | 检索三件套 `RUN-006`/`RUN-007`/`RUN-008` | Java 侧 `retrieval/` 有实现，但**遥测未覆盖**（须现场确认，见 Q-4） |

### 4.4 与「银行前端业务」的直接对标物

**`common/example/bank-intent-routing-a2a-demo`（27 文件 / 2,174 行）** 是本轮最直接的对标资产，结构与能力：

| 组件 | 对应我方手机银行 Agent 能力 |
|---|---|
| `agent-runtime` × 5：`intent-agent` / `balance-agent` / `transfer-agent` / `wealth-advisor-agent` / `wealth-purchase-agent` | 意图识别 / **账户查询** / **转账** / **产品推荐解读** / **产品购买** |
| `bank-demo-common`：`BankIntentFunctions`、`BankTools`、`BankAgentDefinition`、`BankDemoAgentFactory` | 意图函数 + 工具集 + Agent 定义（**配置驱动**） |
| `BankInterruptRails`、`BankPlanProgressRail`、**`BankToolAuditRail`** | **中断（转人工）** / 任务进度 / 工具审计 |
| `smoke-bank-intent.ps1` / `.sh` | 冒烟验收脚本 |

> **⇒ 三点可用**：
> ① **场景对标**：它的五个子 Agent 与我方「产品推荐/筛选/解读、活动推荐、转账、账户查询」**几乎一一对应** ⇒ 可用作**我方适配层的参考实现**，也说明「银行前端业务的 Agent 形态」在该框架里是被**一等支持**的（`mobile_bank.py` 更是把手机银行渠道内建为 `RestChannel`）。
> ② **`tenant_id` 贯通实证**：`MobileBankChannel.parse_request` 里 `tenant_id = str(path_params.get("project_id") or "")` ⇒ 租户从**路径参数**解出并全程携带。我方 32 表零租户列（`00 §4`）的差距在此**有了具体参照物**。
> ③ **反面教材**：`BankToolAuditRail` 明文打参（§2.2.6）⇒ 不可直接照抄其审计实现。

### 4.5 落地优先级建议（不动生产代码，仅为排序）

| 序 | 动作 | 依据 | 风险 |
|---|---|---|---|
| 1 | **先做 A-1~A-4（键归一）** | F-4/F-5/F-6/F-7 均为**静默错值**类问题（会话消失、token 翻倍、时长当成本），**症状伪装性最强** | 低（只改 profile） |
| 2 | 再做 A-6/A-7（两处错配） | 现行 YAML 第 30-35 行，已定位到行 | 低 |
| 3 | 补 `value_formats` + A-8/A-9（逃逸键与拓扑） | 合规红线（I-5） | 低 |
| 4 | B-1~B-7（消费侧自建） | 与 `56` 施工面重合，**不重复投入** | 中（在飞施工） |
| 5 | C-1~C-5 | 需银行侧/第三方，**先记录不排期** | 高（跨团队） |

---

## 5. 待裁决（交叉引用 `62 §5` 的 Q1~Q8，本节只列**本轮新增**）

| # | 问题 | 选项 | 建议 | 阻塞谁 |
|---|---|---|---|---|
| **Q-9** | **是否下载第五仓 `agent-runtime-java`？** | ① 下（补全运行时接入面）；② 不下（可观测与治理已够） | ~~**不下**~~ **🔻 已作废（2026-09-26）**：主人已下载该仓，取证见 `64 §2` 与 `65 §2`。**原判断的"可观测/治理已全在 L-d/L-f"部分成立**——实测 L-e **不产任何遥测**（主源零 `io.opentelemetry` import、零 micrometer/actuator），但它把守两处 L-d/L-f 管不到的东西：**A2A 头传播 provider（每 JVM 唯一、注册即覆盖）** 与 **入站 metadata（headers/query/path/body 全收）+ 第 4 套会话键 `conversation_id`** ⇒ 不下会漏掉断链与正文逃逸两个风险源 | §1.1 分层完整性 |
| **Q-10** | **F-4/F-5 键归一的落法** | ① profile `alias_groups` 归一（零代码）；② 采集侧建键映射表；③ 两边都做 | **①**。现行 `alias_groups` 机制就是为这个设计的，且归一属「语义映射」职责，不应下沉到采集内核（撞 `00` R-4「内核不得出现框架专有常量」） | A-1/A-2 施工 |
| **Q-11** | **F-7 usage 双写认哪一套？** | ① 认新（`input_tokens`/`output_tokens`）；② 认旧（`prompt_tokens`/`completion_tokens`）；③ 都收并去重 | **①**。理由：Java 侧 `OtelCompatSpanExporter` 的语义是「**新增**新键、**保留**旧键以兼容」，新键是方向；且我方 `RUN-011`/`RUN-012` 的 `rename_canonical_to` 已指向 `gen_ai.client.token.usage`，与具体键名解耦 | A-3 施工 |
| **Q-12** | **`openjiuwen.cost.total`（实为 duration_ms）挂哪里？** | ① 挂时长类（按值语义）；② 挂成本类（按名）；③ 丢弃 | **①**，并在 profile 注释里标注「**键名欺诈，勿按名解析**」。注意 **96 条目录里没有成本类指标**（「容量与成本」主题下只有 `RUN-017` Agent 运行并发数）⇒ 按名映射**根本无目标可挂**，会直接落 `UNMAPPED` | A-4 施工 |
| **Q-13** | **是否采纳 M-1（改 `OtelSdkFactory` 加处理器注入）？** | ① 采纳（上报端治理）；② 不采纳（M-3，治理全在 collector）；③ 先不采纳、留扩展位 | **②/③**。理由：`56` 已把治理放消费侧，上报端再插一层会产生**两处治理、口径分裂**风险，直接威胁 I-5 的双向测试；且信创有 **200MB Jar 限额**（§3.3）。**但需登记「若未来出现『正文不得离开进程』类硬合规要求，则 M-1 是唯一出路」** | X-1 落法 |
| **Q-14** | **`GOV-016`（工具调用安全违规率）与 `BankToolAuditRail` 明文打参的冲突如何处置？** | ① 我方适配层禁用该类 Rail；② 改用我方 `ObsAuditRail` + 消费侧脱敏；③ 接受明文并只做入库脱敏 | **②**。①会丢掉「模型原始意图 vs 改写后调用」这一银行最需要的证据 | §4.2 / A-10 |
| **Q-15** | **是否采纳 `touchstone` 的 6 条 Java/Spring 专项规则进我方闸门？** | ① 全采纳；② 择采（`SPR-TX-001` 事务静默失效 + `JAVA-EQ-001` 相等比较 + `JAVA-EXC-001` 吞异常）；③ 不采纳 | **②**。这三条是「**看似正确、静默失效**」类缺陷，与银行业务风险等级匹配；其余（字段注入、`printStackTrace`）偏风格，噪声可能大于收益 | 我方闸门 |
| **Q-16** | **`trace_profiles.yaml` 的「按 span 名精确排除（`exclude_names`）」是否引入我方 `ingest_filter`？** | ① 引入；② 不引入 | **① 引入**。但**必须带台账**（I-2）：对方的排除是静默的，我方不能照抄这一点 | A-5 邻域 |

## 6. 证据索引

| 证据 | 位置 | 本文引用处 |
|---|---|---|
| `agent-solution/README.zh.md`（分层与依赖坐标） | `D:\GitHub\agent-solution\README.zh.md` 第 9-13、26-31、72-147 行 | §1.1 |
| `OtelAutoConfiguration.java`（196 行） | `common/agent-runtime-ext-java/.../middleware/otel/` | §2.2.1、§3.2 |
| `OtelEnvProperties.java`（263 行，含 `isRedactionEnabled(false)`） | 同上 | §1.4 F-3、§2.1 |
| `OtelSdkFactory.java`（83 行，SpanProcessor 链） | 同上 | §2.2.1、§3.2 X-1 |
| `SessionIdSpanProcessor.java` / `TurnIndexSpanProcessor.java` | 同上 | §1.4 F-4/F-5 |
| `OtelCompatSpanExporter.java`（124 行，双写） | 同上 | §1.4 F-7 |
| `OtelTracerConfig.java`（391 行，Builder 默认 `true`/`4096`） | `D:\GitHub\agent-core-java\core\src\main\java\com\openjiuwen\extensions\tracerotel\` | §1.4 F-3、§2.1 |
| `SemConv.java` / `ObservabilitySemConv.java`（工作流族 / agentteam 族） | `D:\GitHub\agent-core-java\core\src\main\java\com\openjiuwen\extensions\tracerotel\`、`.../agentteams/observability/` | §1.4 E-6、§2.1 |
| `AuditEventCollector.java`（346 行，`SUMMARY_LIMIT=200`） | `common/agent-runtime-ext-java/.../middleware/trajectory/audit/` | §1.4 F-8、§2.2.2 |
| `TraceContextCarrier.java`（325 行，24h TTL / 从右锚定） | `.../middleware/trajectory/identity/` | §2.2.2、§3.4 B-5 |
| `AuditEvent.java` / `AuditSink.java` / `GovernanceAuditor.java` | `common/agent-bus/agent-gateway/src/main/java/com/openjiuwen/gateway/{obs,governance}/` | §2.2.3、§3.2 X-4 |
| `GovernanceConfig.java`（572 行，三域 + `mergeScenarioConfig`） | `common/agents/edp-agent-java/engine/src/main/java/com/openjiuwen/edp/config/` | §2.2.4 |
| `trace_profiles.yaml`（185 行，3 profile / 15 维，含 Java 差异注释） | `common/agent-evolve/evoagent-adapter/deployment/config/` | §2.2.5、§3.4.1 |
| `spans_to_records.py`（207 行，profile 模式 + legacy） | `common/agent-evolve/evoagent-adapter/src/agent_adapter/trace_source/` | §2.2.5 |
| `trace_attribution.py`（491 行，`Attribution`） | `common/agent-evolve/evoagent-adapter/src/agent_adapter/` | §2.2.5、§4.3 C-1 |
| `BankToolAuditRail.java`（55 行，`PRIORITY=120` + 明文打参） | `common/example/bank-intent-routing-a2a-demo/bank-demo-common/` | §2.2.6、§4.2、Q-14 |
| `otel_span_helper.py`（143 行） | `common/agents/edp-agent-python/` | §2.2.6 |
| `log_rail.py`（407 行，`cost.total`=duration_ms / `ttft_ms`） | `common/agents/edp-agent-python/rail/` | §1.4 F-6 |
| `log_correlation.py` / `log_call_identity.py`（四标识统一注入） | `common/agent-runtime-ext-python/agent_runtime/{bootstrap,adapters}/` | §2.2.7 |
| `mobile_bank.py`（347 行，`tenant_id` 从 path 解出） | `common/agent-runtime-ext-python/agent_runtime/adapters/inbound/rest/` | §4.4 |
| `.touchstone/standards.yaml`（337 行，15 规则 + 6 条 Java 专项） | `D:\GitHub\agent-solution\.touchstone\` | §2.2.8、Q-15 |
| `lifespan.py`（324 行，SDK 嵌入纪律） | `common/agent-runtime-ext-python/agent_runtime/bootstrap/` | §3.3 |
| Release Note v0.1.0 / v0.1.1（200MB 限额、追踪默认关闭、金融定向） | `D:\GitHub\agent-solution\ReleaseNote\` | §3.3 |
| **我方** 96 条目录族分布 | `tmp/debug/catalog_dump.txt`（TOTAL=96；USG13/RUN18/AGT7/REL10/QLT20/BUS12/GOV16） | §4.1 |
| **我方** 现行 profile 与两处错配行号 | `observability/backend/src/main/resources/semantic-mapping/openjiuwen-v1.yaml`（第 30-32、33-35、53 行） | §3.6、§4.3 |
| 本轮取证脚本 | `tmp/debug/{inv_solution,extract_keys,extract_struct,extract_bank,extract_deps}.py` + 同名 `.out` | 全文 |

---

## 附录 A · agent-solution 属性键全清单（按族归集）

抽取自全仓字符串字面量（`tmp/debug/extract_keys.py`，含参数名噪声，下表已剔除明显的测试/局部变量）。

### A.1 `openjiuwen.*`（68 键，本文只列 OTLP 属性面）

**会话与轨迹**：`openjiuwen.session.id`(Py) / `openjiuwen.session_id`(Java 内核) / `session.id`(中间件) / `openjiuwen.trace.id` / `openjiuwen.cascade.turn_index` / `cascade.turn_index` / `openjiuwen.start_time` / `openjiuwen.end_time` / `openjiuwen.invoke_id` / `.parent_invoke_id` / `.child_invoke_ids` / `.elapsed_time` / `.status` / `.source_ids`

**Agent 面**：`openjiuwen.agent.name` / `.invoke_type` / **`.inputs`** / **`.outputs`**

**LLM 面**：`openjiuwen.llm.finish_reason` / `.ttft_ms` / **`.reasoning_content`** / **`openjiuwen.cost.total`**（值 = duration_ms）

**工具面**：`openjiuwen.tool.status_message`

**HTTP 面**：**`openjiuwen.http.request_body`** / **`.response_summary`**

**Versatile 调度 `va.*`**：`.dispatch_mode` / `.elapsed_ms` / **`.query_description`** / **`.query_intent`** / **`.response_summary`** / `.status` / `.sub_task_path` / `.target_agent` / `.workflow_id`

**子代理 `subagent.*`**：`.context_id` / `.entity_id` / `.entity_name` / **`.query`** / `.status` / **`.sub_agent_url`** / `.sub_task_path` / **`.content_summary`** / `.elapsed_ms`

**Java 工作流 `workflow.*`（L-d 独有，12 键）**：`.id` / `.name` / `.version` / `.component.id` / `.component.type` / `.component.name` / `.execution_id` / `.loop.node_id` / `.loop.index` / **`.inputs`** / **`.outputs`** / `.error_message` / **`.invoke_data`**

**Java 流式/invoke 面**：`openjiuwen.stream_inputs` / `.stream_outputs` / `.interactive_inputs` / `.meta_data`

> **加粗项 = 疑似含正文或内部拓扑，须进治理清单（C-8/C-9）。**

### A.2 其它命名空间

| 命名空间 | 键 |
|---|---|
| `gen_ai.*`（13） | `.prompt` / `.completion` / `.operation.name` / `.system` / `.request.model` / `.response.finish_reason` / `.tool.name` / `.tool.input` / `.tool.output` / `.usage.prompt_tokens` / `.usage.completion_tokens` / `.usage.input_tokens` / `.usage.output_tokens` |
| `ai.*`（10，OpenCode/TS profile 专用） | `.streamText` / `.toolCall` / `.toolCall.args` / `.toolCall.result` / `.prompt` / `.response` / `.response.text` / `.response.toolCalls` / `.response.reasoning` |
| `http.*` | `http.request` / `.request.method` / `.route` / `.response.status_code` / `.response.body` / `.response.start` |
| `service.*` | `service.name` / `.version` / `.instance.id` |
| `agentteam.*`（L-d） | `.team.id` / `.team.name` / `.team.display_name` / `.team.leader` / `.event_type` / `.agent.id` / `.agent.name` / `.agent.role` / `.agent.input` / `.agent.output` / `.session.id` / `.conversation.id` / `.turn.id` / `.member.id` |

> **注意 `agentteam.agent.input` / `.agent.output` 也是两份正文载体**，L-d 侧同样未治理。

---

## 附录 B · 三栈语义键差异对照（Python / Java 内核 / Java 中间件）

| 语义 | Python（`agent-core` L-a / L-c） | Java 内核（`agent-core-java` L-d） | Java 中间件（`agent-solution` L-f） | 归一动作 |
|---|---|---|---|---|
| **会话** | `openjiuwen.session.id` | `openjiuwen.session_id` | `session.id` | **A-1** `alias_groups.session` |
| **轮次** | `openjiuwen.cascade.turn_index` | （经 `openjiuwen.workflow.loop.index`？） | `cascade.turn_index` | **A-2** |
| **输入正文** | `gen_ai.input.messages` | `gen_ai.prompt` | — | profile 按 language 分支 |
| **输出正文** | `gen_ai.output.messages` | `gen_ai.completion` | — | 同上 |
| **输入 token** | `gen_ai.usage.*` | `gen_ai.usage.prompt_tokens` + `.input_tokens` | 同内核 | **A-3** 只认 `input_tokens` |
| **输出 token** | 同上 | `.completion_tokens` + `.output_tokens` | 同上 | **A-3** 只认 `output_tokens` |
| **工具参数** | `gen_ai.tool.call.arguments` 族（5 路双写） | `gen_ai.tool.input` | 同内核 | 扩逃逸清单 |
| **工具结果** | `gen_ai.tool.result` | `gen_ai.tool.output` | 同内核 | 扩逃逸清单 |
| **耗时** | `openjiuwen.cost.total`（=duration_ms） | 同名 | 同名 | **A-4** 显式改名 |
| **TTFT** | `openjiuwen.llm.ttft_ms` | — | — | 仅 Python 有（Java 侧未见） |
| **system 值** | — | `"openjiuwen"` | — | 可作 system_key 辅证 |
| **租户** | —（审计侧 `tenantId`，非 span 属性） | — | —（`TraceContextCarrier.Entry.tenantId`，内存态） | 我方须自建 |
| **值格式** | Python repr | JSON | JSON | **A-5** `value_formats` |

---

## 附录 C · 复现命令

```bash
# 1. 克隆（Windows 长路径必带，否则 unable to checkout working tree）
git -c core.longpaths=true -c core.protectNTFS=false \
  clone -b develop https://gitcode.com/openJiuwen/agent-core-java.git D:/GitHub/agent-core-java
git -c core.longpaths=true -c core.protectNTFS=false \
  clone -b main    https://gitcode.com/openJiuwen/agent-solution.git  D:/GitHub/agent-solution

# 2. 若已 clone 但工作树/索引损坏（ls-files 为 0）
cd D:/GitHub/agent-solution
git config core.longpaths true && git config core.protectNTFS false
rm -f .git/index.lock && git reset --mixed HEAD      # 索引重建，工作树保留

# 3. 本轮取证脚本（在 mobile-ai-bank-demo 仓根执行）
PY=C:/Users/Administrator/.workbuddy/binaries/python/versions/3.13.12/python.exe
$PY tmp/debug/inv_solution.py    > tmp/debug/inv_solution.out      # 仓结构 + 可观测命中
$PY tmp/debug/extract_keys.py    > tmp/debug/keys_solution.out     # 全属性键 + 命名空间统计
$PY tmp/debug/extract_struct.py  > tmp/debug/struct_solution.out   # 大文件结构（类/方法/常量/关键行）
$PY tmp/debug/extract_bank.py    > tmp/debug/bank_solution.out     # 银行镜像 / 敏感点 / 日志矩阵
$PY tmp/debug/extract_deps.py    > tmp/debug/deps_solution.out     # 分层依赖 / 轨迹 API / 行数统计
```

**分支真值**：`agent-core-java` = `develop`/`2347d38`；`agent-solution` = `main`/`940ed7f`（另有行业分支 `0.1.1`/`common`/`electric`/`manufacturing`/`metallurgy`/`oil-chem`/`transportation`，**未见 finance 分支** —— 金融由 `common/agents/edp-agent-*` + `example/bank-intent-routing-a2a-demo` 承担）。

---

## 附：本文与 `62` 的关系

| 维度 | `62`（三仓） | `63`（本文，+两仓） |
|---|---|---|
| 覆盖 | L-a / L-b / L-c（Python） | + L-d / L-f（Java），L-e 由 `64 §2` 补齐，L-g（`agent-studio`）由 `64 §3` 新开 |
| 可观测粒度 | 会话 / 指标 / 审计日志 | **+ 工作流节点级 + agentteams 协作级**（Java 独有） |
| 治理 | 提出 P1~P6 结合路径（含 P2 属性面分治） | **给出 Java 侧 5 个具体扩展点 + 1 处需改 + 治理层 8 项缺口** |
| 关键新报 | F-1/F-2（映射错配）、P0 逃逸 5 路 | **F-3~F-8（含脱敏矛盾、三套会话键、命名欺诈）、C-8/C-9（逃逸键扩充、内网拓扑）、E-6（能力上修）** |
| 结论指向 | 「我方能力在消费侧，对方在上报侧」 | **「同一结论在 Java 侧再次成立，且更极端：框架默认脱敏被装配层显式关掉」** |
